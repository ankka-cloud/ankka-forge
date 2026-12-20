package forge.domain

import ankka.agent.Json
import forge.domain.Samples.*

class ProposalRulesSuite extends munit.FunSuite:

  private def problems(p: Purpose, broker: Boolean = false) = ProposalRules.problems(p, broker)

  private def assertProblem(p: Purpose, fragment: String, broker: Boolean = false)(using munit.Location): Unit =
    val found = problems(p, broker)
    assert(found.exists(_.contains(fragment)), s"expected a problem containing '$fragment', got:\n${found.mkString("\n")}")

  private def withCheck(c: Check): Purpose = stock.copy(checks = Vector(c))

  test("the sample purpose meets every rule") {
    assertEquals(problems(stock), Vector.empty)
  }

  test("a purpose round-trips through its JSON, which is the contract's shape") {
    val json = Purpose.toJson(stock)
    assert(json.contains("\"call\":\"receive-stock\""), json)
    assert(!json.contains("\"type\""), json)
    assertEquals(Purpose.fromJson(json), Right(stock))
  }

  test("a purpose with no operations is declined") {
    assertProblem(stock.copy(operations = Vector.empty, records = Vector.empty, checks = Vector.empty), "offers no operations")
  }

  test("operation ids and routes are unique") {
    assertProblem(stock.copy(operations = stock.operations :+ getItem), "operation id 'get-item' is used twice")
    assertProblem(stock.copy(operations = stock.operations :+ getItem.copy(id = "other")), "share the route GET /items/{itemId}")
  }

  test("only a GET may read, and /_forge is reserved") {
    assertProblem(stock.copy(operations = Vector(receive.copy(effect = "reads"), getItem, list, low)), "only a GET may read")
    assertProblem(stock.copy(operations = stock.operations :+ Operation("x", "GET", "/_forge/x", "reads")), "reserved")
  }

  test("a record kind's read and find only read, and find takes no path parameter") {
    assertProblem(stock.copy(records = Vector(RecordKind("item", "receive-stock", "list-items", "itemId"))), "must only read")
    assertProblem(stock.copy(records = Vector(RecordKind("item", "get-item", "get-item", "itemId"))), "must take no path parameter")
    assertProblem(stock.copy(records = Vector(RecordKind("item", "list-items", "list-items", "itemId"))), "whose path has no {itemId}")
  }

  test("topics need a broker and a direction") {
    val withTopic = stock.copy(topics = Vector(Topic("shipments", "produces")))
    assertProblem(withTopic, "no broker is configured")
    assertEquals(problems(withTopic, broker = true), Vector.empty)
    assertProblem(stock.copy(topics = Vector(Topic("x", "sideways"))), "must be 'produces' or 'consumes'", broker = true)
  }

  test("rule 1: every call names an operation, with every path parameter") {
    assertProblem(withCheck(Check("c", "c", Vector(call("a", "nope")(Expect(404))))), "not an operation of the purpose")
    assertProblem(withCheck(Check("c", "c", Vector(call("a", "get-item")(Expect(404))))), "without its path parameter 'itemId'")
  }

  test("rule 2: a changing step uses the run token") {
    val noRun = call("a", "receive-stock", Map("itemId" -> "widget"), Some(Json.obj("quantity" -> Json.num(1))))(Expect(204))
    assertProblem(withCheck(Check("c", "c", Vector(noRun, receiveThenRead.steps(1)))), "without ${run}")
  }

  test("rule 3: conveys only on an agent's answer, followed by an exact read; eventually only on reads, at most 20") {
    val judged = call("a", "get-item", Map("itemId" -> "${run}-w"))(Expect(200, Some(ExpectBody(conveys = Some("it is in stock")))))
    assertProblem(withCheck(Check("c", "c", Vector(judged))), "answered by code")
    val agentOp = getItem.copy(answeredBy = "agent")
    val p = stock.copy(operations = Vector(receive, agentOp, list, low), checks = Vector(Check("c", "c", Vector(judged))))
    assertProblem(p, "follow it with a reading step")
    val waitOnChange = call("a", "receive-stock", Map("itemId" -> "${run}-w"))(Expect(204, eventually = Some(5)))
    assertProblem(withCheck(Check("c", "c", Vector(waitOnChange, receiveThenRead.steps(1)))), "only a reading step may wait")
    val tooLong = call("a", "low-stock")(Expect(200, Some(ExpectBody(includes = Some(Json.obj()))), eventually = Some(30)))
    assertProblem(withCheck(Check("c", "c", Vector(tooLong))), "must be 1 to 20")
    val twoWays = call("a", "low-stock")(Expect(200, Some(ExpectBody(text = Some("x"), includes = Some(Json.obj())))))
    assertProblem(withCheck(Check("c", "c", Vector(twoWays))), "exactly one way")
  }

  test("rule 4: a check checks an answer") {
    val onlyStatus = call("a", "low-stock")(Expect(200))
    assertProblem(withCheck(Check("c", "c", Vector(onlyStatus))), "never checks an answer")
    val refusal = call("a", "get-item", Map("itemId" -> "${run}-missing"))(Expect(404))
    assertEquals(problems(withCheck(Check("c", "c", Vector(refusal)))), Vector.empty)
  }

  test("rule 5: publish and expectMessage name topics in the right direction") {
    val p = stock.copy(
      topics = Vector(Topic("deliveries", "consumes"), Topic("shipments", "produces")),
      checks = Vector(
        Check("c", "c", Vector(
          CheckStep(publish = Some("shipments"), message = Some(Json.obj())),
          CheckStep(expectMessage = Some("deliveries"), within = Some(10), includes = Some(Json.obj()))
        ))
      )
    )
    assertProblem(p, "not a topic the application consumes", broker = true)
    assertProblem(p, "not a topic the application produces", broker = true)
  }

  test("a step sets exactly one kind") {
    assertProblem(withCheck(Check("c", "c", Vector(CheckStep(call = Some("low-stock"), publish = Some("x"))))), "exactly one of")
  }
