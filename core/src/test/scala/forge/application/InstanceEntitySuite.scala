package forge.application

import ankka.core.ErrorCode
import ankka.testkit.EventSourcedTestKit
import forge.domain.{Samples, Version}

import java.time.Instant

/** The one place a change begins: one at a time, and only on the purpose a proposal was made from. */
class InstanceEntitySuite extends munit.FunSuite:

  private val at = Instant.parse("2026-10-01T10:00:00Z")
  private val v1 = Version("v-1", "abc1234", "ghcr.io/x/application:abc1234", "{}", at)

  test("a change begins on the current revision, and a second is refused while it runs") {
    val kit   = EventSourcedTestKit.of(InstanceEntity, "instance")
    val first = kit.call(InstanceEntity.beginChange)(BeginChange("c-1", "p-1", 0, "Carol", at))
    assertEquals(first.events.size, 1)
    val again = kit.call(InstanceEntity.beginChange)(BeginChange("c-1", "p-1", 0, "Carol", at))
    assert(again.events.isEmpty, "beginning the same change twice is harmless")
    val second = kit.call(InstanceEntity.beginChange)(BeginChange("c-2", "p-2", 0, "Dana", at))
    assertEquals(second.error.code, ErrorCode.Conflict)
    assertEquals(kit.currentState.changeInProgress, Some("c-1"))
  }

  test("a proposal made from an older revision cannot begin a change") {
    val kit = EventSourcedTestKit.of(InstanceEntity, "instance")
    kit.call(InstanceEntity.beginChange)(BeginChange("c-1", "p-1", 0, "Carol", at)): Unit
    kit.call(InstanceEntity.completeChange)(CompleteChange("c-1", Samples.stock, v1, "r1", 1, at)): Unit
    assertEquals(kit.currentState.revision, 1)
    val stale = kit.call(InstanceEntity.beginChange)(BeginChange("c-2", "p-2", 0, "Carol", at))
    assertEquals(stale.error.code, ErrorCode.Conflict)
    assert(stale.errorMessage.contains("revision"))
  }

  test("an abandoned first change leaves no purpose and an application that failed") {
    val kit = EventSourcedTestKit.of(InstanceEntity, "instance")
    kit.call(InstanceEntity.beginChange)(BeginChange("c-1", "p-1", 0, "Carol", at)): Unit
    kit.call(InstanceEntity.abandonChange)(AbandonChange("c-1", None, at)): Unit
    assertEquals(kit.currentState.purpose, None)
    assertEquals(kit.currentState.application, InstanceState.Failed)
    assertEquals(kit.currentState.changeInProgress, None)
  }

  test("completing records the purpose, the running version and the one before it") {
    val kit = EventSourcedTestKit.of(InstanceEntity, "instance")
    kit.call(InstanceEntity.beginChange)(BeginChange("c-1", "p-1", 0, "Carol", at)): Unit
    kit.call(InstanceEntity.completeChange)(CompleteChange("c-1", Samples.stock, v1, "r1", 1, at)): Unit
    kit.call(InstanceEntity.beginChange)(BeginChange("c-2", "p-2", 1, "Carol", at)): Unit
    val v2 = v1.copy(id = "v-2", commit = "def5678")
    kit.call(InstanceEntity.completeChange)(CompleteChange("c-2", Samples.stock.copy(revision = 2), v2, "r2", 1, at)): Unit
    assertEquals(kit.currentState.running.map(_.id), Some("v-2"))
    assertEquals(kit.currentState.previous.map(_.id), Some("v-1"))
    assertEquals(kit.currentState.lastProvenRun, Some("r2"))
    assertEquals(kit.currentState.changes, Vector("c-2", "c-1"))
  }
