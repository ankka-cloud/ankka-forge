package forge.application

import ankka.core.*
import ankka.core.Serializers.given
import ankka.sdk.*
import forge.domain.{Difference, Purpose}

import java.time.Instant

/** The instance's answer to a request for change: the purpose as it would stand, and what differs. */
final case class Proposal(
    id: String,
    request: String,
    requestedBy: String,
    conversationId: String,
    turnId: String,
    basedOnRevision: Int,
    purpose: Purpose,
    difference: Difference,
    at: Instant
)

final case class ProposalState(
    proposal: Option[Proposal] = None,
    status: String = ProposalState.Open,
    changeId: Option[String] = None,
    decidedBy: Option[String] = None,
    decidedAt: Option[Instant] = None,
    acting: Option[Acting] = None
)

object ProposalState:
  val Open      = "open"
  val Confirmed = "confirmed"
  val Discarded = "discarded"

enum ProposalEvent:
  case Stored(proposal: Proposal)
  case Confirmed(changeId: String, by: String, at: Instant, acting: Option[Acting] = None)
  case Discarded(by: String, at: Instant, acting: Option[Acting] = None)

final case class Confirm(changeId: String, by: String, at: Instant, acting: Option[Acting] = None)
final case class Discard(by: String, at: Instant, acting: Option[Acting] = None)

/** A proposal is immutable once stored: "change the proposal" is a new one (US1, scenario 3). */
final class ProposalEntity extends EventSourcedEntity[ProposalState, ProposalEvent]:
  import ProposalEvent.*

  def emptyState: ProposalState = ProposalState()

  def applyEvent(event: ProposalEvent): ProposalState = event match
    case Stored(p) => currentState.copy(proposal = Some(p))
    case Confirmed(change, by, at, acting) =>
      currentState.copy(status = ProposalState.Confirmed, changeId = Some(change), decidedBy = Some(by), decidedAt = Some(at), acting = acting)
    case Discarded(by, at, acting) =>
      currentState.copy(status = ProposalState.Discarded, decidedBy = Some(by), decidedAt = Some(at), acting = acting)

  def store(p: Proposal): Effect[Done] =
    currentState.proposal match
      case Some(existing) if existing == p => effects.reply(Done)
      case Some(_)                         => effects.error("a proposal is never changed once stored", ErrorCode.Conflict)
      case None                            => effects.persist(Stored(p)).thenReply(_ => Done)

  def confirm(c: Confirm): Effect[Done] =
    val s = currentState
    if s.proposal.isEmpty then effects.error("no such proposal", ErrorCode.NotFound)
    else if s.status == ProposalState.Confirmed && s.changeId.contains(c.changeId) then effects.reply(Done)
    else if s.status != ProposalState.Open then effects.error(s"the proposal is ${s.status}", ErrorCode.Conflict)
    else effects.persist(Confirmed(c.changeId, c.by, c.at, c.acting)).thenReply(_ => Done)

  def discard(d: Discard): Effect[Done] =
    val s = currentState
    if s.proposal.isEmpty then effects.error("no such proposal", ErrorCode.NotFound)
    else if s.status == ProposalState.Discarded then effects.reply(Done)
    else if s.status != ProposalState.Open then effects.error(s"the proposal is ${s.status}", ErrorCode.Conflict)
    else effects.persist(Discarded(d.by, d.at, d.acting)).thenReply(_ => Done)

  def get: ReadOnlyEffect[ProposalState] = effects.reply(currentState)

object ProposalEntity
    extends EventSourcedEntity.Companion[ProposalEntity, ProposalState, ProposalEvent](
      componentId = ComponentId("proposal"),
      stateSerializer = Codecs.serializer[ProposalState]("proposal-state"),
      eventSerializer = Codecs.serializer[ProposalEvent]("proposal-event")
    ):
  given Serializer[Proposal] = Codecs.serializer[Proposal]("proposal")
  given Serializer[Confirm]  = Codecs.serializer[Confirm]("confirm-proposal")
  given Serializer[Discard]  = Codecs.serializer[Discard]("discard-proposal")

  def create(context: EventSourcedEntityContext) = new ProposalEntity

  val store   = command("store")(_.store)
  val confirm = command("confirm")(_.confirm)
  val discard = command("discard")(_.discard)
  val get     = query("get")(_.get)
