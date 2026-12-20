package forge.application

import ankka.agent.{forAgent, forSessionMemory, SessionMemoryEntity}
import ankka.core.*
import ankka.core.Serializers.given
import ankka.sdk.*
import forge.Wiring
import forge.agents.{Conversation, TurnInput}
import forge.domain.Usage

import scala.concurrent.duration.DurationInt

final case class TurnFlow(input: Option[TurnInput] = None, ended: Boolean = false)

/**
 * Runs the Conversation agent for one turn, to the turn's limits (FR-042), and records exactly one
 * outcome. A request agent's turn is not journalled step by step, so a turn interrupted by a restart
 * is not run again: it ends as not answered (FR-057). A Heartbeat keeps the workflow awake and a
 * Deadline ends the turn if nothing else does.
 */
final class TurnWorkflow(context: WorkflowContext) extends Workflow[TurnFlow]:
  private val log = org.slf4j.LoggerFactory.getLogger("forge.turn")

  private val client = context.componentClient
  private def w      = Wiring.current

  def emptyState: TurnFlow = TurnFlow()

  override def settings: WorkflowSettings =
    WorkflowSettings.builder
      .defaultStepTimeout((Wiring.current.config.limits.turnSeconds + 30).seconds)
      .defaultRecovery(RecoverStrategy.maxRetries(0).failoverTo(TurnWorkflow.giveUpStep))
      .stepRecovery(TurnWorkflow.giveUpStep, RecoverStrategy.maxRetries(10))
      .build

  def start(input: TurnInput): Effect[Done] =
    if currentState.input.exists(_.turnId == input.turnId) then effects.reply(Done)
    else effects.updateState(TurnFlow(Some(input))).transitionTo(TurnWorkflow.runStep.ref).thenReply(Done)

  def ended: ReadOnlyEffect[Boolean] = effects.reply(currentState.ended || currentState.input.isEmpty)

  private def turn(id: String) = client.forEventSourcedEntity(EntityId(id))

  private def sessionUsage(conversationId: String): Usage =
    try
      val u = client.forSessionMemory(SessionId(conversationId)).call(SessionMemoryEntity.history).invoke().usage
      Usage(u.inputTokens.toLong, u.outputTokens.toLong, u.cacheReadTokens.toLong, u.cacheWriteTokens.toLong)
    catch case _: Exception => Usage()

  def run: StepEffect =
    val input = currentState.input.get
    Heartbeat.arm(Heartbeat.Turn, input.turnId)
    Deadline.arm(Deadline.Turn, input.turnId, w.config.limits.turnSeconds.seconds)
    val alreadyBegun = turn(input.turnId).call(TurnEntity.begin).invoke(w.clock.instant())
    if alreadyBegun then
      turn(input.turnId).call(TurnEntity.giveUp).invoke(NotAnswered("the turn was interrupted by a restart", Usage(), w.clock.instant())): Unit
    else
      val before  = sessionUsage(input.conversationId)
      val started = System.currentTimeMillis()
      log.info(s"${input.turnId}: asking the conversation agent")
      val outcome =
        try Right(client.forAgent(SessionId(input.conversationId)).call(Conversation.turn).invoke(input))
        catch case e: Exception => Left(e)
      val used = sessionUsage(input.conversationId) - before
      val took = (System.currentTimeMillis() - started) / 1000
      outcome match
        case Right(_) => log.info(s"${input.turnId}: answered in ${took}s, ${used.counted} tokens")
        case Left(e)  => log.warn(s"${input.turnId}: not answered after ${took}s: ${e.getClass.getSimpleName}: ${e.getMessage}")
      outcome match
        case Right(text) =>
          val proposal = turn(input.turnId).call(TurnEntity.get).invoke().proposalId
          turn(input.turnId).call(TurnEntity.answer).invoke(Answer(text, proposal, used, w.clock.instant())): Unit
        case Left(e) =>
          val reason = e match
            case c: CommandError if c.getMessage.contains("tool") => s"the turn reached its limit on tool calls"
            case c: CommandError                                  => s"the model could not be reached or refused: ${c.getMessage}"
            case other                                            => s"the turn failed: ${other.getClass.getSimpleName}"
          turn(input.turnId).call(TurnEntity.giveUp).invoke(NotAnswered(reason, used, w.clock.instant())): Unit
    stepEffects.updateState(currentState.copy(ended = true)).thenEnd

  def giveUp: StepEffect =
    currentState.input.foreach { input =>
      log.warn(s"${input.turnId}: the turn reached its time limit")
      turn(input.turnId).call(TurnEntity.giveUp)
        .invoke(NotAnswered("the turn reached its time limit", Usage(), w.clock.instant())): Unit
    }
    stepEffects.updateState(currentState.copy(ended = true)).thenEnd

object TurnWorkflow
    extends Workflow.Companion[TurnWorkflow, TurnFlow](
      componentId = ComponentId("turn-workflow"),
      stateSerializer = Codecs.serializer[TurnFlow]("turn-flow")
    ):
  given Serializer[TurnInput] = Codecs.serializer[TurnInput]("turn-input")

  def create(context: WorkflowContext) = new TurnWorkflow(context)

  val runStep    = step("run")(_.run)
  val giveUpStep = step("give-up")(_.giveUp)
  val start      = command("start")(_.start)
  val ended      = query("ended")(_.ended)
