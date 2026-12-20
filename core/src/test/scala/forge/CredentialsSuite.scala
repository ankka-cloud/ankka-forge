package forge

import ankka.agent.Json
import forge.domain.{Samples, Stage}
import forge.fakes.ChangeScripts

/**
 * FR-058 and FR-059: after a change and a question, no configured credential appears in anything
 * the core stores, shows, deploys, writes to the repository, or gives a model.
 */
class CredentialsSuite extends ChangeScripts:

  test("no credential reaches a model, a page, a descriptor or the repository") {
    val carol = builder()
    val p = propose(carol, Samples.stock, "Run the stock room.")
    scriptBuilder(Map("src/components.ts" -> "// one\n"))
    val changeId = confirm(carol, p)
    assertEquals(ended(changeId).outcome.map(_.result), Some(Stage.Done))
    model
      .expectToolCall("application_status", Json.obj())
      .expectToolCall("read_change", Json.obj("changeId" -> Json.str(changeId)))
      .expectText("All is well.")
    val talk = conversation(carol)
    say(carol, talk, "How is it doing?"): Unit

    val shown = Vector(
      "/api/instance", "/api/changes", s"/api/changes/$changeId", "/api/conversations", s"/api/conversations/$talk", s"/api/proposals/$p", "/auth/me"
    ).map(carol.get(_).body())
    val toModels    = model.requests.map(_.toString)
    val deployed    = controlPlane.applies.map(_.toString)
    val repository  = github.history("main") ++ github.head("main").toVector.flatMap(_.tree.values.map(String(_, "UTF-8")))
    val everything  = (shown ++ toModels ++ deployed ++ repository).mkString("\n")
    for secret <- config.secrets do
      assert(!everything.contains(secret), s"a configured credential appeared (${secret.take(6)}…)")
    // The application's model key is a reference, never a value.
    assert(controlPlane.applies.forall(a => !a.env.contains("ANTHROPIC_API_KEY")))
  }
