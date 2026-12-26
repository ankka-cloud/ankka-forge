package forge.application

import ankka.core.*
import ankka.core.Serializers.given
import ankka.sdk.*
import forge.domain.Usage

import java.time.Instant

// ── a conversation ──────────────────────────────────────────────────────────────────────────────────

final case class Conversation(id: String = "", owner: String = "", ownerName: String = "", startedAt: Option[Instant] = None, turns: Vector[String] = Vector.empty)

final case class StartConversation(id: String, owner: String, ownerName: String, at: Instant)

enum ConversationEvent:
  case Started(id: String, owner: String, ownerName: String, at: Instant)
  case TurnAdded(turnId: String)

/** One builder's conversation with the instance. The `Conversation` agent's session id is its id. */
final class ConversationEntity extends EventSourcedEntity[Conversation, ConversationEvent]:
  import ConversationEvent.*

  def emptyState: Conversation = Conversation()

  def applyEvent(event: ConversationEvent): Conversation = event match
    case Started(id, owner, name, at) => Conversation(id, owner, name, Some(at))
    case TurnAdded(t)                 => currentState.copy(turns = currentState.turns :+ t)

  def start(s: StartConversation): Effect[Done] =
    if currentState.id == s.id then effects.reply(Done)
    else if currentState.id.nonEmpty then effects.error("a conversation has this id", ErrorCode.Conflict)
    else effects.persist(Started(s.id, s.owner, s.ownerName, s.at)).thenReply(_ => Done)

  def addTurn(turnId: String): Effect[Done] =
    if currentState.id.isEmpty then effects.error("no such conversation", ErrorCode.NotFound)
    else if currentState.turns.contains(turnId) then effects.reply(Done)
    else effects.persist(TurnAdded(turnId)).thenReply(_ => Done)

  def get: ReadOnlyEffect[Conversation] = effects.reply(currentState)

object ConversationEntity
    extends EventSourcedEntity.Companion[ConversationEntity, Conversation, ConversationEvent](
      componentId = ComponentId("conversation"),
      stateSerializer = Codecs.serializer[Conversation]("conversation"),
      eventSerializer = Codecs.serializer[ConversationEvent]("conversation-event")
    ):
  given Serializer[StartConversation] = Codecs.serializer[StartConversation]("start-conversation")

  def create(context: EventSourcedEntityContext) = new ConversationEntity

  val start   = command("start")(_.start)
  val addTurn = command("add-turn")(_.addTurn)
  val get     = query("get")(_.get)

// ── a turn ──────────────────────────────────────────────────────────────────────────────────────────

/** What a turn's answer rests on: one tool call, recorded by the tool as it is made (FR-037). */
final case class Basis(tool: String, what: String, at: Instant)

final case class Turn(
    id: String = "",
    conversationId: String = "",
    askedBy: String = "",
    askedByName: String = "",
    text: String = "",
    askedAt: Option[Instant] = None,
    status: String = Turn.Pending,
    answer: Option[String] = None,
    basis: Vector[Basis] = Vector.empty,
    proposalId: Option[String] = None,
    notAnsweredBecause: Option[String] = None,
    duringChange: Option[String] = None,
    usage: Usage = Usage(),
    tookMs: Option[Long] = None,
    toolCalls: Int = 0,
    begun: Boolean = false,
    acting: Option[Acting] = None
)

object Turn:
  val Pending     = "pending"
  val Answered    = "answered"
  val NotAnswered = "not-answered"

final case class Ask(id: String, conversationId: String, askedBy: String, askedByName: String, text: String, duringChange: Option[String], at: Instant, acting: Option[Acting] = None)
final case class Answer(text: String, proposalId: Option[String], usage: Usage, at: Instant)
final case class NotAnswered(reason: String, usage: Usage, at: Instant)

enum TurnEvent:
  case Asked(ask: Ask)
  case Begun(at: Instant)
  case BasisRecorded(basis: Basis)
  case ProposalRecorded(proposalId: String)
  case Answered(answer: Answer)
  case GaveUp(notAnswered: NotAnswered)

