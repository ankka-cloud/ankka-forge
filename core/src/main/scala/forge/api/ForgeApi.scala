package forge.api

import com.github.plokhotnyuk.jsoniter_scala.core.JsonValueCodec
import ankka.core.{Codecs, CommandError, EntityId, ErrorCode}
import ankka.http.{Acl, EndpointClients, FromBody, HttpEndpoint, HttpProblem, Respond}
import forge.{Ids, Wiring}
import forge.access.{Caller, Callers, Sessions}
import forge.application.*
import forge.domain.{Limits, Purpose}

final case class InstanceView(
    purpose: Option[Purpose],
    application: String,
    running: Option[RunningView],
    repository: Option[String],
    address: Option[String],
    changeInProgress: Option[String],
    brokerConfigured: Boolean,
    reachability: Vector[String]
)
final case class RunningView(version: String, commit: String, since: Option[String])
final case class Created(id: String)
final case class Message(text: String, reference: Option[String] = None)

/** What an actor may say with an act: the words the person made it with. No body says nothing. */
final case class Words(reference: Option[String] = None)

object Words:
  private val codec: JsonValueCodec[Words] = Wire.make

  /** As any JSON body, except that none at all, which is what the page sends, is `{}`. */
  given FromBody[Words] = new FromBody[Words]:
    private val json             = FromBody.json(using codec)
    val contentType              = json.contentType
    def read(bytes: Array[Byte]) = if bytes.forall(_.toChar.isWhitespace) then Right(Words()) else json.read(bytes)
    override val shape           = json.shape

final case class ConversationView(id: String, startedAt: Option[String], turns: Vector[Turn])
final case class ConversationSummary(id: String, startedAt: Option[String], lastMessage: Option[String])
final case class ProposalView(proposal: Option[Proposal], status: String, changeId: Option[String], cannotConfirm: Option[String], decidedBy: Option[String], acting: Option[Acting])
final case class ChangeSummary(id: String, request: String, stage: String, confirmedBy: String, startedAt: Option[String], endedAt: Option[String], outcome: Option[String], tokens: Long, acting: Option[Acting])

object ApiWire:
  given JsonValueCodec[InstanceView]                = Wire.make
  given JsonValueCodec[Created]                     = Wire.make
  given JsonValueCodec[Message]                     = Wire.make
  given JsonValueCodec[ConversationView]            = Wire.make
  given conversationList: JsonValueCodec[Vector[ConversationSummary]] = Wire.make
  given JsonValueCodec[Turn]                        = Wire.make
  given JsonValueCodec[ProposalView]                = Wire.make
  given JsonValueCodec[ChangeRecord]                = Wire.make
  given changeList: JsonValueCodec[Vector[ChangeSummary]] = Wire.make

/**
 * The routes the page, an actor and an acting service call (contracts/core-api.md). Every one needs
 * a builder, by session, by a listed actor's token or, to read alone, by a leave given to a listed
 * acting service, decided in the handler (`Callers`); a `POST` on a session needs its CSRF value. Confirming a proposal is the only route that causes anything outside the
 * core to change (FR-014).
 */
