package forge.application

import ankka.agent.Json
import ankka.core.EntityId
import forge.agents.BuildResult
import forge.domain.{Purpose, Samples, Stage}
import forge.fakes.ChangeScripts
import forge.proving.Deployment

import scala.concurrent.duration.DurationInt

/**
 * User Story 1 against the fakes: a stated purpose becomes a proposal, nothing exists until it is
 * confirmed, and on confirmation the agent's edits are checked, proven on the proving copy and only
 * then deployed as the running application.
 */
class ChangeWorkflowSuite extends ChangeScripts:

  test("a stated purpose becomes a running application, and nothing exists before it is confirmed") {
    val carol = builder()
    val proposalId = propose(carol, Samples.stock, "You run the stock room for a small shop.")

    // Nothing outside the core exists yet (FR-014).
    assertEquals(github.writes.toVector, Vector.empty)
    assertEquals(controlPlane.applies.toVector, Vector.empty)
    val proposal = json(carol.get(s"/api/proposals/$proposalId").body())
    assertEquals(proposal("status").flatMap(_.asString), Some("open"))

    scriptBuilder(Map("src/lib.rs" -> "pub fn components(app: forge::App) -> forge::App { app }\n"), "The stock room")
    val confirmed = carol.post(s"/api/proposals/$proposalId/confirm")
    assertEquals(confirmed.statusCode(), 201, confirmed.body())
    val changeId = json(confirmed.body())("id").flatMap(_.asString).get

    val change = ended(changeId)
    assertEquals(change.outcome.map(_.result), Some(Stage.Done), change.outcome.toString + "\n" + change.steps.map(_.summary).mkString("\n"))

    // One repository, the template, the purpose and one commit for the agent's edit.
    assertEquals(github.count("create-repository"), 1)
    assertEquals(github.writes.count(_.startsWith("create-commit")), 3, github.writes.mkString("\n"))
    assert(github.text("main", "PURPOSE.md").exists(_.contains("Runs the stock room")))
    assert(github.head("main").exists(_.message.contains(s"Forge-Edit: $changeId.1")), github.head("main").map(_.message).toString)

    // Proven, then deployed and exposed as the running application.
    assertEquals(controlPlane.appliesTo("application-proving-1").size, 1)
    assertEquals(controlPlane.appliesTo("application").size, 1)
    assertEquals(controlPlane.appliesTo("application").head.env("FORGE_MODE"), "running")
    assertEquals(controlPlane.appliesTo("application-proving-1").head.env("FORGE_MODE"), "proving")
    // The platform verifies people's tokens for both, against the identity provider's own keys.
    for deployment <- Seq("application", "application-proving-1") do
      val env = controlPlane.appliesTo(deployment).head.env
      assertEquals(env("ANKKA_AUTH_ISSUERS"), "users")
      assertEquals(env("ANKKA_AUTH_USERS_ISSUER"), identity.issuer)
      assertEquals(env("ANKKA_AUTH_USERS_AUDIENCE"), "ankka-forge")
      assertEquals(env("ANKKA_AUTH_USERS_TYP"), "Bearer")
      assert(env("ANKKA_AUTH_USERS_JWKS_URL").endsWith("/protocol/openid-connect/certs"), env("ANKKA_AUTH_USERS_JWKS_URL"))
      assert(!env.contains("FORGE_JWKS"), env.keySet.toString)
    assert(controlPlane.calls.contains("expose application"))
    // Checks ran on the proving copy as stand-in users, never on the running application.
    assert(application.calls.exists(c => c.to == Deployment.Proving && c.method == "POST"))
    assert(!application.calls.exists(c => c.to == Deployment.Running && c.method == "POST"))

    val instance = json(carol.get("/api/instance").body())
    assertEquals(instance("application").flatMap(_.asString), Some("running"))
    assertEquals(instance("address").flatMap(_.asString), Some("https://application-shop.example"))
    assertEquals(instance("purpose").flatMap(_("revision")).flatMap(_.asDouble), Some(1.0))
    assertEquals(json(carol.get(s"/api/proposals/$proposalId").body())("status").flatMap(_.asString), Some("confirmed"))
  }
