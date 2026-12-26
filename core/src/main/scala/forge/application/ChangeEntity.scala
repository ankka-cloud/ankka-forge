package forge.application

import ankka.agent.Json
import ankka.core.*
import ankka.core.Serializers.given
import ankka.sdk.*
import forge.domain.{Limits, Outcome, Stage, Step, Usage}

import java.time.Instant

/** One change, as a builder sees it (data-model.md, ChangeEntity; FR-043 to FR-049). */
final case class ChangeRecord(
    id: String = "",
    proposalId: String = "",
    request: String = "",
    confirmedBy: String = "",
    confirmedAt: Option[Instant] = None,
    stage: String = Stage.Preparing,
    steps: Vector[Step] = Vector.empty,
    limits: Option[Limits] = None,
    attempts: Int = 0,
    usage: Usage = Usage(),
    startedAt: Option[Instant] = None,
    endedAt: Option[Instant] = None,
    cancel: Option[CancelRequest] = None,
    outcome: Option[Outcome] = None,
    branch: String = "",
    commits: Vector[String] = Vector.empty,
    stepKeys: Vector[String] = Vector.empty,
    acting: Option[Acting] = None,
    stages: Vector[StageReached] = Vector.empty
):
  def ended: Boolean = outcome.isDefined

/** A stage the change reached, and the last step recorded before it: where it falls among the steps. */
final case class StageReached(stage: String, at: Instant, afterStep: Int)

final case class CancelRequest(by: String, at: Instant, acting: Option[Acting] = None):
  /** Why the change ended, for its outcome. */
  def reason: String = s"cancelled by $by${acting.fold("")(_.words)}"

enum ChangeEvent:
  case Began(id: String, proposalId: String, request: String, confirmedBy: String, branch: String, limits: Limits, at: Instant, acting: Option[Acting] = None)
  case StageEntered(stage: String, at: Instant)
  case StepAdded(step: Step, key: Option[String])
  case AttemptCounted(attempts: Int)
  case UsageRecorded(usage: Usage)
  case CommitRecorded(sha: String)
  case CancelRequested(by: String, at: Instant, acting: Option[Acting] = None)
  case Ended(outcome: Outcome, at: Instant)

final case class BeginRecord(id: String, proposalId: String, request: String, confirmedBy: String, branch: String, limits: Limits, at: Instant, acting: Option[Acting] = None)

/** A step to add. `key` makes adding it idempotent: a workflow step that runs again adds it once. */
final case class AddStep(
    kind: String,
    summary: String,
    link: Option[String] = None,
    detail: Option[Json] = None,
    key: Option[String] = None,
    at: Instant
)
final case class EnterStage(stage: String, at: Instant)
final case class End(outcome: Outcome, at: Instant)
final case class StepsAfter(n: Int)

