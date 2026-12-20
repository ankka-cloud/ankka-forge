package forge.application

import ankka.core.*
import ankka.core.Serializers.given
import ankka.sdk.*
import forge.Wiring

import scala.concurrent.duration.{DurationInt, FiniteDuration}

/** Which workflow a heartbeat keeps awake. */
final case class Beat(kind: String, id: String, n: Int)

/**
 * Keeps a workflow awake (research.md R5, settled by T007): a workflow is not woken after a restart
 * and its pause timers are in memory, while a timer is a row in Postgres that fires with nobody
 * asking. Each beat asks the workflow whether it has ended, which is enough to start it and resume
 * its pause, and re-arms under a new name: a timer is deleted by name once its handler succeeds, so
 * re-arming under the same name would be undone.
 */
final class Heartbeat(context: TimedActionContext) extends TimedAction:
  def beat(b: Beat): Effect =
    val client = context.componentClient
    val ended =
      b.kind match
        case Heartbeat.Change => client.forWorkflow(EntityId(b.id)).call(ChangeWorkflow.ended).invoke()
        case Heartbeat.Turn   => client.forWorkflow(EntityId(b.id)).call(TurnWorkflow.ended).invoke()
        case _                => true
    if !ended then Heartbeat.arm(b.kind, b.id, b.n + 1)
    effects.done()

object Heartbeat extends TimedAction.Companion[Heartbeat](ComponentId("heartbeat")):
  val Change = "change"
  val Turn   = "turn"

  given Serializer[Beat] = Codecs.serializer[Beat]("beat")

  def arm(kind: String, id: String, n: Int = 0): Unit =
    Wiring.current.timers().createSingleTimer(s"hb-$kind-$id-$n", Wiring.current.pace.heartbeat, beat.deferred(Beat(kind, id, n)))

  def create(context: TimedActionContext) = new Heartbeat(context)
  val beat = handler("beat")(_.beat)

/** What a deadline ends. */
final case class DeadlineFor(kind: String, id: String)

/** Fires once: a turn still pending at its deadline ends as not answered (FR-042, FR-057). */
final class Deadline(context: TimedActionContext) extends TimedAction:
  def fire(d: DeadlineFor): Effect =
    d.kind match
      case Deadline.Turn =>
        context.componentClient
          .forEventSourcedEntity(EntityId(d.id))
          .call(TurnEntity.giveUp)
          .invoke(NotAnswered("the turn reached its time limit, or was interrupted", forge.domain.Usage(), Wiring.current.clock.instant())): Unit
      case _ => ()
    effects.done()

object Deadline extends TimedAction.Companion[Deadline](ComponentId("deadline")):
  val Turn = "turn"
  given Serializer[DeadlineFor] = Codecs.serializer[DeadlineFor]("deadline-for")

  def arm(kind: String, id: String, after: FiniteDuration): Unit =
    Wiring.current.timers().createSingleTimer(s"deadline-$kind-$id", after, fire.deferred(DeadlineFor(kind, id)))

  def create(context: TimedActionContext) = new Deadline(context)
  val fire = handler("fire")(_.fire)
