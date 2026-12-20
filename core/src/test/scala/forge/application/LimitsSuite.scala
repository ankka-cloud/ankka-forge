package forge.application

import ankka.agent.Json
import forge.LimitsConfig
import forge.domain.{Samples, Stage}
import forge.fakes.ChangeScripts

import scala.concurrent.duration.{DurationInt, FiniteDuration}

/** User Story 3: a change that reaches a limit, or waits too long, ends saying which. */
class LimitsSuite extends ChangeScripts:

  override protected def limits: LimitsConfig = super.limits.copy(changeAttempts = 1)
  override protected def waitCheckRun: FiniteDuration = 2.seconds

  private lazy val carol = builder()

  override def beforeEach(context: BeforeEach): Unit =
    super.beforeEach(context)
    github.ciOutcome = _ => Some("success" -> "")
    controlPlane.unavailable = false

  test("a change that reaches its limit on attempts ends naming the limit, the stage and the last thing tried") {
    val p = propose(carol, Samples.stock, "Run the stock room.")
    model
      .expectToolCall("write_file", Json.obj("path" -> Json.str("src/components.ts"), "content" -> Json.str("// one\n")))
      .expectToolCall("check", Json.obj("message" -> Json.str("First try")))
      // The second attempt is refused, and the change ends whatever the agent does next.
      .expectToolCall("prove", Json.obj())
      .expectText("I am stuck.")
    val c = ended(confirm(carol, p))
    assertEquals(c.outcome.map(_.result), Some(Stage.Failed), explain(c))
    assert(c.outcome.exists(_.reason.contains("limit of 1 attempts")), explain(c))
    assertEquals(c.outcome.map(_.stageReached), Some(Stage.Writing))
    assert(c.outcome.flatMap(_.lastTried).exists(_.contains("First try")), explain(c))
    assertEquals(c.attempts, 1)
    assertEquals(controlPlane.applies.toVector, Vector.empty, "nothing was deployed")
  }

  test("a check run that never ends is a failed step naming the run") {
    github.ciOutcome = _ => None
    val p = propose(carol, Samples.stock.copy(summary = "Again."), "Run the stock room again.")
    model
      .expectToolCall("write_file", Json.obj("path" -> Json.str("src/components.ts"), "content" -> Json.str("// two\n")))
      .expectToolCall("check", Json.obj("message" -> Json.str("Never ends")))
      .expectFailTask("The checks never ended.")
    val c = ended(confirm(carol, p))
    assert(c.steps.exists(s => s.kind == "check-run" && s.summary.contains("did not end within")), explain(c))
    assertEquals(c.outcome.map(_.result), Some(Stage.Failed))
  }