final class ChangeEntity extends EventSourcedEntity[ChangeRecord, ChangeEvent]:
  import ChangeEvent.*

  def emptyState: ChangeRecord = ChangeRecord()

  def applyEvent(event: ChangeEvent): ChangeRecord =
    val s = currentState
    event match
      case Began(id, proposalId, request, by, branch, limits, at, acting) =>
        s.copy(id = id, proposalId = proposalId, request = request, confirmedBy = by, confirmedAt = Some(at),
          startedAt = Some(at), branch = branch, limits = Some(limits), acting = acting,
          stages = Vector(StageReached(Stage.Preparing, at, 0)))
      case StageEntered(stage, at) =>
        s.copy(stage = stage, stages = s.stages :+ StageReached(stage, at, s.steps.lastOption.map(_.n).getOrElse(0)))
      case StepAdded(step, key)    => s.copy(steps = s.steps :+ step, stepKeys = s.stepKeys ++ key)
      case AttemptCounted(n)       => s.copy(attempts = n)
      case UsageRecorded(u)        => s.copy(usage = u)
      case CommitRecorded(sha)     => s.copy(commits = s.commits :+ sha)
      case CancelRequested(by, at, acting) => s.copy(cancel = Some(CancelRequest(by, at, acting)))
      case Ended(outcome, at)      => s.copy(stage = outcome.result, outcome = Some(outcome), endedAt = Some(at))

  def begin(b: BeginRecord): Effect[Done] =
    if currentState.id == b.id then effects.reply(Done)
    else if currentState.id.nonEmpty then effects.error("a different change has this id", ErrorCode.Conflict)
    else effects.persist(Began(b.id, b.proposalId, b.request, b.confirmedBy, b.branch, b.limits, b.at, b.acting)).thenReply(_ => Done)

  def enterStage(e: EnterStage): Effect[Done] =
    if currentState.ended || currentState.stage == e.stage then effects.reply(Done)
    else effects.persist(StageEntered(e.stage, e.at)).thenReply(_ => Done)

  def addStep(a: AddStep): Effect[Int] =
    val s = currentState
    a.key.flatMap(k => Option.when(s.stepKeys.contains(k))(k)) match
      case Some(_) => effects.reply(s.steps.lastOption.map(_.n).getOrElse(0))
      case None =>
        val n = s.steps.lastOption.map(_.n).getOrElse(0) + 1
        effects.persist(StepAdded(Step(n, a.at, a.kind, a.summary, a.link, a.detail), a.key)).thenReply(_ => n)

  def countAttempt(n: Int): Effect[Done] =
    if currentState.attempts >= n then effects.reply(Done)
    else effects.persist(AttemptCounted(n)).thenReply(_ => Done)

  def recordUsage(u: Usage): Effect[Done] =
    if currentState.usage == u then effects.reply(Done)
    else effects.persist(UsageRecorded(u)).thenReply(_ => Done)

  def recordCommit(sha: String): Effect[Done] =
    if currentState.commits.contains(sha) then effects.reply(Done)
    else effects.persist(CommitRecorded(sha)).thenReply(_ => Done)

  def requestCancel(c: CancelRequest): Effect[Done] =
    val s = currentState
    if s.id.isEmpty then effects.error("no such change", ErrorCode.NotFound)
    else if s.ended then effects.error("the change has ended", ErrorCode.Conflict)
    else if s.cancel.isDefined then effects.reply(Done)
    else effects.persist(CancelRequested(c.by, c.at, c.acting)).thenReply(_ => Done)

  /** One outcome only: a second end is ignored, whatever it says. */
  def end(e: End): Effect[Done] =
    if currentState.ended then effects.reply(Done)
    else effects.persist(Ended(e.outcome, e.at)).thenReply(_ => Done)

  def get: ReadOnlyEffect[ChangeRecord] = effects.reply(currentState)

  /** The change with only the steps numbered above `n`: what a page that has the rest asks for. */
  def since(after: StepsAfter): ReadOnlyEffect[ChangeRecord] =
    effects.reply(currentState.copy(steps = currentState.steps.filter(_.n > after.n), stepKeys = Vector.empty))

object ChangeEntity
    extends EventSourcedEntity.Companion[ChangeEntity, ChangeRecord, ChangeEvent](
      componentId = ComponentId("change"),
      stateSerializer = Codecs.serializer[ChangeRecord]("change-record"),
      eventSerializer = Codecs.serializer[ChangeEvent]("change-event")
    ):
  given Serializer[BeginRecord]   = Codecs.serializer[BeginRecord]("begin-change-record")
  given Serializer[AddStep]       = Codecs.serializer[AddStep]("add-step")
  given Serializer[EnterStage]    = Codecs.serializer[EnterStage]("enter-stage")
  given Serializer[End]           = Codecs.serializer[End]("end-change")
  given Serializer[Usage]         = Codecs.serializer[Usage]("usage")
  given Serializer[CancelRequest] = Codecs.serializer[CancelRequest]("cancel-change")
  given Serializer[StepsAfter]    = Codecs.serializer[StepsAfter]("steps-after")
  given Serializer[Int]           = Codecs.serializer[Int]("int")

  def create(context: EventSourcedEntityContext) = new ChangeEntity

  val begin         = command("begin")(_.begin)
  val enterStage    = command("enter-stage")(_.enterStage)
  val addStep       = command("add-step")(_.addStep)
  val countAttempt  = command("count-attempt")(_.countAttempt)
  val recordUsage   = command("record-usage")(_.recordUsage)
  val recordCommit  = command("record-commit")(_.recordCommit)
  val requestCancel = command("request-cancel")(_.requestCancel)
  val end           = command("end")(_.end)
  val get           = query("get")(_.get)
  val since         = query("since")(_.since)
