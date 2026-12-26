package forge.application

import ankka.core.EntityId
import forge.Wiring
import forge.domain.{Samples, Stage}
import forge.fakes.ChangeScripts
import forge.platform.Startup

import java.time.Instant

/** A core stopped after a change began and before its proposal was confirmed still records who confirmed. */
class ConfirmInterruptedSuite extends ChangeScripts:

  private lazy val carol = builder()

  test("a change begun and never confirmed is confirmed and started as the person's, through the actor") {
    val proposalId = propose(carol, Samples.stock, "Run the stock room.")
    scriptBuilder(Map("src/lib.rs" -> "// one\n"))
    val at     = Instant.parse("2026-12-26T10:00:00Z")
    val acting = Some(Acting("smith", Some("utterance u-41")))
    // All the confirm route did before the core stopped.
    kit.componentClient.forEventSourcedEntity(InstanceEntity.Id).call(InstanceEntity.beginChange)
      .invoke(BeginChange("c-interrupted", proposalId, 0, "Carol", at, acting)): Unit

    Startup.run(Wiring.current, kit.componentClient)

    val proposal = kit.componentClient.forEventSourcedEntity(EntityId(proposalId)).call(ProposalEntity.get).invoke()
    assertEquals((proposal.status, proposal.changeId, proposal.decidedBy, proposal.acting),
      (ProposalState.Confirmed, Some("c-interrupted"), Some("Carol"), acting))
    val c = ended("c-interrupted")
    assertEquals(c.outcome.map(_.result), Some(Stage.Done), explain(c))
    assertEquals((c.confirmedBy, c.acting), ("Carol", acting))
  }
