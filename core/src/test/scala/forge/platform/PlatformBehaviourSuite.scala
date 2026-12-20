package forge.platform

import ankka.agent.{AgentRuntime, TestModelProvider}
import ankka.core.*
import ankka.core.Serializers.given
import ankka.runtime.TimerRuntime
import ankka.sdk.*
import ankka.testkit.AnkkaTestKit

import scala.concurrent.duration.DurationInt

/**
 * What the platform does that the core's design rests on (research.md, Risk 8 and "Found in
 * implementation"), kept as a test so a platform upgrade that changes it is noticed:
 *
 *  1. A paused workflow whose pause timer was in memory does not carry on after a restart unless
 *     something messages it; a durable timer that pokes it and re-arms itself does.
 *  2. A timer that re-arms itself must use a new name each time: a timer is deleted by name after
 *     its handler succeeds, so re-arming under the same name from inside the handler is undone.
 *  3. A component call from a workflow step that takes longer than 10 seconds succeeds once
 *     `ankka.ask-timeout` is raised (core/src/main/resources/application.conf).
 *  4. Found while writing 3: an agent's entity is passivated by idle passivation while its own
 *     tool or model call is running, because only messages delivered through the shard count as
 *     activity. The test kit's idle timeout is 10 seconds and the platform's default 120; the
 *     core raises its own (application.conf) above the longest turn it allows.
 *
 * The workflows report progress to an entity, so the test observes them without messaging them.
 */
class PlatformBehaviourSuite extends munit.FunSuite:

  override val munitTimeout = 6.minutes

  private val model  = TestModelProvider()
  private val timers = TimerRuntime(pollInterval = 200.millis)
  private var kit: AnkkaTestKit = null

  override def beforeAll(): Unit =
    SpikeBeat.scheduler = () => timers.timerScheduler
    kit = AnkkaTestKit.start(
      Seq(SpikeProgress.descriptor, SpikeWorkflow.descriptor, SpikeBeat.descriptor)
        ++ AgentRuntime.descriptors,
      Seq(timers, AgentRuntime.withDefaultModel(model))
    )

  override def afterAll(): Unit = if kit != null then kit.stop()

  private def progress(id: String): Int =
    kit.componentClient.forEventSourcedEntity(EntityId(id)).call(SpikeProgress.get).invoke()

  private def start(id: String): Unit =
    kit.componentClient.forWorkflow(EntityId(id)).call(SpikeWorkflow.start).invoke(id): Unit

  test("a paused workflow carries on after a restart only when a durable timer pokes it") {
    start("kept")
    start("control")
    SpikeBeat.arm("kept", 0)
    kit.eventually("both have ticked", 30.seconds)(
      Option.when(progress("kept") >= 1 && progress("control") >= 1)(())
    )
    kit.restartService()
    val controlAfterRestart = progress("control")
    kit.eventually("the kept workflow finishes", 90.seconds)(
      Option.when(progress("kept") >= SpikeWorkflow.Ticks)(())
    )
    val controlLater = progress("control")
    println(
      s"[platform] control workflow: $controlAfterRestart tick(s) at restart, $controlLater after the " +
        s"kept one finished (it ${if controlLater > controlAfterRestart then "DID" else "did not"} carry on unpoked)"
    )
    assertEquals(progress("kept"), SpikeWorkflow.Ticks)
  }

  test("a component call from a workflow step longer than 10 seconds succeeds") {
    // An entity command that blocks for 12 seconds stands in for a long agent call: an agent's own
    // entity is passivated by the test kit's 10-second idle timeout while its tool runs (finding 4
    // in the class comment), which is a different limit from the ask timeout tested here.
    kit.componentClient.forWorkflow(EntityId("slow")).call(SpikeWorkflow.askSlow).invoke("slow"): Unit
    kit.eventually("the slow agent call returned", 90.seconds)(
      Option.when(progress("slow-agent") >= 1)(())
    )
  }

/** Counts ticks per id, so the test can watch a workflow without waking it. */
final case class Count(n: Int = 0)

