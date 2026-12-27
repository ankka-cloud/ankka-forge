package forge.platform

import ankka.core.EntityId
import ankka.sdk.ComponentClient
import forge.Wiring
import forge.access.{OidcFailure, Standing}
import forge.api.ForgeApi
import forge.application.{ChangeFlow, ChangeWorkflow, Confirm, Heartbeat, InstanceEntity, ProposalEntity, ProposalState}
import org.slf4j.LoggerFactory

/**
 * What the core does when it starts (contracts/configuration.md): gives the project the credential
 * to pull the application's images, reads the identity provider's keys, says which of its
 * dependencies it cannot reach, and picks up a change that was confirmed and never started.
 * It creates nothing else until a builder confirms a proposal.
 */
object Startup:
  private val log = LoggerFactory.getLogger(getClass)

  @volatile private var problems: Vector[String] = Vector.empty

  /** What the core could not reach when it last tried, for the page to show. */
  def unreachable: Vector[String] = problems

  def run(w: Wiring, client: ComponentClient): Unit =
    val found = Vector.newBuilder[String]
    def attempt(what: String)(body: => Unit): Unit =
      try body
      catch
        case e: Exception =>
          log.warn(s"start-up: $what: ${e.getMessage}")
          found += s"$what: ${e.getMessage}"
    attempt("setting the project's registry credential") {
      w.controlPlane.setRegistry("ghcr.io", w.config.github.registryUser, w.config.github.registryToken)
    }
    attempt("reading the identity provider's keys")(w.oidc.keysJson(): Unit)
    // Only where a leave could be served: the page and an actor work without it.
    if w.config.actingServices.nonEmpty then
      attempt("asking the identity provider about roles, which every leave needs") {
        w.builders.obstacle() match
          case Some(Standing.NotAllowed) =>
            throw OidcFailure(s"it refused. Turn on service accounts for the client ${w.config.oidc.clientId} and give its service account the role view-users of realm-management")
          case Some(_) =>
            throw OidcFailure(s"it did not answer at ${w.config.oidc.backchannel}, where the core reaches it")
          case None => ()
      }
    attempt("reaching GitHub")(w.github.repository(): Unit)
    attempt("reaching the control plane")(w.controlPlane.service(w.config.application): Unit)
    attempt("resuming a change that was confirmed and not started") {
      val instance = client.forEventSourcedEntity(InstanceEntity.Id).call(InstanceEntity.get).invoke()
      for
        changeId   <- instance.changeInProgress
        proposalId <- instance.changeProposal
      do
        val flow = client.forWorkflow(EntityId(changeId)).call(ChangeWorkflow.flow).invoke()
        if flow.status == ChangeFlow.NotStarted then
          val proposal = client.forEventSourcedEntity(EntityId(proposalId))
          // The core may have stopped after the change began and before the proposal was confirmed:
          // the instance kept who confirmed, so the proposal and the change's record still say.
          for by <- instance.changeConfirmed if proposal.call(ProposalEntity.get).invoke().status == ProposalState.Open do
            proposal.call(ProposalEntity.confirm).invoke(Confirm(changeId, by.by, by.at, by.acting)): Unit
          val p = proposal.call(ProposalEntity.get).invoke()
          p.proposal.foreach(prop => ForgeApi.startChange(client, changeId, prop, p.decidedBy.getOrElse(""), p.acting))
        else if flow.status == ChangeFlow.Running then Heartbeat.arm(Heartbeat.Change, changeId)
    }
    problems = found.result()
    if problems.isEmpty then log.info("start-up: every dependency answered")
