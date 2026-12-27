package forge.api

import ankka.core.EntityId
import ankka.http.Caller
import forge.Wiring
import forge.application.*
import forge.domain.{Limits, Samples}
import forge.fakes.{ChangeScripts, Logged}
import forge.platform.Startup

import java.net.http.HttpResponse
import java.time.Instant

/** features/core/leave-access.feature: each test is named for its scenario (spec 004, User Stories 1 and 2). */
class LeaveAccessSuite extends ChangeScripts:

  private lazy val carol  = builder("carol")
  private lazy val logged = Logged()
  private val sent        = java.util.concurrent.ConcurrentLinkedQueue[String]()

  override def beforeAll(): Unit =
    logged: Unit
    super.beforeAll()

  /** An answer about a person is a minute old between tests, so none decides the next. */
  override def beforeEach(context: BeforeEach): Unit =
    super.beforeEach(context)
    carol: Unit
    answersClock.pass(61)
    identity.instead = None
    identity.mayAsk = Some(true)

  override def afterAll(): Unit =
    try
      for token <- sent.toArray(Array.empty[String]); line <- logged.lines do
        assert(!line.contains(token.split('.').last), s"a leave token was logged: ${line.take(80)}")
    finally
      logged.stop()
      super.afterAll()

  private def error(r: HttpResponse[String]): Option[String] = json(r.body())("error").flatMap(_.asString)

  /** A refusal in the contract's words, holding no part of the leave token and not the person's subject. */
  private def refused(by: ActingService, r: HttpResponse[String], status: Int, words: String, person: String = "carol"): Unit =
    sent.add(by.token): Unit
    assertEquals(r.statusCode(), status, r.body())
    assertEquals(error(r), Some(words))
    for part <- by.token.split('.') if part.length > 8 do assert(!r.body().contains(part), "the refusal repeats the leave token")
    assert(!r.body().toLowerCase.contains(person), "the refusal names the person")

  private def startedChange(): String =
    val id = s"c-${java.util.UUID.randomUUID().toString.take(8)}"
    kit.componentClient.forEventSourcedEntity(EntityId(id)).call(ChangeEntity.begin)
      .invoke(BeginRecord(id, "p-1", "Run it", "Carol", s"change/$id", Limits(12, 100, 45), Instant.now())): Unit
    id

  private val NotListed  = "this instance does not admit the acting service"
  private val NotBuilder = "the person does not have the builder role"

  // ── User Story 1 ──────────────────────────────────────────────────────────

  test("a listed acting service reads the core under a builder's leave") {
    val p     = propose(carol, Samples.stock, "Run the stock room.")
    val talk  = json(carol.get("/api/conversations").body()).asArray.get.head("id").flatMap(_.asString).get
    val turn  = json(carol.get(s"/api/conversations/$talk").body())("turns").flatMap(_.asArray).get.head("id").flatMap(_.asString).get
    val c     = startedChange()
    val smith = underLeave("carol")
    for path <- Seq("/api/instance", "/api/conversations", s"/api/conversations/$talk", s"/api/turns/$turn", s"/api/proposals/$p", "/api/changes", s"/api/changes/$c") do
      val answer = smith.get(path)
      assertEquals(answer.statusCode(), 200, s"$path ${answer.body()}")
      assertEquals(answer.body(), carol.get(path).body(), path)
  }

  test("an acting service sees the conversations of the person who gave the leave") {
    val hers   = conversation(carol)
    val erins  = conversation(builder("erin"))
    val smith  = underLeave("carol")
    val listed = json(smith.get("/api/conversations").body()).asArray.get.flatMap(_("id")).flatMap(_.asString)
    assert(listed.contains(hers))
    assert(!listed.contains(erins))
    assertEquals(smith.get(s"/api/conversations/$erins").statusCode(), 404)
  }

  for act <- Seq("confirms a proposal", "discards a proposal", "cancels a change", "begins a conversation", "asks in a conversation") do
    test(s"a leave opens no call that changes anything: $act") {
      val p     = propose(carol, Samples.stock, "Run the stock room.")
      val talk  = conversation(carol)
      val c     = startedChange()
      val talks = carol.get("/api/conversations").body()
      val smith = underLeave("carol")
      val answer = act match
        case "confirms a proposal"    => smith.post(s"/api/proposals/$p/confirm", reference("utterance u-7"))
        case "discards a proposal"    => smith.post(s"/api/proposals/$p/discard")
        case "cancels a change"       => smith.post(s"/api/changes/$c/cancel")
        case "begins a conversation"  => smith.post("/api/conversations")
        case "asks in a conversation" => smith.post(s"/api/conversations/$talk/messages", """{"text":"Hello"}""")
      refused(smith, answer, 403, "the leave is read only")
      assertEquals(json(carol.get(s"/api/proposals/$p").body())("status").flatMap(_.asString), Some("open"))
      assertEquals(instance.changeInProgress, None)
      assertEquals(change(c).cancel, None)
      assertEquals(carol.get("/api/conversations").body(), talks)
    }

  test("an acting service the instance does not list is refused") {
    val scribe = underLeave("carol", TheScribe)
    refused(scribe, scribe.get("/api/instance"), 403, s"$NotListed meetings/scribe")
  }

  test("an instance that lists no acting service admits no leave") {
    val smith = underLeave("carol")
    configured(config.copy(actingServices = Set.empty)) {
      refused(smith, smith.get("/api/instance"), 403, s"$NotListed meetings/smith")
    }
    assertEquals(smith.get("/api/instance").statusCode(), 200)
  }

  test("a listed acting service is never taken for an actor") {
    val named = actorFor("carol", azp = "meetings/smith")
    val r     = named.get("/api/instance")
    assertEquals(r.statusCode(), 403)
    assertEquals(error(r), Some("this instance does not admit the actor meetings/smith"))
  }

  test("a leave token sent by another service is refused") {
    val stolen = ActingService(underLeave("carol").token, TheScribe)
    refused(stolen, stolen.get("/api/instance"), 401, "authentication required")
  }

  test("a leave token that arrives from outside the platform is refused") {
    val outside = ActingService(underLeave("carol").token, Caller.Gateway)
    refused(outside, outside.get("/api/instance"), 401, "the token was refused")
  }

  for (fault, token) <- Seq[(String, () => String)](
      "has expired"                -> (() => platform.leaveToken("carol", TheSmith, identity.issuer, expiresIn = -120)),
      "is malformed"               -> (() => "not-a.leave-token.at-all-here"),
      "the platform did not issue" -> (() => platform.leaveToken("carol", TheSmith, identity.issuer, forged = true))
    )
  do
    test(s"a leave token that cannot be verified is refused: $fault") {
      val smith = ActingService(token(), TheSmith)
      refused(smith, smith.get("/api/instance"), 401, "authentication required")
    }

  test("a leave given by a person the identity provider does not know is refused") {
    val smith = ActingService(platform.leaveToken("carol", TheSmith, "https://id.elsewhere/realms/other"), TheSmith)
    refused(smith, smith.get("/api/instance"), 403, "the leave was given by a person this instance's identity provider does not know")
  }

  test("a leave token and a session together are decided by the leave") {
    identity.roles("dave") = Set("forge-application-user")
    val cookie = Map("Cookie" -> carol.cookie.get, "X-Forge-Csrf" -> carol.csrf)
    val smith  = underLeave("dave")
    refused(smith, smith.send("GET", "/api/instance", headers = cookie), 403, NotBuilder, "dave")
    refused(smith, smith.send("POST", "/api/conversations", headers = cookie), 403, "the leave is read only", "dave")
  }

  test("a leave opens neither sign-in nor the page") {
    for path <- Seq("/", "/auth/me", "/auth/token") do assertEquals(underLeave("carol").get(path).statusCode(), 403, path)
  }

  test("a leave that allows anything but reading opens nothing") {
    val smith = ActingService(platform.leaveToken("carol", TheSmith, identity.issuer, allows = "change"), TheSmith)
    for r <- Seq(smith.get("/api/instance"), smith.post("/api/conversations")) do
      refused(smith, r, 403, "this service does not know what a leave that allows 'change' allows")
  }

  test("the acting service is named from the leave, whatever the call says") {
    val scribe = underLeave("carol", TheScribe)
    val claims = Map("X-Acting-Service" -> "meetings/smith", "X-Forwarded-For" -> "meetings/smith")
    refused(scribe, scribe.send("GET", "/api/instance?service=meetings/smith", headers = claims), 403, s"$NotListed meetings/scribe")
  }

  // ── User Story 2 ──────────────────────────────────────────────────────────

  test("a leave given by a person without the builder role is refused") {
    identity.roles("dave") = Set("forge-application-user")
    val smith = underLeave("dave")
    refused(smith, smith.get("/api/instance"), 403, NotBuilder, "dave")
  }

  test("a withdrawn builder role is refused within a minute under a leave that still stands") {
    identity.roles("gwen") = Set("forge-builder")
    assertEquals(underLeave("gwen").get("/api/instance").statusCode(), 200)
    identity.roles("gwen") = Set.empty
    assertEquals(underLeave("gwen").get("/api/instance").statusCode(), 200, "the answer is still young")
    answersClock.pass(60)
    val smith = underLeave("gwen")
    refused(smith, smith.get("/api/instance"), 403, NotBuilder, "gwen")
  }

  test("a person made a builder is admitted within a minute") {
    identity.roles("hugo") = Set("forge-application-user")
    val smith = underLeave("hugo")
    refused(smith, smith.get("/api/instance"), 403, NotBuilder, "hugo")
    identity.roles("hugo") = Set("forge-builder")
    answersClock.pass(60)
    assertEquals(underLeave("hugo").get("/api/instance").statusCode(), 200)
  }

  test("the core refuses a leave when it cannot ask the identity provider") {
    assertEquals(underLeave("carol").get("/api/instance").statusCode(), 200)
    identity.instead = Some(503)
    answersClock.pass(60)
    val smith = underLeave("carol")
    refused(smith, smith.get("/api/instance"), 503, "the identity provider could not be asked")
  }

  test("an instance that cannot ask about roles admits no leave") {
    identity.mayAsk = Some(false)
    val smith = underLeave("carol")
    refused(smith, smith.get("/api/instance"), 403, "this instance admits no leave: it may not ask its identity provider about roles")
  }

  test("a session and an actor are answered while the identity provider cannot be asked about roles") {
    for state <- Seq(() => identity.mayAsk = None, () => identity.instead = Some(503)) do
      state()
      assertEquals(carol.get("/api/instance").statusCode(), 200)
      assertEquals(actorFor("carol").get("/api/instance").statusCode(), 200)
  }

  test("an instance that lists an acting service and cannot ask says so when it starts") {
    def said(): Option[String] =
      answersClock.pass(61)
      Startup.run(Wiring.current, kit.componentClient)
      Startup.unreachable.find(_.contains("about roles"))
    assertEquals(said(), None)
    identity.mayAsk = Some(false)
    assert(said().exists(s => s.contains("service accounts") && s.contains("view-users")), said().toString)
    assert(logged.lines.exists(_.contains("view-users")))
    configured(config.copy(actingServices = Set.empty))(assertEquals(said(), None))
  }
