package forge.api

import com.github.plokhotnyuk.jsoniter_scala.core.JsonValueCodec
import ankka.http.SseEvent
import forge.Wiring
import forge.application.ChangeRecord
import forge.domain.{Outcome, Stage, Step}
import org.apache.pekko.NotUsed
import org.apache.pekko.stream.scaladsl.Source

import java.time.{Clock, Duration, Instant}
import scala.concurrent.{ExecutionContext, Future}
import scala.concurrent.duration.{DurationInt, FiniteDuration, MILLISECONDS}

/**
 * One change, followed (spec 003, research.md R6): the change is read at every tick, and each stage
 * and step not yet sent goes out in the order they happened, then the outcome, which ends the
 * stream. An entity answers no streaming call, so the reading is done here, once per follower.
 */
object ChangeStream:

  final case class StageEvent(stage: String)
  final case class OutcomeEvent(outcome: Outcome, endedAt: Option[Instant])

  private given JsonValueCodec[StageEvent]   = Wire.make
  private given JsonValueCodec[OutcomeEvent] = Wire.make
  private given JsonValueCodec[Step]         = Wire.make

  /**
   * `read(n)` answers the change with the steps above `n`. The stream ends no later than `endsAt`,
   * when the token that opened it expires, or `follow.longest` when there is none.
   */
  def of(
      read: Int => Future[ChangeRecord],
      after: Int,
      endsAt: Option[Instant],
      clock: Clock,
      follow: Wiring.Follow
  ): Source[SseEvent, NotUsed] =
    val held = endsAt.fold(follow.longest)(at => FiniteDuration(Duration.between(clock.instant(), at).toMillis.max(1), MILLISECONDS))
    val progress = Progress(after, follow.quiet)
    Source
      .tick(0.seconds, follow.tick, ())
      .mapAsync(1)(_ => read(progress.lastStep).map(progress.advance)(using ExecutionContext.parasitic))
      .takeWhile(!_.ended, inclusive = true)
      .mapConcat(_.events)
      .takeWithin(held)
      .mapMaterializedValue(_ => NotUsed)

  private final case class Batch(events: Vector[SseEvent], ended: Boolean)

  /** What one follower has been sent. `mapAsync(1)` reads one at a time, so nothing here is contended. */
  private final class Progress(after: Int, quiet: FiniteDuration):
    @volatile var lastStep: Int              = after
    @volatile private var stagesSent: Int    = -1
    @volatile private var lastSent: Long     = System.nanoTime()

    def advance(c: ChangeRecord): Batch =
      // The first read starts from the stages reached since the follower's last step, or the latest.
      if stagesSent < 0 && c.id.nonEmpty then
        stagesSent = c.stages.indexWhere(_.afterStep >= after) match
          case -1 => (c.stages.size - 1).max(0)
          case i  => i
      // A stage falls after the step it followed and before the next one.
      val stages = c.stages.drop(stagesSent.max(0)).filterNot(s => Stage.Ended(s.stage))
        .map(s => (s.afterStep, 1) -> SseEvent.json("stage", StageEvent(s.stage)))
      val steps    = c.steps.map(s => (s.n, 0) -> SseEvent.json("step", s))
      val happened = (stages ++ steps).sortBy(_._1).map(_._2) ++ c.outcome.map(o => SseEvent.json("outcome", OutcomeEvent(o, c.endedAt)))
      if c.id.nonEmpty then stagesSent = c.stages.size
      c.steps.lastOption.foreach(s => lastStep = s.n)
      val now    = System.nanoTime()
      val events = if happened.isEmpty && now - lastSent >= quiet.toNanos then Vector(SseEvent.heartbeat) else happened
      if events.nonEmpty then lastSent = now
      Batch(events, c.ended)
