package forge.proving

import ankka.agent.Json
import forge.domain.{Samples, Stage}
import forge.fakes.ChangeScripts

/** FR-027a: a version with a route outside the access check never runs. */
class ProbeSuite extends ChangeScripts:

  private lazy val carol = builder()

  test("a version with a route that answers a caller with no credentials fails proving, naming the route") {
    application.leaky = _ => true
    val p = propose(carol, Samples.stock, "Run the stock room.")
    model
      .expectToolCall("write_file", Json.obj("path" -> Json.str("src/components.ts"), "content" -> Json.str("// leaky\n")))
      .expectToolCall("check", Json.obj("message" -> Json.str("Leaky")))
      .expectToolCall("prove", Json.obj())
      .expectFailTask("A route is open.")
    val c = ended(confirm(carol, p))
    assertEquals(c.outcome.map(_.result), Some(Stage.Failed), explain(c))
    val probe = c.steps.find(_.kind == "probe").getOrElse(fail(explain(c)))
    assert(probe.detail.exists(_.render.contains("GET /items answered a caller with no credentials 200")), explain(c))
    // What the agent was told is what the step shows.
    assert(model.requests.exists(_.toString.contains("answered a caller with no credentials")), "the agent was told which route")
    assertEquals(controlPlane.appliesTo("application"), Vector.empty)
    assertEquals(instance.running, None)
  }
