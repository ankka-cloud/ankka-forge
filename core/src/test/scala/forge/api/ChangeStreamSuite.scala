package forge.api

import ankka.core.EntityId
import forge.Wiring
import forge.application.*
import forge.domain.{Limits, Outcome, Samples, Stage}
import forge.fakes.ChangeScripts

import java.time.Instant
import java.util.UUID
import scala.concurrent.duration.DurationInt

/**
 * features/core/change-steps.feature: each test is named for its scenario (spec 003, User Story 3).
 * A change here is its record, written as the change workflow writes it, so a test says exactly what
 * happens and when; the last test follows a whole change.
 */
class ChangeStreamSuite extends ChangeScripts:

  // Quiet for a second, not fifteen, and held for six, not an hour; the defaults are asserted below.
  override protected def pace: Wiring.Pace = super.pace.copy(follow = Wiring.Follow(quiet = 1.second, longest = 6.seconds))

  private lazy val carol = builder("carol")

  private final class Recorded:
    val id             = s"c-${UUID.randomUUID().toString.take(8)}"
    private def entity = kit.componentClient.forEventSourcedEntity(EntityId(id))
    entity.call(ChangeEntity.begin).invoke(BeginRecord(id, "p-1", "Run it", "Carol", s"change/$id", Limits(12, 100, 45), Instant.now())): Unit
    def step(): Int                = entity.call(ChangeEntity.addStep).invoke(AddStep("note", "Something happened\nover two lines", at = Instant.now()))
    def steps(n: Int): Unit        = (1 to n).foreach(_ => step())
    def stage(stage: String): Unit = entity.call(ChangeEntity.enterStage).invoke(EnterStage(stage, Instant.now())): Unit
    def end(result: String): Unit  = entity.call(ChangeEntity.end).invoke(End(Outcome(result, "because", Stage.Proving), Instant.now())): Unit

  private def byToken(id: String, after: Option[Int] = None, expiresIn: Long = 300): Follower =
    carol: Unit
    val token = identity.token("carol", expiresIn = expiresIn, azp = Some("smith"))
    follow(id, after)(_.header("Authorization", s"Bearer $token"))

  private def bySession(browser: Browser, id: String): Follower = follow(id)(_.header("Cookie", browser.cookie.get))

  private def until(what: String)(check: => Boolean): Unit = eventually(what, 10.seconds)(Option.when(check)(()))

  test("a follower receives each step as it is recorded") {
    val c = Recorded()
    val f = byToken(c.id)
    for n <- 1 to 3 do
      c.step(): Unit
      val recorded = System.nanoTime()
      until(s"step $n")(f.steps == (1 to n).toVector)
      assert(System.nanoTime() - recorded < 2.seconds.toNanos, s"step $n took longer than two seconds")
    assertEquals(f.named("step").head("summary").flatMap(_.asString), Some("Something happened\nover two lines"))
    f.close()
  }

  test("a follower receives each stage the change reaches") {
    val c = Recorded()
    val f = byToken(c.id)
    until("the first stage")(f.stages == Vector("preparing"))
    // Faster than the stream reads: none may be skipped, and each falls where it happened.
    c.stage("writing"); c.step(): Unit; c.stage("checking"); c.stage("proving"); c.step(): Unit
    until("both steps")(f.steps == Vector(1, 2))
    val order = f.events.collect {
      case ("stage", j) => j("stage").flatMap(_.asString).get
      case ("step", j)  => j("n").flatMap(_.asDouble).get.toInt.toString
    }
    assertEquals(order, Vector("preparing", "writing", "1", "checking", "proving", "2"))
    f.close()
  }

  test("a follower that names a step receives only the steps after it") {
    val c = Recorded()
    c.steps(5)
    val f = byToken(c.id, after = Some(3))
    until("the later steps")(f.steps == Vector(4, 5))
    assertEquals(f.stages, Vector("preparing"))
    f.close()
  }

  test("a follower that names a step not yet recorded waits for the steps after it") {
    val c = Recorded()
    c.steps(5)
    val f = byToken(c.id, after = Some(9))
    c.step(): Unit
    until("a sign that the stream is open")(f.named("heartbeat").nonEmpty)
    assertEquals(f.steps, Vector.empty)
    f.close()
  }

  test("the stream ends with the outcome when the change ends") {
    val c = Recorded()
    val f = byToken(c.id)
    until("the stream is open")(f.events.nonEmpty)
    c.step(): Unit
    c.end(Stage.Done)
    until("the end")(f.ended)
    assertEquals(f.steps, Vector(1))
    assertEquals(f.outcome, Some("done"))
    assertEquals(f.events.last._1, "outcome")
    assert(!f.stages.contains("done"), "the outcome says how it ended, not a stage")
  }

  test("following a change that has ended gives its steps and ends") {
    val c = Recorded()
    c.steps(5)
    c.end(Stage.Failed)
    val f = byToken(c.id)
    until("the end")(f.ended)
    assertEquals(f.steps, Vector(1, 2, 3, 4, 5))
    assertEquals(f.outcome, Some("failed"))
  }

  test("following a change that does not exist is refused") {
    carol: Unit
    val r = actorFor("carol").get("/api/changes/c-none/steps")
    assertEquals(r.statusCode(), 404)
    assertEquals(json(r.body())("error").flatMap(_.asString), Some("no such change"))
  }

  test("a builder follows a change by session or by token") {
    val c     = Recorded()
    val page  = bySession(carol, c.id)
    val smith = byToken(c.id)
    c.step(): Unit
    until("both have the step")(page.steps == Vector(1) && smith.steps == Vector(1))
    page.close(); smith.close()
  }

  test("a person without the builder role does not follow a change") {
    val c = Recorded()
    identity.roles("dave") = Set("forge-application-user")
    val dave = Browser().signIn("dave")
    assertEquals(dave.get(s"/api/changes/${c.id}/steps").statusCode(), 403)
    assertEquals(Browser().get(s"/api/changes/${c.id}/steps").statusCode(), 401)
  }

  test("a stream ends when its token expires") {
    val c = Recorded()
    val f = byToken(c.id, expiresIn = 3)
    until("the stream is open")(f.events.nonEmpty)
    assert(!f.ended)
    eventually("the stream ends with its token", 5.seconds)(Option.when(f.ended)(()))
    assertEquals(f.outcome, None)
  }

  test("a token that has just expired opens no stream") {
    val c = Recorded()
    carol: Unit
    val r = actorFor("carol", expiresIn = -5).get(s"/api/changes/${c.id}/steps")
    assertEquals(r.statusCode(), 401)
    assertEquals(json(r.body())("error").flatMap(_.asString), Some("the token has expired"))
  }

  test("a change confirmed whose record has not begun is waited for") {
    val begun  = Wiring.Follow(tick = 20.millis, quiet = 60.millis)
    val record = java.util.concurrent.atomic.AtomicReference(ChangeRecord())
    val events = java.util.concurrent.ConcurrentLinkedQueue[ankka.http.SseEvent]()
    given org.apache.pekko.actor.ActorSystem = org.apache.pekko.actor.ActorSystem("follow")
    val done = ChangeStream.of(_ => scala.concurrent.Future.successful(record.get), 0, None, java.time.Clock.systemUTC(), begun)
      .runForeach(e => events.add(e): Unit)
    until("a sign that it is open")(events.size > 0)
    record.set(ChangeRecord("c-1", stage = "done", stages = Vector(StageReached("preparing", Instant.now(), 0)),
      outcome = Some(Outcome("done", "because", "finishing"))))
    scala.concurrent.Await.ready(done, 5.seconds): Unit
    assertEquals(events.toArray(Array.empty[ankka.http.SseEvent]).toVector.flatMap(_.name).dropWhile(_ == "heartbeat"), Vector("stage", "outcome"))
    summon[org.apache.pekko.actor.ActorSystem].terminate(): Unit
  }

  test("a stream opened with a session ends after its longest life") {
    val c = Recorded()
    val f = bySession(carol, c.id)
    until("the stream is open")(f.events.nonEmpty)
    until("it ends")(f.ended)
    assertEquals(f.outcome, None)
  }

  test("a quiet stream shows it is still open") {
    val c = Recorded()
    val f = byToken(c.id)
    until("two signs")(f.named("heartbeat").size >= 2)
    f.close()
    assertEquals(Wiring.Follow(), Wiring.Follow(500.millis, 15.seconds, 60.minutes))
  }

  test("a change can still be read by asking again") {
    val c = Recorded()
    c.steps(5)
    val read = json(carol.get(s"/api/changes/${c.id}?after=3").body())
    assertEquals(read("steps").flatMap(_.asArray).get.flatMap(_("n")).flatMap(_.asDouble).map(_.toInt), Vector(4, 5))
  }

  test("a follower that follows again misses and repeats no step") {
    val p = propose(carol, Samples.stock, "Run the stock room.")
    scriptBuilder(Map("src/lib.rs" -> "// one\n"))
    val id    = confirm(carol, p)
    // At once: the record is begun by the change's first step, and the stream waits for it.
    val first = byToken(id)
    assertEquals(first.status, 200)
    until("some steps")(first.steps.size >= 2)
    first.close()
    val had    = first.steps
    val second = byToken(id, after = Some(had.last))
    eventually("the change's end", 60.seconds)(Option.when(second.ended)(()))
    val c = ended(id)
    assertEquals(had ++ second.steps, c.steps.map(_.n), explain(c))
    assertEquals(second.outcome, Some("done"))
    assertEquals((first.stages ++ second.stages).distinct, c.stages.map(_.stage).distinct)
  }

  // ── under a leave (spec 004, User Story 3) ────────────────────────────────

  private def byLeave(id: String, after: Option[Int] = None, expiresIn: Long = 300): Follower =
    carol: Unit
    follow(id, after)(underLeave("carol", expiresIn = expiresIn).credentials)

  test("an acting service follows a change under a leave") {
    val c = Recorded()
    val f = byLeave(c.id)
    assertEquals(f.status, 200)
    c.step(): Unit
    until("the step")(f.steps == Vector(1))
    f.close()
  }

  test("a stream opened under a leave ends when its leave token expires") {
    val c = Recorded()
    val f = byLeave(c.id, expiresIn = 3)
    until("the stream is open")(f.events.nonEmpty)
    assert(!f.ended)
    eventually("the stream ends with its leave token", 5.seconds)(Option.when(f.ended)(()))
    assertEquals(f.outcome, None)
  }

  test("an acting service follows a change to its outcome over several leave tokens") {
    val c    = Recorded()
    var had  = Vector.empty[Int]
    // Three tokens run out while the change goes on; steps are recorded while followed and between.
    for _ <- 1 to 3 do
      val f = byLeave(c.id, after = had.lastOption, expiresIn = 2)
      assertEquals(f.status, 200)
      c.step(): Unit
      until("the leave token's end")(f.ended)
      assertEquals(f.outcome, None)
      had = had ++ f.steps
      c.step(): Unit
    val last = byLeave(c.id, after = had.lastOption)
    c.step(): Unit
    c.end(Stage.Done)
    until("the outcome")(last.ended)
    assertEquals(had ++ last.steps, (1 to 7).toVector)
    assertEquals(last.outcome, Some("done"))
  }

  test("an acting service that is not listed does not follow a change") {
    val c = Recorded()
    carol: Unit
    val r = underLeave("carol", TheScribe).get(s"/api/changes/${c.id}/steps")
    assertEquals(r.statusCode(), 403)
    assertEquals(json(r.body())("error").flatMap(_.asString), Some("this instance does not admit the acting service meetings/scribe"))
  }

  test("following again after the builder role is withdrawn is refused") {
    val c = Recorded()
    identity.roles("ivy") = Set("forge-builder")
    val f = follow(c.id)(underLeave("ivy", expiresIn = 2).credentials)
    assertEquals(f.status, 200)
    identity.roles("ivy") = Set.empty
    until("the leave token's end")(f.ended)
    answersClock.pass(60)
    assertEquals(underLeave("ivy").get(s"/api/changes/${c.id}/steps").statusCode(), 403)
  }
