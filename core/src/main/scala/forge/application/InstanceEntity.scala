package forge.application

import ankka.core.*
import ankka.core.Serializers.given
import ankka.sdk.*
import forge.domain.{Purpose, Version}

import java.time.Instant

/** What the instance has built and where it is (data-model.md, InstanceEntity). */
final case class RepositoryInfo(owner: String, name: String, url: String)

final case class InstanceState(
    purpose: Option[Purpose] = None,
    application: String = InstanceState.NoApplication,
    running: Option[Version] = None,
    previous: Option[Version] = None,
    changeInProgress: Option[String] = None,
    changeProposal: Option[String] = None,
    changeConfirmed: Option[Confirmation] = None,
    lastEnded: Option[String] = None,
    repository: Option[RepositoryInfo] = None,
    address: Option[String] = None,
    lastProvenRun: Option[String] = None,
    lastProvenEpoch: Option[Int] = None,
    changes: Vector[String] = Vector.empty
):
  def revision: Int = purpose.map(_.revision).getOrElse(0)

/** Who confirmed the change in progress, kept so a core stopped mid-confirmation can finish it. */
final case class Confirmation(by: String, at: Instant, acting: Option[Acting] = None)

object InstanceState:
  val NoApplication = "none"
  val Changing      = "changing"
  val Running       = "running"
  val Failed        = "failed"

enum InstanceEvent:
  case ChangeBegun(changeId: String, proposalId: String, by: String, at: Instant, acting: Option[Acting] = None)
  case RepositoryRecorded(repository: RepositoryInfo, at: Instant)
  case AddressRecorded(address: String, at: Instant)
  case ChangeCompleted(changeId: String, purpose: Purpose, version: Version, run: String, epoch: Int, at: Instant)
  case ChangeAbandoned(changeId: String, running: Option[Version], at: Instant)

import InstanceEvent.*

final case class BeginChange(changeId: String, proposalId: String, basedOnRevision: Int, by: String, at: Instant, acting: Option[Acting] = None)
final case class CompleteChange(changeId: String, purpose: Purpose, version: Version, run: String, epoch: Int, at: Instant)
final case class AbandonChange(changeId: String, running: Option[Version], at: Instant)
final case class RecordRepository(repository: RepositoryInfo, at: Instant)
final case class RecordAddress(address: String, at: Instant)

/**
 * The one instance. It is where "one change at a time" and "a stale proposal cannot be confirmed"
 * are made true: one entity handles one command at a time, and a change begins only here.
 */
final class InstanceEntity extends EventSourcedEntity[InstanceState, InstanceEvent]:

  def emptyState: InstanceState = InstanceState()

  def applyEvent(event: InstanceEvent): InstanceState =
    val s = currentState
    event match
      case ChangeBegun(changeId, proposalId, by, at, acting) =>
        s.copy(
          changeInProgress = Some(changeId),
          changeProposal = Some(proposalId),
          changeConfirmed = Some(Confirmation(by, at, acting)),
          application = if s.running.isDefined then s.application else InstanceState.Changing,
          changes = (changeId +: s.changes).take(InstanceEntity.ChangesKept)
        )
      case RepositoryRecorded(r, _) => s.copy(repository = Some(r))
      case AddressRecorded(a, _)    => s.copy(address = Some(a))
      case ChangeCompleted(changeId, purpose, version, run, epoch, at) =>
        s.copy(
          purpose = Some(purpose),
          application = InstanceState.Running,
          previous = s.running.map(_.copy(runningUntil = Some(at))),
          running = Some(version.copy(runningFrom = Some(at))),
          changeInProgress = None,
          changeProposal = None,
          changeConfirmed = None,
          lastEnded = Some(changeId),
          lastProvenRun = Some(run),
          lastProvenEpoch = Some(epoch)
        )
      case ChangeAbandoned(changeId, running, _) =>
        s.copy(
          changeInProgress = None,
          changeProposal = None,
          changeConfirmed = None,
          lastEnded = Some(changeId),
          running = running.orElse(s.running),
          application =
            if running.orElse(s.running).isDefined then InstanceState.Running
            else InstanceState.Failed
        )

  def beginChange(c: BeginChange): Effect[Done] =
    val s = currentState
    if s.changeInProgress.contains(c.changeId) then effects.reply(Done)
    else if s.changeInProgress.isDefined then
      effects.error("a change is already in progress", ErrorCode.Conflict)
    else if c.basedOnRevision != s.revision then
      effects.error(
        s"the proposal was made from revision ${c.basedOnRevision} and the purpose is now at revision ${s.revision}",
        ErrorCode.Conflict
      )
    else effects.persist(ChangeBegun(c.changeId, c.proposalId, c.by, c.at, c.acting)).thenReply(_ => Done)

  def recordRepository(r: RecordRepository): Effect[Done] =
    if currentState.repository.contains(r.repository) then effects.reply(Done)
    else if currentState.repository.isDefined then
      effects.error("a different repository is already recorded", ErrorCode.Conflict)
    else effects.persist(RepositoryRecorded(r.repository, r.at)).thenReply(_ => Done)

  def recordAddress(r: RecordAddress): Effect[Done] =
    if currentState.address.contains(r.address) then effects.reply(Done)
    else effects.persist(AddressRecorded(r.address, r.at)).thenReply(_ => Done)

  def completeChange(c: CompleteChange): Effect[Done] =
    val s = currentState
    if s.lastEnded.contains(c.changeId) && s.changeInProgress.isEmpty then effects.reply(Done)
    else if !s.changeInProgress.contains(c.changeId) then
      effects.error(s"'${c.changeId}' is not the change in progress", ErrorCode.Conflict)
    else effects.persist(ChangeCompleted(c.changeId, c.purpose, c.version, c.run, c.epoch, c.at)).thenReply(_ => Done)

  def abandonChange(c: AbandonChange): Effect[Done] =
    val s = currentState
    if s.lastEnded.contains(c.changeId) && s.changeInProgress.isEmpty then effects.reply(Done)
    else if !s.changeInProgress.contains(c.changeId) then
      effects.error(s"'${c.changeId}' is not the change in progress", ErrorCode.Conflict)
    else effects.persist(ChangeAbandoned(c.changeId, c.running, c.at)).thenReply(_ => Done)

  def get: ReadOnlyEffect[InstanceState] = effects.reply(currentState)

object InstanceEntity
    extends EventSourcedEntity.Companion[InstanceEntity, InstanceState, InstanceEvent](
      componentId = ComponentId("instance"),
      stateSerializer = Codecs.serializer[InstanceState]("instance"),
      eventSerializer = Codecs.serializer[InstanceEvent]("instance-event")
    ):
  /** There is one instance; this is its id. */
  val Id          = EntityId("instance")
  val ChangesKept = 200

  given Serializer[BeginChange]      = Codecs.serializer[BeginChange]("begin-change")
  given Serializer[CompleteChange]   = Codecs.serializer[CompleteChange]("complete-change")
  given Serializer[AbandonChange]    = Codecs.serializer[AbandonChange]("abandon-change")
  given Serializer[RecordRepository] = Codecs.serializer[RecordRepository]("record-repository")
  given Serializer[RecordAddress]    = Codecs.serializer[RecordAddress]("record-address")

  def create(context: EventSourcedEntityContext) = new InstanceEntity

  val beginChange      = command("begin-change")(_.beginChange)
  val recordRepository = command("record-repository")(_.recordRepository)
  val recordAddress    = command("record-address")(_.recordAddress)
  val completeChange   = command("complete-change")(_.completeChange)
  val abandonChange    = command("abandon-change")(_.abandonChange)
  val get              = query("get")(_.get)
