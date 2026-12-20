package forge.proving

import ankka.agent.Json
import forge.domain.*

import scala.collection.mutable

/** What an acceptance check expects, exactly (contracts/purpose-and-checks.md). */
class CheckRunnerSuite extends munit.FunSuite:

  /** Answers scripted per path, recording every call. */
  private final class Scripted(answers: (String, String) => AppResponse) extends ApplicationCalls:
    val calls = mutable.ArrayBuffer.empty[(CallAs, String, String)]
    def call(to: Deployment, as: CallAs, method: String, path: String, query: Map[String, String], body: Option[Json]): AppResponse =
      calls += ((as, method, path))
      answers(method, path)

  private object Yes extends Judge:
    var asked = Vector.empty[String]
    def conveys(request: String, answer: String, statement: String): Judgement =
      asked :+= statement
      Judgement(answer.contains("in stock"), "it says so")

  private def json(status: Int, j: Json) = AppResponse(status, "application/json", j.render)

  test("ids get the run's token, and stand-in users make the calls") {
    val app = Scripted((_, _) => json(200, Json.obj("id" -> Json.str("r1-widget"), "stock" -> Json.num(5))))
    val runs = CheckRunner(app, Yes, _ => ()).run(Samples.stock, Vector(Samples.receiveThenRead), "r1")
    // The first step expects 204 and got 200: the check fails there, goes no further, and says what was expected.
    assertEquals(app.calls.map(_._3).toVector, Vector("/items/r1-widget/stock"))
    assertEquals(app.calls.map(_._1).toSet, Set[CallAs](CallAs.StandIn("alice")))
    assert(!runs.head.passed)
    assert(runs.head.describeFailure.contains("expected: answers 204"), runs.head.describeFailure)
  }

  test("a check that passes calls each step in order") {
    val app = Scripted((m, _) => if m == "POST" then AppResponse(204, "", "") else json(200, Json.obj("id" -> Json.str("r1-widget"), "stock" -> Json.num(5))))
    val runs = CheckRunner(app, Yes, _ => ()).run(Samples.stock, Vector(Samples.receiveThenRead), "r1")
    assert(runs.head.passed, runs.head.describeFailure)
    assertEquals(app.calls.map(_._3).toVector, Vector("/items/r1-widget/stock", "/items/r1-widget"))
  }

  test("equals compares whole JSON, with numbers by value") {
    val e = Expect(200, Some(ExpectBody(equals = Some(Json.obj("a" -> Json.num(3), "b" -> Json.arr(Json.str("x")))))))
    assert(Expectations.meets(e, AppResponse(200, "", """{"b":["x"],"a":3.0}"""), "r", Yes, "")._1)
    assert(!Expectations.meets(e, AppResponse(200, "", """{"a":3,"b":["x"],"c":1}"""), "r", Yes, "")._1)
    assert(!Expectations.meets(e, AppResponse(201, "", """{"a":3,"b":["x"]}"""), "r", Yes, "")._1)
  }

  test("includes finds fields in an object, and an element in a list") {
    val e = Expect(200, Some(ExpectBody(includes = Some(Json.obj("id" -> Json.str("${run}-bolt"))))))
    assert(Expectations.meets(e, AppResponse(200, "", """[{"id":"x"},{"id":"r9-bolt","stock":1}]"""), "r9", Yes, "")._1)
    assert(!Expectations.meets(e, AppResponse(200, "", """[{"id":"r8-bolt"}]"""), "r9", Yes, "")._1, "an earlier run's record never passes")
  }

  test("text is the body exactly") {
    val e = Expect(200, Some(ExpectBody(text = Some("hello"))))
    assert(Expectations.meets(e, AppResponse(200, "text/plain", "hello"), "r", Yes, "")._1)
    assert(!Expectations.meets(e, AppResponse(200, "text/plain", "\"hello\""), "r", Yes, "")._1)
  }

  test("conveys is decided by the judge, and its reason is kept") {
    val e = Expect(200, Some(ExpectBody(conveys = Some("the item is in stock"))))
    val (passed, reason) = Expectations.meets(e, AppResponse(200, "text/plain", "Yes, widgets are in stock."), "r", Yes, "ask")
    assert(passed)
    assertEquals(reason, Some("judged: it says so"))
    assert(Yes.asked.contains("the item is in stock"))
  }

  test("eventually retries a reading step until it passes, within its bound") {
    var reads = 0
    val app = Scripted { (m, _) =>
      if m == "GET" then
        reads += 1
        json(200, if reads < 3 then Json.arr() else Json.arr(Json.obj("id" -> Json.str("r2-bolt"))))
      else AppResponse(204, "", "")
    }
    val runs = CheckRunner(app, Yes, _ => ()).run(Samples.stock, Vector(Samples.lowListing), "r2")
    assert(runs.head.passed, runs.head.describeFailure)
    assertEquals(runs.head.steps.last.tries, 3)
  }

  test("reading back repeats only a check's trailing reads") {
    assertEquals(ReadBack.trailingReads(Samples.stock, Samples.receiveThenRead), Vector(1))
    assertEquals(ReadBack.trailingReads(Samples.stock, Samples.lowListing), Vector(1))
  }
