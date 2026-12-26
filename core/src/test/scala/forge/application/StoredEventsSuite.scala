package forge.application

import ankka.core.Serializer
import forge.domain.Limits

import java.time.Instant

/**
 * FR-026 of spec 003: what specs 001 and 002 stored, as they stored it (each captured from the code
 * before `acting` was added), still reads, as acts made at the page.
 */
class StoredEventsSuite extends munit.FunSuite:

  private val at = Instant.parse("2026-12-01T10:00:00Z")

  private def reads[A](serializer: Serializer[A], stored: String, as: A)(using munit.Location): Unit =
    assertEquals(serializer.fromBytes(stored.getBytes("UTF-8")), as)

  test("a change's events") {
    reads(ChangeEntity.eventSerializer,
      """{"type":"Began","id":"c-1","proposalId":"p-1","request":"Run it","confirmedBy":"Carol","branch":"change/c-1","limits":{"attempts":12,"tokens":100,"minutes":45},"at":"2026-12-01T10:00:00Z"}""",
      ChangeEvent.Began("c-1", "p-1", "Run it", "Carol", "change/c-1", Limits(12, 100, 45), at, None))
    reads(ChangeEntity.eventSerializer, """{"type":"CancelRequested","by":"Carol","at":"2026-12-01T10:00:00Z"}""",
      ChangeEvent.CancelRequested("Carol", at, None))
  }

  test("a proposal's events") {
    reads(ProposalEntity.eventSerializer, """{"type":"Confirmed","changeId":"c-1","by":"Carol","at":"2026-12-01T10:00:00Z"}""",
      ProposalEvent.Confirmed("c-1", "Carol", at, None))
    reads(ProposalEntity.eventSerializer, """{"type":"Discarded","by":"Carol","at":"2026-12-01T10:00:00Z"}""",
      ProposalEvent.Discarded("Carol", at, None))
  }

  test("an instance's beginning of a change, and its state") {
    reads(InstanceEntity.eventSerializer, """{"type":"ChangeBegun","changeId":"c-1","proposalId":"p-1","by":"Carol","at":"2026-12-01T10:00:00Z"}""",
      InstanceEvent.ChangeBegun("c-1", "p-1", "Carol", at, None))
    reads(InstanceEntity.stateSerializer, """{"changeInProgress":"c-1","changeProposal":"p-1"}""",
      InstanceState(changeInProgress = Some("c-1"), changeProposal = Some("p-1")))
  }

  test("a turn's asking") {
    reads(TurnEntity.eventSerializer,
      """{"type":"Asked","ask":{"id":"t-1","conversationId":"k-1","askedBy":"carol","askedByName":"Carol","text":"How?","duringChange":null,"at":"2026-12-01T10:00:00Z"}}""",
      TurnEvent.Asked(Ask("t-1", "k-1", "carol", "Carol", "How?", None, at, None)))
  }

  test("the states, and a change workflow that was running") {
    reads(ChangeEntity.stateSerializer,
      """{"id":"c-1","proposalId":"p-1","request":"Run it","confirmedBy":"Carol","confirmedAt":"2026-12-01T10:00:00Z","stage":"proving","cancel":{"by":"Carol","at":"2026-12-01T10:00:00Z"}}""",
      ChangeRecord("c-1", "p-1", "Run it", "Carol", Some(at), "proving", cancel = Some(CancelRequest("Carol", at))))
    reads(ProposalEntity.stateSerializer, """{"status":"confirmed","changeId":"c-1","decidedBy":"Carol","decidedAt":"2026-12-01T10:00:00Z"}""",
      ProposalState(None, "confirmed", Some("c-1"), Some("Carol"), Some(at)))
    reads(TurnEntity.stateSerializer, """{"id":"t-1","conversationId":"k-1","askedBy":"carol","askedByName":"Carol","text":"How?","askedAt":"2026-12-01T10:00:00Z"}""",
      Turn("t-1", "k-1", "carol", "Carol", "How?", Some(at)))
    reads(ChangeWorkflow.stateSerializer, """{"changeId":"c-1","proposalId":"p-1","request":"Run it","by":"Carol","branch":"change/c-1","status":"running"}""",
      ChangeFlow("c-1", "p-1", "Run it", "Carol", "change/c-1", status = "running"))
  }