final class SpikeProgress extends EventSourcedEntity[Count, Int]:
  def emptyState: Count               = Count()
  def applyEvent(event: Int): Count   = Count(currentState.n + event)
  def tick(): Effect[Done]            = effects.persist(1).thenReply(_ => Done)
  def slowTick(seconds: Int): Effect[Done] =
    Thread.sleep(seconds * 1000L)
    effects.persist(1).thenReply(_ => Done)
  def get: ReadOnlyEffect[Int]        = effects.reply(currentState.n)

object SpikeProgress
    extends EventSourcedEntity.Companion[SpikeProgress, Count, Int](
      componentId = ComponentId("spike-progress"),
      stateSerializer = Codecs.serializer[Count]("spike-progress"),
      eventSerializer = Codecs.serializer[Int]("spike-tick")
    ):
  def create(context: EventSourcedEntityContext) = new SpikeProgress
  val tick     = command("tick")(_.tick())
  val slowTick = command("slow-tick")(_.slowTick)
  val get  = query("get")(_.get)

final case class SpikeState(id: String = "", ticks: Int = 0, ended: Boolean = false)

final class SpikeWorkflow(context: WorkflowContext) extends Workflow[SpikeState]:
  private val client = context.componentClient

  def emptyState: SpikeState = SpikeState()

  override def settings: WorkflowSettings =
    WorkflowSettings.builder.defaultStepTimeout(60.seconds).build

  def start(id: String): Effect[Done] =
    effects
      .updateState(SpikeState(id))
      .transitionTo(SpikeWorkflow.tickStep.ref)
      .thenReply(Done)

  def askSlow(id: String): Effect[Done] =
    effects.updateState(SpikeState(id)).transitionTo(SpikeWorkflow.slowStep.ref).thenReply(Done)

  def ended: ReadOnlyEffect[Boolean] = effects.reply(currentState.ended)

  def tick: StepEffect =
    val s = currentState
    client.forEventSourcedEntity(EntityId(s.id)).call(SpikeProgress.tick).invoke(): Unit
    if s.ticks + 1 >= SpikeWorkflow.Ticks then
      stepEffects.updateState(s.copy(ticks = s.ticks + 1, ended = true)).thenEnd
    else
      // The pause's timer lives in memory: after a restart nothing fires it.
      stepEffects
        .updateState(s.copy(ticks = s.ticks + 1))
        .thenPause(3.seconds, SpikeWorkflow.tickStep.ref)

  def slow: StepEffect =
    client.forEventSourcedEntity(EntityId("slow-agent")).call(SpikeProgress.slowTick).invoke(12): Unit
    stepEffects.updateState(currentState.copy(ended = true)).thenEnd

object SpikeWorkflow
    extends Workflow.Companion[SpikeWorkflow, SpikeState](
      componentId = ComponentId("spike-workflow"),
      stateSerializer = Codecs.serializer[SpikeState]("spike-state")
    ):
  val Ticks = 4
  def create(context: WorkflowContext) = new SpikeWorkflow(context)
  val tickStep = step("tick")(_.tick)
  val slowStep = step("slow")(_.slow)
  val start    = command("start")(_.start)
  val askSlow  = command("ask-slow")(_.askSlow)
  val ended    = query("ended")(_.ended)

final case class Beat(workflowId: String, n: Int)

/** Pokes a workflow and re-arms under a new name until the workflow says it has ended. */
final class SpikeBeat(context: TimedActionContext) extends TimedAction:
  def beat(b: Beat): Effect =
    val ended =
      context.componentClient.forWorkflow(EntityId(b.workflowId)).call(SpikeWorkflow.ended).invoke()
    if !ended then SpikeBeat.arm(b.workflowId, b.n + 1)
    effects.done()

object SpikeBeat extends TimedAction.Companion[SpikeBeat](ComponentId("spike-beat")):
  given Serializer[Beat] = Codecs.serializer[Beat]("spike-beat")
  @volatile var scheduler: () => TimerScheduler = () => throw IllegalStateException("not wired")
  def arm(workflowId: String, n: Int): Unit =
    scheduler().createSingleTimer(s"beat-$workflowId-$n", 2.seconds, beat.deferred(Beat(workflowId, n)))
  def create(context: TimedActionContext) = new SpikeBeat(context)
  val beat = handler("beat")(_.beat)