final class ForgeApi(clients: EndpointClients) extends HttpEndpoint("/api"):
  import ApiWire.given

  val acl: Acl = CoreAccess.api

  private def w        = Wiring.current
  private def client   = clients.componentClient
  private def callers  = Callers(new Sessions(client, w.oidc, w.config, w.clock), w.oidc, w.builders, w.config)
  private def reader() = callers.builder(request)
  private def writer() = callers.builder(request, changing = true)
  private def now      = w.clock.instant()

  /** What the act is recorded as made through, or a 400 before anything is recorded. */
  private def acting(by: Caller, reference: Option[String], required: Boolean = false): Option[Acting] =
    Acting.of(by.actor, reference, required).fold(why => throw HttpProblem.badRequest(why), identity)

  private def instance = client.forEventSourcedEntity(InstanceEntity.Id).call(InstanceEntity.get).invoke()
  private def es(id: String) = client.forEventSourcedEntity(EntityId(id))

  // ── the instance ──────────────────────────────────────────────────────────

  get("/instance") { () =>
    reader(): Unit
    val s = instance
    InstanceView(
      s.purpose,
      s.application,
      s.running.map(v => RunningView(v.id, v.commit, v.runningFrom.map(_.toString))),
      s.repository.map(_.url),
      s.address,
      s.changeInProgress,
      w.config.broker.isDefined,
      forge.platform.Startup.unreachable
    )
  }

  // ── conversations and turns ───────────────────────────────────────────────

  get("/conversations") { () =>
    val p   = reader()
    val ids = client.forKeyValueEntity(EntityId(p.subject)).call(OwnerIndexEntity.get).invoke().conversations
    ids.map { id =>
      val c    = es(id).call(ConversationEntity.get).invoke()
      val last = c.turns.lastOption.map(t => es(t).call(TurnEntity.get).invoke().text.take(120))
      ConversationSummary(c.id, c.startedAt.map(_.toString), last)
    }
  }

  post("/conversations") { () =>
    val p  = writer()
    val id = s"k-${Ids.short()}"
    es(id).call(ConversationEntity.start).invoke(StartConversation(id, p.subject, p.name, now)): Unit
    client.forKeyValueEntity(EntityId(p.subject)).call(OwnerIndexEntity.add).invoke(id): Unit
    Respond(Created(id), 201)
  }

  private def ownConversation(id: String, subject: String): Conversation =
    val c = es(id).call(ConversationEntity.get).invoke()
    if c.id.isEmpty || c.owner != subject then throw HttpProblem.notFound("no such conversation")
    c

  get("/conversations/{id}") { (id: String) =>
    val p = reader()
    val c = ownConversation(id, p.subject)
    ConversationView(c.id, c.startedAt.map(_.toString), c.turns.map(t => es(t).call(TurnEntity.get).invoke()))
  }

  postBody("/conversations/{id}/messages") { (id: String, m: Message) =>
    val p = writer()
    val c = ownConversation(id, p.subject)
    if m.text.trim.isEmpty then throw HttpProblem.badRequest("say something")
    val through = acting(p, m.reference)
    if m.text.length > 20000 then throw HttpProblem.badRequest("a message is at most 20,000 characters")
    c.turns.lastOption.foreach { last =>
      if es(last).call(TurnEntity.get).invoke().status == Turn.Pending then
        throw HttpProblem.conflict("the last message is still being answered")
    }
    val turnId = s"t-${Ids.short()}"
    val during = instance.changeInProgress
    es(turnId).call(TurnEntity.ask).invoke(Ask(turnId, id, p.subject, p.name, m.text, during, now, through)): Unit
    es(id).call(ConversationEntity.addTurn).invoke(turnId): Unit
    client.forWorkflow(EntityId(turnId)).call(TurnWorkflow.start)
      .invoke(forge.agents.TurnInput(turnId, id, m.text, p.name, during)): Unit
    Respond(Created(turnId), 202)
  }

  get("/turns/{id}") { (id: String) =>
    val p = reader()
    val t = es(id).call(TurnEntity.get).invoke()
    if t.id.isEmpty then throw HttpProblem.notFound("no such turn")
    ownConversation(t.conversationId, p.subject): Unit
    t
  }

  // ── proposals ─────────────────────────────────────────────────────────────

  private def proposal(id: String): ProposalState =
    val s = es(id).call(ProposalEntity.get).invoke()
    if s.proposal.isEmpty then throw HttpProblem.notFound("no such proposal")
    s

  private def cannotConfirm(s: ProposalState, inst: InstanceState): Option[String] =
    if s.status != ProposalState.Open then Some(s.status)
    else if inst.changeInProgress.isDefined then Some("change-in-progress")
    else if s.proposal.exists(_.basedOnRevision != inst.revision) then Some("stale")
    else None

  get("/proposals/{id}") { (id: String) =>
    reader(): Unit
    val s = proposal(id)
    ProposalView(s.proposal, s.status, s.changeId, cannotConfirm(s, instance), s.decidedBy, s.acting)
  }

  /** Confirming: the instance admits one change at a time, and only on the purpose the proposal was made from. */
  postBody("/proposals/{id}/confirm") { (id: String, words: Words) =>
    val p = writer()
    val s = proposal(id)
    if s.status == ProposalState.Confirmed then Respond(Created(s.changeId.getOrElse("")), 201)
    else
      cannotConfirm(s, instance).foreach(reason => throw HttpProblem.conflict(reason))
      val through  = acting(p, words.reference, required = true)
      val prop     = s.proposal.get
      val changeId = s"c-${Ids.short()}"
      try
        client.forEventSourcedEntity(InstanceEntity.Id).call(InstanceEntity.beginChange)
          .invoke(BeginChange(changeId, id, prop.basedOnRevision, p.name, now, through)): Unit
      catch case e: CommandError if e.code == ErrorCode.Conflict => throw HttpProblem.conflict(e.getMessage)
      es(id).call(ProposalEntity.confirm).invoke(Confirm(changeId, p.name, now, through)): Unit
      ForgeApi.startChange(client, changeId, prop, p.name, through)
      Respond(Created(changeId), 201)
  }

  postBody("/proposals/{id}/discard") { (id: String, words: Words) =>
    val p       = writer()
    val through = acting(p, words.reference)
    proposal(id): Unit
    try es(id).call(ProposalEntity.discard).invoke(Discard(p.name, now, through)): Unit
    catch case e: CommandError => throw HttpProblem.conflict(e.getMessage)
    Respond((), 204)
  }

  // ── changes ───────────────────────────────────────────────────────────────

  get("/changes") { () =>
    reader(): Unit
    instance.changes.map { id =>
      val c = es(id).call(ChangeEntity.get).invoke()
      ChangeSummary(c.id, c.request, c.stage, c.confirmedBy, c.startedAt.map(_.toString), c.endedAt.map(_.toString),
        c.outcome.map(o => s"${o.result}: ${o.reason}"), c.usage.counted, c.acting)
    }
  }

  get("/changes/{id}") { (id: String) =>
    reader(): Unit
    val after = query.optional[Int]("after").getOrElse(0)
    val c = es(id).call(ChangeEntity.since).invoke(StepsAfter(after))
    if c.id.isEmpty then throw HttpProblem.notFound("no such change")
    c
  }

  /** The change's stages, steps and outcome as they are recorded (contracts/core-api.md, "The stream"). */
  sseEvents("/changes/{id}/steps") { (id: String) =>
    val p      = reader()
    val after  = query.optional[Int]("after").getOrElse(0)
    val change = es(id)
    // Admitted within the verifier's allowance for clocks, but a stream may not outlive its token.
    if p.expiresAt.exists(!_.isAfter(now)) then throw HttpProblem.unauthorized("the token has expired")
    // A change just confirmed is in progress a moment before its record begins; the stream waits for it.
    if change.call(ChangeEntity.since).invoke(StepsAfter(after)).id.isEmpty && !instance.changeInProgress.contains(id) then
      throw HttpProblem.notFound("no such change")
    ChangeStream.of(n => change.call(ChangeEntity.since).invokeAsync(StepsAfter(n)), after, p.expiresAt, w.clock, w.pace.follow)
  }

  postBody("/changes/{id}/cancel") { (id: String, words: Words) =>
    val p       = writer()
    val through = acting(p, words.reference)
    try es(id).call(ChangeEntity.requestCancel).invoke(CancelRequest(p.name, now, through)): Unit
    catch
      case e: CommandError if e.code == ErrorCode.NotFound => throw HttpProblem.notFound(e.getMessage)
      case e: CommandError                                 => throw HttpProblem.conflict(e.getMessage)
    Respond((), 202)
  }

object ForgeApi:
  /** Starts a confirmed change's workflow and its heartbeat. Both are safe to do twice. */
  def startChange(client: ankka.sdk.ComponentClient, changeId: String, proposal: Proposal, by: String, acting: Option[Acting]): Unit =
    val w      = Wiring.current
    val before = client.forEventSourcedEntity(InstanceEntity.Id).call(InstanceEntity.get).invoke().purpose
    val limits = Limits(w.config.limits.changeAttempts, w.config.limits.changeTokens, w.config.limits.changeMinutes)
    client.forWorkflow(EntityId(changeId)).call(ChangeWorkflow.start)
      .invoke(StartChange(changeId, proposal.id, proposal.request, by, before, proposal.purpose, proposal.difference, limits, w.clock.instant(), acting)): Unit
    Heartbeat.arm(Heartbeat.Change, changeId)
