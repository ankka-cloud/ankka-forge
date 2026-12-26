package forge.api

import ankka.agent.Json
import forge.domain.{Purpose, Samples, Stage}
import forge.fakes.ChangeScripts

import java.net.http.HttpResponse

/** features/core/change-record.feature: each test is named for its scenario (spec 003, User Story 2). */
class ActingRecordSuite extends ChangeScripts:

  private lazy val carol = builder("carol")
  private lazy val smith = { carol: Unit; actorFor("carol") }
  private var made       = 0

  override def beforeEach(context: BeforeEach): Unit =
    super.beforeEach(context)
    github.ciOutcome = _ => Some("success" -> "")

  /** An open proposal; each differs from the last, because the instance refuses one that changes nothing. */
  private def proposed(): String =
    made += 1
    propose(carol, Samples.stock.copy(checks = Samples.stock.checks.map(c => c.copy(title = s"${c.title} ($made)"))): Purpose, "Run the stock room.")

  private def scripted(): Unit = scriptBuilder(Map("src/lib.rs" -> s"// $made\n"))

  /** A change through the actor, run to its end so the next test can confirm one. */
  private def through(words: String): (String, String) =
    val p = proposed()
    scripted()
    val c = confirm(smith, p, Some(words))
    assertEquals(ended(c).outcome.map(_.result), Some(Stage.Done), explain(change(c)))
    p -> c

  private def read(path: String): Json = json(carol.get(path).body())
  private def error(r: HttpResponse[String]): Option[String] = json(r.body())("error").flatMap(_.asString)
  private def acting(j: Json): Option[(String, Option[String])] =
    j("acting").flatMap(a => a("actor").flatMap(_.asString).map(_ -> a("reference").flatMap(_.asString)))

  private def noChangeFrom(p: String): Unit =
    assertEquals(instance.changeInProgress, None)
    assertEquals(read(s"/api/proposals/$p")("status").flatMap(_.asString), Some("open"))

  test("a change confirmed through an actor names the person, the actor and the reference") {
    val (p, c) = through("  utterance u-41 <b>&amp;</b> ")
    val seen   = read(s"/api/changes/$c")
    assertEquals(seen("confirmedBy").flatMap(_.asString), Some("Carol"))
    assertEquals(acting(seen), Some("smith" -> Some("utterance u-41 <b>&amp;</b>")))
    val decided = read(s"/api/proposals/$p")
    assertEquals(decided("decidedBy").flatMap(_.asString), Some("Carol"))
    assertEquals(acting(decided), acting(seen))
  }

  test("a change confirmed at the page names no actor") {
    val p = proposed()
    scripted()
    val c = confirm(carol, p)
    ended(c): Unit
    val seen = carol.get(s"/api/changes/$c").body()
    assertEquals(json(seen)("confirmedBy").flatMap(_.asString), Some("Carol"))
    assert(seen.contains("\"acting\":null"), seen.take(400))
  }

  test("the actor is taken from the token, never from what the call says") {
    val p = proposed()
    scripted()
    val r = smith.post(s"/api/proposals/$p/confirm", Json.obj("reference" -> Json.str("u-41"), "actor" -> Json.str("scribe")).render)
    assertEquals(r.statusCode(), 201, r.body())
    val c = json(r.body())("id").flatMap(_.asString).get
    ended(c): Unit
    assertEquals(acting(read(s"/api/changes/$c")), Some("smith" -> Some("u-41")))
  }

  test("a reference given without an actor is refused") {
    val p = proposed()
    val r = carol.post(s"/api/proposals/$p/confirm", reference("utterance u-41"))
    assertEquals(r.statusCode(), 400)
    assertEquals(error(r), Some("a reference needs an actor"))
    noChangeFrom(p)
  }

  test("a reference longer than the limit is refused") {
    val p = proposed()
    val r = smith.post(s"/api/proposals/$p/confirm", reference("é" * 501))
    assertEquals(r.statusCode(), 400)
    assertEquals(error(r), Some("a reference is at most 500 characters"))
    noChangeFrom(p)
    // Characters, not UTF-16 units: each of these is two.
    assertEquals(smith.post(s"/api/proposals/$p/discard", reference("🙂" * 500)).statusCode(), 204)
    assertEquals(acting(read(s"/api/proposals/$p")), Some("smith" -> Some("🙂" * 500)))
  }

  test("confirming through an actor without a reference is refused") {
    val p = proposed()
    for body <- Seq("", "{}", reference("   ")) do
      val r = smith.post(s"/api/proposals/$p/confirm", body)
      assertEquals(r.statusCode(), 400, body)
      assertEquals(error(r), Some("an actor needs a reference to confirm"))
    noChangeFrom(p)
  }

  test("an actor may discard without a reference") {
    val p = proposed()
    assertEquals(smith.post(s"/api/proposals/$p/discard").statusCode(), 204)
    assertEquals(acting(read(s"/api/proposals/$p")), Some("smith" -> None))
  }

  test("the list of changes shows the actor beside who confirmed") {
    val (_, c) = through("utterance u-41")
    val row    = read("/api/changes").asArray.get.find(_("id").flatMap(_.asString).contains(c)).get
    assertEquals(row("confirmedBy").flatMap(_.asString), Some("Carol"))
    assertEquals(acting(row), Some("smith" -> Some("utterance u-41")))
  }

  test("confirming twice keeps the first record") {
    val (p, c) = through("utterance u-41")
    assertEquals(confirm(carol, p), c)
    assertEquals(confirm(smith, p, Some("utterance u-99")), c)
    assertEquals(acting(read(s"/api/changes/$c")), Some("smith" -> Some("utterance u-41")))
    assertEquals(acting(read(s"/api/proposals/$p")), Some("smith" -> Some("utterance u-41")))
  }

  test("a proposal discarded through an actor names the actor and the reference") {
    val p = proposed()
    assertEquals(smith.post(s"/api/proposals/$p/discard", reference("utterance u-42")).statusCode(), 204)
    val seen = read(s"/api/proposals/$p")
    assertEquals(seen("status").flatMap(_.asString), Some("discarded"))
    assertEquals(seen("decidedBy").flatMap(_.asString), Some("Carol"))
    assertEquals(acting(seen), Some("smith" -> Some("utterance u-42")))
  }

  test("a change cancelled through an actor names the actor and the reference") {
    github.ciOutcome = _ => None // the check run is still going when the actor cancels
    val p = proposed()
    model
      .expectToolCall("write_file", Json.obj("path" -> Json.str("src/lib.rs"), "content" -> Json.str("// slow\n")))
      .expectToolCall("check", Json.obj("message" -> Json.str("Slow checks")))
      .expectText("Stopped.")
    val c = confirm(carol, p)
    eventually("the change is checking")(Option.when(change(c).stage == Stage.Checking)(()))
    assertEquals(smith.post(s"/api/changes/$c/cancel", reference("utterance u-43")).statusCode(), 202)
    github.ciOutcome = _ => Some("success" -> "")
    assertEquals(ended(c).outcome.map(_.result), Some(Stage.Cancelled), explain(change(c)))
    val seen = read(s"/api/changes/$c")
    assertEquals(seen("cancel").flatMap(_("by")).flatMap(_.asString), Some("Carol"))
    assertEquals(seen("cancel").flatMap(acting), Some("smith" -> Some("utterance u-43")))
    assertEquals(seen("outcome").flatMap(_("reason")).flatMap(_.asString), Some("cancelled by Carol through smith (reference: utterance u-43)"))
    assertEquals(acting(seen), None, "it was confirmed at the page")
  }

  test("a question asked through an actor names the actor and the reference") {
    model.expectText("3 of widget are reserved.")
    val talk = conversation(smith)
    val sent = smith.post(s"/api/conversations/$talk/messages",
      Json.obj("text" -> Json.str("How much of widget is reserved?"), "reference" -> Json.str("utterance u-44")).render)
    assertEquals(sent.statusCode(), 202, sent.body())
    val turn = read(s"/api/turns/${json(sent.body())("id").flatMap(_.asString).get}")
    assertEquals(turn("askedByName").flatMap(_.asString), Some("Carol"))
    assertEquals(acting(turn), Some("smith" -> Some("utterance u-44")))
  }
