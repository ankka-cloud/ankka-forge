package forge.application

import ankka.agent.Json
import forge.domain.{Check, CheckStep, Expect, ExpectBody, Purpose, Samples, Stage}
import forge.fakes.ChangeScripts
import forge.proving.Deployment

/**
 * User Story 2 against the fakes: the application grows, every version is proven on data earlier
 * versions wrote before it replaces the running one, and the running one is put back when the new
 * one cannot read what people stored. The tests run in order on one instance.
 */
class ReplacementSuite extends ChangeScripts:

  private lazy val carol = builder()

  /** The purpose with one more check: a change that leaves every operation as it is. */
  private def grown(n: Int): Purpose =
    Samples.stock.copy(
      summary = s"Runs the stock room, revision $n.",
      checks = Samples.stock.checks :+ Check(
        s"listing-$n",
        s"Received stock is listed ($n)",
        Vector(
          Samples.call("erin", "receive-stock", Map("itemId" -> "${run}-nut"), Some(Json.obj("quantity" -> Json.num(4))))(Expect(204)),
          Samples.call("erin", "list-items")(Expect(200, Some(ExpectBody(includes = Some(Json.obj("id" -> Json.str("${run}-nut"))))), eventually = Some(5)))
        )
      )
    )

  private def runningImage: String = instance.running.map(_.image).getOrElse(fail("nothing is running"))

  override def beforeEach(context: BeforeEach): Unit =
    super.beforeEach(context)
    application.reset()

  test("the first change is done, and a person stores records through it") {
    val p = propose(carol, Samples.stock, "Run the stock room.")
    scriptBuilder(Map("src/components.ts" -> "// one\n"))
    val c = ended(confirm(carol, p))
    assertEquals(c.outcome.map(_.result), Some(Stage.Done), explain(c))
    application.store(Deployment.Running, "widget", 5)
    application.store(Deployment.Running, "bolt", 2)
  }

  test("a change is proven on what earlier versions stored, then replaces the running one, and the records still read") {
    val before = runningImage
    val p = propose(carol, grown(2), "List what was received.")
    scriptBuilder(Map("src/components.ts" -> "// two\n"))
    val c = ended(confirm(carol, p))
    assertEquals(c.outcome.map(_.result), Some(Stage.Done), explain(c))
    assert(c.steps.exists(s => s.kind == "read-back" && s.summary.startsWith("Read back 'receive-then-read'")), explain(c))
    assert(c.steps.exists(s => s.kind == "sweep" && s.summary.contains("read 2 stored record")), explain(c))
    assertNotEquals(runningImage, before)
    assertEquals(application.stored(Deployment.Running), Map("widget" -> 5, "bolt" -> 2), "the core wrote nothing to people's records")
    assertEquals(instance.purpose.map(_.revision), Some(2))
  }

  test("a new version that cannot read what people stored is put back, and the change fails naming it") {
    val before = runningImage
    application.unreadable = (to, img) => to == Deployment.Running && img != before
    val p = propose(carol, grown(3), "Another listing.")
    scriptBuilder(Map("src/components.ts" -> "// three\n"))
    val c = ended(confirm(carol, p))
    assertEquals(c.outcome.map(_.result), Some(Stage.Failed), explain(c))
    assert(c.outcome.exists(_.reason.contains("'item' record")), explain(c))
    assertEquals(c.outcome.map(_.stageReached), Some(Stage.Replacing))
    // Put back: the previous image applied again, and it is what runs.
    assertEquals(controlPlane.appliesTo("application").last.image, before)
    assertEquals(runningImage, before)
    assertEquals(instance.purpose.map(_.revision), Some(2), "the purpose is the one it had")
    assertEquals(application.stored(Deployment.Running), Map("widget" -> 5, "bolt" -> 2))
  }

  test("a version that fails a check on the proving copy never replaces the running one") {
    val before  = runningImage
    val applies = controlPlane.appliesTo("application").size
    application.forgetful = img => img != before
    val p = propose(carol, grown(4), "Yet another listing.")
    Map("src/components.ts" -> "// four\n").foreach((path, content) =>
      model.expectToolCall("write_file", Json.obj("path" -> Json.str(path), "content" -> Json.str(content)))
    )
    model
      .expectToolCall("check", Json.obj("message" -> Json.str("Forgetful")))
      .expectToolCall("prove", Json.obj())
      .expectFailTask("I could not make the checks pass.")
    val c = ended(confirm(carol, p))
    assertEquals(c.outcome.map(_.result), Some(Stage.Failed), explain(c))
    assert(c.outcome.exists(_.reason.contains("gave up")), explain(c))
    assert(c.steps.exists(s => s.kind == "acceptance-check" && s.summary.startsWith("Failed")), explain(c))
    assertEquals(controlPlane.appliesTo("application").size, applies, "nothing was applied to the running application")
    assertEquals(runningImage, before)
  }

  test("a version that cannot read back what an earlier one stored in the proving copy never replaces the running one") {
    val before  = runningImage
    val applies = controlPlane.appliesTo("application").size
    application.unreadable = (to, img) => to == Deployment.Proving && img != before
    val p = propose(carol, grown(5), "And another.")
    model
      .expectToolCall("write_file", Json.obj("path" -> Json.str("src/components.ts"), "content" -> Json.str("// five\n")))
      .expectToolCall("check", Json.obj("message" -> Json.str("Unreadable")))
      .expectToolCall("prove", Json.obj())
      .expectFailTask("Reading back fails.")
    val c = ended(confirm(carol, p))
    assertEquals(c.outcome.map(_.result), Some(Stage.Failed), explain(c))
    assert(c.steps.exists(s => s.kind == "read-back" && s.summary.startsWith("Could not read back")), explain(c))
    assertEquals(controlPlane.appliesTo("application").size, applies)
  }

  test("a proposal made from an older purpose cannot be confirmed, and neither can one while a change runs") {
    val first  = propose(carol, grown(6), "Six.")
    val second = propose(carol, grown(7), "Seven.")
    scriptBuilder(Map("src/components.ts" -> "// six\n"))
    val changeId = confirm(carol, first)
    // While the first runs, the second waits.
    val during = carol.post(s"/api/proposals/$second/confirm")
    assertEquals(during.statusCode(), 409, during.body())
    assertEquals(ended(changeId).outcome.map(_.result), Some(Stage.Done))
    // Afterwards the purpose has moved on, and the second was made from the one before.
    val view = json(carol.get(s"/api/proposals/$second").body())
    assertEquals(view("cannotConfirm").flatMap(_.asString), Some("stale"))
    assertEquals(carol.post(s"/api/proposals/$second/confirm").statusCode(), 409)
  }
