package forge.application

import ankka.agent.Json
import ankka.core.EntityId
import forge.Wiring
import forge.domain.{Check, Expect, ExpectBody, Purpose, Samples, Stage}
import forge.fakes.ChangeScripts
import forge.proving.Deployment

import scala.concurrent.duration.DurationInt

/**
 * User Story 5 (SC-008): the core restarted in each stage of a change. Every change finishes as an
 * uninterrupted one would, with one repository, each edit once in the branch's history, and each
 * deployment once. A test holds the change in a stage with the fakes, restarts, then lets it go.
 */
class RestartSuite extends ChangeScripts:

  // Long enough that a dependency held for a restart is waited for, not given up on.
  override protected def pace: Wiring.Pace = super.pace.copy(giveUpAfter = 2.minutes)

  private lazy val carol = builder()

  override def beforeEach(context: BeforeEach): Unit =
    super.beforeEach(context)
    github.unavailable = false
    github.refsHeld = Set.empty
    github.ciOutcome = _ => Some("success" -> "")
    controlPlane.held = Set.empty
    controlPlane.heldImages = Set.empty

  private def grown(n: Int): Purpose =
    Samples.stock.copy(
      summary = s"Revision $n.",
      checks = Samples.stock.checks :+ Check(s"listed-$n", s"Listed ($n)", Vector(
        Samples.call("erin", "receive-stock", Map("itemId" -> "${run}-nut"), Some(Json.obj("quantity" -> Json.num(4))))(Expect(204)),
        Samples.call("erin", "list-items")(Expect(200, Some(ExpectBody(includes = Some(Json.obj("id" -> Json.str("${run}-nut"))))), eventually = Some(5)))
      ))
    )

  private def flow(changeId: String): ChangeFlow =
    kit.componentClient.forWorkflow(EntityId(changeId)).call(ChangeWorkflow.flow).invoke()

  /** The stage is the change's as a builder sees it; the workflow's own state is the rest. */
  private def until(changeId: String, what: String)(reached: ChangeFlow => Boolean): Unit =
    eventually(s"the change reaches $what", 60.seconds)(
      Option.when(reached(flow(changeId).copy(stage = change(changeId).stage)))(())
    )

  /** Runs one change, restarting the core once it is held where `hold` puts it. */
  private def restartDuring(n: Int, stage: String)(hold: () => Unit, reached: ChangeFlow => Boolean, release: () => Unit): ChangeRecord =
    val p = propose(carol, grown(n), s"Change $n.")
    scriptBuilder(Map("src/components.ts" -> s"// $n\n"), s"Edit $n")
    hold()
    val changeId = confirm(carol, p)
    until(changeId, stage)(reached)
    kit.restartService()
    release()
    val c =
      try ended(changeId)
      catch
        case e: AssertionError =>
          val f = flow(changeId)
          val task = kit.componentClient.forEventSourcedEntity(EntityId(changeId)).call(ankka.agent.autonomous.TaskEntity.get).invoke()
          fail(s"${e.getMessage}\nflow: stage=${f.stage} status=${f.status} requests=${f.requests} checked=${f.checked} proven=${f.proven} retrying=${f.retrying}\ntask: ${task.status} ${task.reason}\n${explain(change(changeId))}\nmodel calls: ${model.callCount}")

    assertEquals(c.outcome.map(_.result), Some(Stage.Done), explain(c))
    // Each edit once in the branch's history; each deployment once; the template and the repository once.
    assertEquals(github.history("main").count(_.contains(s"Forge-Edit: $changeId.1")), 1, github.history("main").mkString("\n---\n"))
    assertEquals(github.history("main").count(_.contains(s"Forge-Purpose: $changeId")), 1)
    val image = config.github.image(c.commits.last)
    assertEquals(controlPlane.appliesTo("application-proving-1").count(_.image == image), 1, controlPlane.applies.mkString("\n"))
    assertEquals(controlPlane.appliesTo("application").count(_.image == image), 1, controlPlane.applies.mkString("\n"))
    assertEquals(github.count("create-repository"), 1)
    assertEquals(github.history("main").count(_.contains("Forge-Template")), 1)
    assertEquals(controlPlane.calls.count(_ == "expose application"), 1)
    c

  test("restarted while preparing") {
    restartDuring(1, "preparing")(
      hold = () => github.unavailable = true,
      reached = f => f.stage == Stage.Preparing && f.retrying.isDefined,
      release = () => github.unavailable = false
    )
  }

  test("restarted while a check run is awaited") {
    restartDuring(2, "checking")(
      hold = () => github.ciOutcome = _ => None,
      reached = f => f.stage == Stage.Checking && f.current.flatMap(_.commit).isDefined,
      release = () => github.ciOutcome = _ => Some("success" -> "")
    )
  }

  test("restarted while the proving copy rolls out") {
    restartDuring(3, "proving")(
      hold = () => controlPlane.held = Set("application-proving-1"),
      reached = f => f.stage == Stage.Proving && f.generation.isDefined,
      release = () => controlPlane.held = Set.empty
    )
  }

  test("restarted while the running application is replaced") {
    restartDuring(4, "replacing")(
      hold = () => controlPlane.held = Set("application"),
      reached = f => f.stage == Stage.Replacing && f.replaced,
      release = () => controlPlane.held = Set.empty
    )
  }

  test("restarted while finishing") {
    // The first change exposed the application already, so finishing is held on GitHub instead.
    restartDuring(5, "finishing")(
      hold = () => github.refsHeld = Set("main"),
      reached = f => f.stage == Stage.Finishing && f.retrying.isDefined,
      release = () => github.refsHeld = Set.empty
    )
  }

  test("restarted while putting back") {
    val before = instance.running.get.image
    application.store(Deployment.Running, "widget", 5) // a person's record, which the new version cannot read
    application.unreadable = (to, img) => to == Deployment.Running && img != before
    val p = propose(carol, grown(6), "Change 6.")
    scriptBuilder(Map("src/components.ts" -> "// 6\n"), "Edit 6")
    controlPlane.heldImages = Set(before) // putting the previous version back waits until released
    val changeId = confirm(carol, p)
    until(changeId, "putting back")(f => f.stage == Stage.PuttingBack && f.generation.isDefined)
    kit.restartService()
    controlPlane.heldImages = Set.empty
    val c = ended(changeId)
    assertEquals(c.outcome.map(_.result), Some(Stage.Failed), explain(c))
    assertEquals(controlPlane.appliesTo("application").count(_.image == before), 2, "the previous version, applied once when it ran and once when it was put back")
    assertEquals(instance.running.map(_.image), Some(before))
    application.reset()
  }
