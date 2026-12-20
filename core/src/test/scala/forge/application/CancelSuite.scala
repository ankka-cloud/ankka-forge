package forge.application

import ankka.agent.Json
import forge.domain.{Samples, Stage}
import forge.fakes.ChangeScripts

/** User Story 3: cancelling, and a dependency that cannot be reached. */
class CancelSuite extends ChangeScripts:

  private lazy val carol = builder()

  override def beforeEach(context: BeforeEach): Unit =
    super.beforeEach(context)
    github.ciOutcome = _ => Some("success" -> "")
    controlPlane.unavailable = false

  test("a cancelled change lets its step finish, then edits and deploys nothing more") {
    github.ciOutcome = _ => None // the check run is still going when the builder cancels
    val p = propose(carol, Samples.stock, "Run the stock room.")
    model
      .expectToolCall("write_file", Json.obj("path" -> Json.str("src/components.ts"), "content" -> Json.str("// one\n")))
      .expectToolCall("check", Json.obj("message" -> Json.str("Slow checks")))
      .expectToolCall("prove", Json.obj())
      .expectText("Stopped.")
    val changeId = confirm(carol, p)
    eventually("the change is checking") {
      Option.when(change(changeId).stage == Stage.Checking)(())
    }
    val cancelled = carol.post(s"/api/changes/$changeId/cancel")
    assertEquals(cancelled.statusCode(), 202, cancelled.body())
    github.ciOutcome = _ => Some("success" -> "") // the step in progress finishes
    val c = ended(changeId)
    assertEquals(c.outcome.map(_.result), Some(Stage.Cancelled), explain(c))
    assert(c.outcome.exists(_.reason.contains("Carol")), explain(c))
    assertEquals(controlPlane.applies.toVector, Vector.empty, "nothing was deployed")
    assertEquals(c.commits.size, 1, "nothing was edited after the cancel")
    assertEquals(carol.post(s"/api/changes/$changeId/cancel").statusCode(), 409, "an ended change cannot be cancelled")
  }

  test("a control plane that cannot be reached is waited for, then named in the reason") {
    controlPlane.unavailable = true
    val p = propose(carol, Samples.stock.copy(summary = "Unreachable."), "Run the stock room, again.")
    model
      .expectToolCall("write_file", Json.obj("path" -> Json.str("src/components.ts"), "content" -> Json.str("// two\n")))
      .expectToolCall("check", Json.obj("message" -> Json.str("Checks")))
      .expectToolCall("prove", Json.obj())
      .expectText("Waiting.")
    val c = ended(confirm(carol, p))
    assertEquals(c.outcome.map(_.result), Some(Stage.Failed), explain(c))
    assert(c.outcome.exists(_.reason.contains("the platform's control plane could not be reached")), explain(c))
  }
