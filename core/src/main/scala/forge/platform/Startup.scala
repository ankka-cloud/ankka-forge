package forge.platform

import ankka.core.EntityId
import ankka.sdk.ComponentClient
import forge.Wiring
import forge.api.ForgeApi
import forge.application.{ChangeFlow, ChangeWorkflow, Heartbeat, InstanceEntity, ProposalEntity}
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
          val p = client.forEventSourcedEntity(EntityId(proposalId)).call(ProposalEntity.get).invoke()
          p.proposal.foreach(prop => ForgeApi.startChange(client, changeId, prop, p.decidedBy.getOrElse("")))
        else if flow.status == ChangeFlow.Running then Heartbeat.arm(Heartbeat.Change, changeId)
    }
    attempt("scheduling the identity provider's keys to be re-read")(forge.application.KeysRefresh.arm(0))
    problems = found.result()
    if problems.isEmpty then log.info("start-up: every dependency answered")