/** One builder message and its reply. One outcome only: an answer after "not answered" is ignored. */
final class TurnEntity extends EventSourcedEntity[Turn, TurnEvent]:
  import TurnEvent.*

  def emptyState: Turn = Turn()

  def applyEvent(event: TurnEvent): Turn =
    val s = currentState
    event match
      case Asked(a) => Turn(a.id, a.conversationId, a.askedBy, a.askedByName, a.text, Some(a.at), duringChange = a.duringChange, acting = a.acting)
      case Begun(_)            => s.copy(begun = true)
      case BasisRecorded(b)    => s.copy(basis = s.basis :+ b, toolCalls = s.toolCalls + 1)
      case ProposalRecorded(p) => s.copy(proposalId = Some(p))
      case Answered(a) =>
        s.copy(status = Turn.Answered, answer = Some(a.text), proposalId = a.proposalId.orElse(s.proposalId), usage = a.usage,
          tookMs = s.askedAt.map(t => java.time.Duration.between(t, a.at).toMillis))
      case GaveUp(n) =>
        s.copy(status = Turn.NotAnswered, notAnsweredBecause = Some(n.reason), usage = n.usage,
          tookMs = s.askedAt.map(t => java.time.Duration.between(t, n.at).toMillis))

  def ask(a: Ask): Effect[Done] =
    if currentState.id == a.id then effects.reply(Done)
    else if currentState.id.nonEmpty then effects.error("a turn has this id", ErrorCode.Conflict)
    else effects.persist(Asked(a)).thenReply(_ => Done)

  /**
   * The agent is about to be called for this turn. Replies whether it had been already: a turn
   * whose agent call was interrupted by a restart is not called again, it ends as not answered.
   */
  def begin(at: Instant): Effect[Boolean] =
    if currentState.begun then effects.reply(true)
    else effects.persist(Begun(at)).thenReply(_ => false)

  /** Recorded by a tool; refused once the turn has ended, so a late tool call cannot change its basis. */
  def recordBasis(b: Basis): Effect[Int] =
    if currentState.status != Turn.Pending then effects.error("the turn has ended", ErrorCode.Conflict)
    else effects.persist(BasisRecorded(b)).thenReply(s => s.toolCalls)

  def recordProposal(proposalId: String): Effect[Done] =
    if currentState.proposalId.contains(proposalId) then effects.reply(Done)
    else effects.persist(ProposalRecorded(proposalId)).thenReply(_ => Done)

  def answer(a: Answer): Effect[Done] =
    if currentState.status != Turn.Pending then effects.reply(Done)
    else effects.persist(Answered(a)).thenReply(_ => Done)

  def giveUp(n: NotAnswered): Effect[Done] =
    if currentState.status != Turn.Pending then effects.reply(Done)
    else effects.persist(GaveUp(n)).thenReply(_ => Done)

  def get: ReadOnlyEffect[Turn] = effects.reply(currentState)

object TurnEntity
    extends EventSourcedEntity.Companion[TurnEntity, Turn, TurnEvent](
      componentId = ComponentId("turn"),
      stateSerializer = Codecs.serializer[Turn]("turn"),
      eventSerializer = Codecs.serializer[TurnEvent]("turn-event")
    ):
  given Serializer[Ask]         = Codecs.serializer[Ask]("ask")
  given Serializer[Basis]       = Codecs.serializer[Basis]("basis")
  given Serializer[Answer]      = Codecs.serializer[Answer]("answer")
  given Serializer[NotAnswered] = Codecs.serializer[NotAnswered]("not-answered")
  given Serializer[Int]         = Codecs.serializer[Int]("int")
  given Serializer[Instant]     = Codecs.serializer[Instant]("instant")
  given Serializer[Boolean]     = Codecs.serializer[Boolean]("boolean")

  def create(context: EventSourcedEntityContext) = new TurnEntity

  val ask            = command("ask")(_.ask)
  val begin          = command("begin")(_.begin)
  val recordBasis    = command("record-basis")(_.recordBasis)
  val recordProposal = command("record-proposal")(_.recordProposal)
  val answer         = command("answer")(_.answer)
  val giveUp         = command("give-up")(_.giveUp)
  val get            = query("get")(_.get)
