package forge.api

import ankka.agent.Json
import forge.application.Acting
import forge.domain.{Samples, Stage}
import forge.fakes.ChangeScripts

import java.net.http.HttpResponse

/** features/core/access.feature: each test is named for its scenario (spec 003, User Story 1). */
class ActorAccessSuite extends ChangeScripts:

  private lazy val carol = builder("carol")

  private def error(r: HttpResponse[String]): Option[String] = json(r.body())("error").flatMap(_.asString)

  /** A refusal, in the words the contract gives, repeating none of the token's text. */
  private def refused(by: Actor, r: HttpResponse[String], status: Int, words: String): Unit =
    assertEquals(r.statusCode(), status, r.body())
    assertEquals(error(r), Some(words))
    for part <- by.token.split('.') if part.length > 8 do assert(!r.body().contains(part), "the refusal repeats the token")

  test("a builder's token opens the core without a session") {
    val p     = propose(carol, Samples.stock, "Run the stock room.")
    val talk  = json(carol.get("/api/conversations").body()).asArray.get.head("id").flatMap(_.asString).get
    val smith = actorFor("carol")
    for path <- Seq("/api/instance", "/api/conversations", s"/api/conversations/$talk", s"/api/proposals/$p", "/api/changes") do
      val answer = smith.get(path)
      assertEquals(answer.statusCode(), 200, path)
      assertEquals(answer.body(), carol.get(path).body(), path)
  }

  test("a changing call with a token needs no CSRF value") {
    val p = propose(carol, Samples.stock, "Run the stock room.")
    assertEquals(actorFor("carol").post(s"/api/proposals/$p/discard").statusCode(), 204)
    assertEquals(json(carol.get(s"/api/proposals/$p").body())("status").flatMap(_.asString), Some("discarded"))
  }

  test("a token of a person without the builder role is refused") {
    identity.roles("dave") = Set("forge-application-user")
    val smith = actorFor("dave")
    refused(smith, smith.get("/api/instance"), 403, "you do not have the builder role")
    refused(smith, smith.post("/api/conversations"), 403, "you do not have the builder role")
  }

  for (fault, words) <- Seq(
      "has expired"                      -> "the token has expired",
      "is malformed"                     -> "the token was refused",
      "another identity provider issued" -> "the token was refused",
      "was issued for another instance"  -> "the token is not for this instance"
    )
  do
    test(s"a token that cannot be verified is refused: $fault") {
      carol: Unit
      val smith = Actor(identity.faulty("carol", "smith")(fault))
      refused(smith, smith.get("/api/instance"), 401, words)
      assertEquals(Browser().get("/api/instance").statusCode(), 401)
    }

  test("a token naming an actor the instance does not list is refused") {
    carol: Unit
    val scribe = actorFor("carol", azp = "scribe")
    refused(scribe, scribe.get("/api/instance"), 403, "this instance does not admit the actor scribe")
  }

  test("a token that names no actor is refused") {
    carol: Unit
    val nobody = Actor(identity.token("carol"))
    refused(nobody, nobody.get("/api/instance"), 403, "the token names no actor")
  }

  test("an instance that lists no actor admits no token") {
    carol: Unit
    val smith = actorFor("carol")
    admitting(Set.empty) {
      refused(smith, smith.get("/api/instance"), 403, "this instance does not admit the actor smith")
    }
    assertEquals(smith.get("/api/instance").statusCode(), 200)
  }

  test("an actor sees the conversations of the person it acts for") {
    val erin   = builder("erin")
    val hers   = conversation(carol)
    val erins  = conversation(erin)
    val smith  = actorFor("carol")
    val listed = json(smith.get("/api/conversations").body()).asArray.get.flatMap(_("id")).flatMap(_.asString)
    assert(listed.contains(hers))
    assert(!listed.contains(erins))
    assertEquals(smith.get(s"/api/conversations/$erins").statusCode(), 404)
  }

  test("a changing call with a session still needs the CSRF value") {
    val p = propose(carol, Samples.stock, "Run the stock room.")
    assertEquals(carol.send("POST", s"/api/proposals/$p/confirm", csrf = false).statusCode(), 403)
    assertEquals(instance.changeInProgress, None)
  }

  test("a token issued after the builder role is withdrawn is refused") {
    identity.roles("gwen") = Set("forge-builder")
    assertEquals(actorFor("gwen").get("/api/instance").statusCode(), 200)
    identity.roles("gwen") = Set.empty
    val smith = actorFor("gwen")
    refused(smith, smith.get("/api/instance"), 403, "you do not have the builder role")
  }

  test("a refused token is not rescued by a session") {
    val scribe = actorFor("carol", azp = "scribe")
    assertEquals(carol.get("/api/instance").statusCode(), 200)
    refused(scribe, scribe.send("GET", "/api/instance", cookie = carol.cookie), 403, "this instance does not admit the actor scribe")
  }

  test("an Authorization header of another scheme is refused") {
    carol: Unit
    val basic = Actor(identity.token("carol", azp = Some("smith")), scheme = "Basic")
    refused(basic, basic.get("/api/instance"), 401, "the token was refused")
    refused(basic, basic.send("GET", "/api/instance", cookie = carol.cookie), 401, "the token was refused")
  }

  test("an actor takes a request from a question to an outcome, and its confirming is refused as at the page") {
    carol: Unit
    val smith  = actorFor("carol")
    val first  = propose(smith, Samples.stock, "Run the stock room.")
    val second = propose(smith, Samples.stock, "Run the stock room, again.")
    scriptBuilder(Map("src/lib.rs" -> "// one\n"))
    val changeId = confirm(smith, first, Some("utterance u-7"))

    def sameAsAtThePage(reason: String): Unit =
      val atPage  = carol.post(s"/api/proposals/$second/confirm")
      val through = smith.post(s"/api/proposals/$second/confirm")
      assertEquals(through.statusCode(), 409, through.body())
      assertEquals(error(through), Some(reason))
      assertEquals(through.body(), atPage.body())

    sameAsAtThePage("change-in-progress")
    eventually("the actor reads the outcome") {
      json(smith.get(s"/api/changes/$changeId").body())("outcome").flatMap(_("result")).flatMap(_.asString)
    }: Unit
    assertEquals(ended(changeId).outcome.map(_.result), Some(Stage.Done), explain(change(changeId)))
    assertEquals(change(changeId).confirmedBy, "Carol")
    assertEquals(change(changeId).acting, Some(Acting("smith", Some("utterance u-7"))))
    sameAsAtThePage("stale")
  }
