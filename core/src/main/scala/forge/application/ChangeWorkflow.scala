package forge.application

import ankka.agent.Json
import ankka.agent.autonomous.{forAutonomousAgent, forTask, tasks, TaskStatus}
import ankka.controlplane.api.ServiceLifecycle
import ankka.core.*
import ankka.core.Serializers.given
import ankka.sdk.*
import forge.Wiring
import forge.agents.{Builder, BuilderBrief, BuilderTasks}
import forge.domain.*
import forge.github.{CheckOutput, GitHubFailure}
import forge.platform.{ControlPlaneClient, ControlPlaneFailure, Descriptors}
import forge.platform.Descriptors.Target
import forge.proving.*

import java.time.Instant
import ankka.core.effect.StepRef

import scala.concurrent.duration.{DurationInt, DurationLong, FiniteDuration}

/** What the agent's `check` and `prove` tools asked the workflow for, keyed by what they ask (R5). */
final case class ToolRequest(
    key: String,
    kind: String,
    message: Option[String] = None,
    status: String = ToolRequest.Pending,
    commit: Option[String] = None,
    passed: Boolean = false,
    text: String = ""
)

object ToolRequest:
  val Check   = "check"
  val Prove   = "prove"
  val Pending = "pending"
  val Working = "working"
  val Done    = "done"

final case class Checked(commit: String, passed: Boolean)
final case class Proven(commit: String, passed: Boolean, run: String)

final case class StartChange(
    changeId: String,
    proposalId: String,
    request: String,
    by: String,
    before: Option[Purpose],
    purpose: Purpose,
    difference: Difference,
    limits: Limits,
    at: Instant,
    acting: Option[Acting] = None
)

/** Where the change workflow is, and everything it has asked the outside world for. */
final case class ChangeFlow(
    changeId: String = "",
    proposalId: String = "",
    request: String = "",
    by: String = "",
    branch: String = "",
    before: Option[Purpose] = None,
    purpose: Option[Purpose] = None,
    difference: Option[Difference] = None,
    limits: Option[Limits] = None,
    startedAt: Option[Instant] = None,
    status: String = ChangeFlow.NotStarted,
    stage: String = Stage.Preparing,
    requests: Vector[ToolRequest] = Vector.empty,
    edits: Int = 0,
    attempts: Int = 0,
    checked: Option[Checked] = None,
    proven: Option[Proven] = None,
    waitingSince: Option[Instant] = None,
    generation: Option[Long] = None,
    retrying: Option[Retrying] = None,
    swept: Vector[SweepRecord] = Vector.empty,
    previous: Option[Version] = None,
    candidate: Option[Version] = None,
    replaced: Boolean = false,
    ending: Option[Outcome] = None,
    judgeUsage: Usage = Usage(),
    lastTried: Option[String] = None,
    limitReached: Option[String] = None,
    acting: Option[Acting] = None
):
  def current: Option[ToolRequest] = requests.find(_.status == ToolRequest.Working)
  def pending: Option[ToolRequest] = requests.find(_.status == ToolRequest.Pending)
  def update(r: ToolRequest): ChangeFlow = copy(requests = requests.map(x => if x.key == r.key then r else x))

final case class Retrying(system: String, since: Instant, message: String)

object ChangeFlow:
  val NotStarted = "not-started"
  val Running    = "running"
  val Ended      = "ended"

final case class RequestTool(key: String, kind: String, message: Option[String])

/**
 * One change, as a workflow of short steps that ask before they act (data-model.md, "What happens
 * once"; research.md R5). Every outside effect is here and nowhere else: the agent's tools only ask
 * for one by key and wait for the answer. A Heartbeat keeps the workflow awake across restarts.
 */
final class ChangeWorkflow(context: WorkflowContext) extends Workflow[ChangeFlow]:

  private val client       = context.componentClient
  private def w: Wiring     = Wiring.current
  private def now: Instant = w.clock.instant()
  private def s            = currentState

  def emptyState: ChangeFlow = ChangeFlow()

  override def settings: WorkflowSettings =
    WorkflowSettings.builder
      .defaultStepTimeout(2.minutes)
      .defaultRecovery(RecoverStrategy.maxRetries(3).failoverTo(ChangeWorkflow.failStep))
      .stepTimeout(ChangeWorkflow.proveRunStep, 15.minutes)
      .stepTimeout(ChangeWorkflow.endStep, 2.minutes)
      .stepRecovery(ChangeWorkflow.endStep, RecoverStrategy.maxRetries(20))
      .stepRecovery(ChangeWorkflow.failStep, RecoverStrategy.maxRetries(20))
      .build

  // ── commands and queries ──────────────────────────────────────────────────

  def start(c: StartChange): Effect[Done] =
    if s.changeId == c.changeId then effects.reply(Done)
    else if s.status != ChangeFlow.NotStarted then effects.error("a change is already running here", ErrorCode.Conflict)
    else
      effects
        .updateState(
          ChangeFlow(
            changeId = c.changeId,
            proposalId = c.proposalId,
            request = c.request,
            by = c.by,
            branch = s"change/${c.changeId}",
            before = c.before,
            purpose = Some(c.purpose),
            difference = Some(c.difference),
            limits = Some(c.limits),
            startedAt = Some(c.at),
            status = ChangeFlow.Running,
            acting = c.acting
          )
        )
        .transitionTo(ChangeWorkflow.prepareStep.ref)
        .thenReply(Done)

  /**
   * A tool asks for a check run or a proving, by key. The same key always gets the same request,
   * which is what makes a tool that runs again after a restart harmless.
   */
  def request(r: RequestTool): Effect[ToolRequest] =
    s.requests.find(_.key == r.key) match
      case Some(existing) => effects.reply(existing)
      case None =>
        refusal(r) match
          case Some(reason) =>
            val refused = ToolRequest(r.key, r.kind, r.message, ToolRequest.Done, text = reason)
            // A limit ends the change, naming it, whatever the agent does next (FR-050).
            val limit = Option.when(reason.contains("limit of"))(reason)
            effects.updateState(s.copy(requests = s.requests :+ refused, limitReached = s.limitReached.orElse(limit))).thenReply(refused)
          case None =>
            val accepted = ToolRequest(r.key, r.kind, r.message, commit = Option.when(r.kind == ToolRequest.Prove)(s.checked.map(_.commit).getOrElse("")))
            effects.updateState(s.copy(requests = s.requests :+ accepted)).thenReply(accepted)

  private def refusal(r: RequestTool): Option[String] =
    val limits = s.limits.getOrElse(Limits(0, 0, 0))
    if s.status != ChangeFlow.Running || s.stage != Stage.Writing then Some(s"the change is ${s.stage}; nothing more can be checked or proven")
    else if s.ending.isDefined then Some(s"the change is ending: ${s.ending.get.reason}")
    else if s.attempts >= limits.attempts then Some(s"the change's limit of ${limits.attempts} attempts is reached")
    else if s.requests.exists(x => x.status != ToolRequest.Done) then Some("another check or proving is still running; wait for it")
    else if r.kind == ToolRequest.Prove then
      s.checked match
        case None                     => Some("nothing has been checked yet: call check first")
        case Some(c) if !c.passed     => Some("the last check failed: fix it and call check again before proving")
        case Some(c) if s.proven.exists(p => p.commit == c.commit) =>
          Some(s"commit ${c.commit.take(7)} has already been proven (${if s.proven.get.passed then "it passed" else "it failed"}); change something and check again")
        case _                        => None
    else None

  def requestStatus(key: String): ReadOnlyEffect[Option[ToolRequest]] = effects.reply(s.requests.find(_.key == key))

  def flow: ReadOnlyEffect[ChangeFlow] = effects.reply(s)

  def ended: ReadOnlyEffect[Boolean] = effects.reply(s.status == ChangeFlow.Ended || s.status == ChangeFlow.NotStarted)

  // ── helpers ───────────────────────────────────────────────────────────────

  private def change = client.forEventSourcedEntity(EntityId(s.changeId))

  private def step(kind: String, summary: String, link: Option[String] = None, detail: Option[Json] = None, key: Option[String] = None): Unit =
    change.call(ChangeEntity.addStep).invoke(AddStep(kind, summary, link, detail, key, now)): Unit

  private def enter(stage: String, flow: ChangeFlow = currentState): ChangeFlow =
    change.call(ChangeEntity.enterStage).invoke(EnterStage(stage, now)): Unit
    flow.copy(stage = stage)

  private def waited(flow: ChangeFlow): FiniteDuration =
    flow.waitingSince.map(t => java.time.Duration.between(t, now).toMillis.millis).getOrElse(0.millis)

  /** Ends the change: the outcome is recorded and the `end` step tidies up. */
  private def ending(flow: ChangeFlow, result: String, reason: String): StepEffect =
    stepEffects
      .updateState(flow.copy(ending = Some(Outcome(result, reason, flow.stage, flow.lastTried))))
      .thenTransitionTo(ChangeWorkflow.endStep.ref)

  /**
   * Runs a step's work; a dependency that cannot be reached is waited for and retried (FR-056) until
   * ten minutes have passed, and then the change ends naming it.
   */
  private def outside(again: StepRef)(work: => StepEffect): StepEffect =
    try
      val effect = work
      effect
    catch
      case f: GitHubFailure if f.kind == GitHubFailure.Unavailable         => retry(again, "GitHub", f.message)
      case f: ControlPlaneFailure if f.kind == ControlPlaneFailure.Unavailable => retry(again, "the platform's control plane", f.message)
      case f: AppUnavailable                                               => retry(again, "the application", f.getMessage)
      case f: GitHubFailure if f.kind == GitHubFailure.RateLimited =>
        ending(s, Stage.Failed, s"GitHub refused for rate: ${f.message}")
      case f: GitHubFailure        => ending(s, Stage.Failed, s"GitHub refused: ${f.message}")
      case f: ControlPlaneFailure  => ending(s, Stage.Failed, s"the platform refused: ${f.message}")

  private def retry(again: StepRef, system: String, message: String): StepEffect =
    val since = s.retrying.filter(_.system == system).map(_.since).getOrElse(now)
    if java.time.Duration.between(since, now).toMillis >= w.pace.giveUpAfter.toMillis then
      ending(s.copy(retrying = None), Stage.Failed, s"$system could not be reached for ${w.pace.giveUpAfter.toSeconds} seconds; it said: $message")
    else
      stepEffects.updateState(s.copy(retrying = Some(Retrying(system, since, message)))).thenPause(w.pace.retry, again)

  // ── preparing ─────────────────────────────────────────────────────────────

  def prepare: StepEffect = outside(ChangeWorkflow.prepareStep.ref) {
    val flow = enter(Stage.Preparing).copy(retrying = None)
    val purpose = flow.purpose.get
    change.call(ChangeEntity.begin).invoke(BeginRecord(flow.changeId, flow.proposalId, flow.request, flow.by, flow.branch, flow.limits.get, flow.startedAt.get, flow.acting)): Unit
    val repo = Steps.ensureRepository(w)
    client.forEventSourcedEntity(InstanceEntity.Id).call(InstanceEntity.recordRepository)
      .invoke(RecordRepository(repo, now)): Unit
    val main   = Steps.ensureTemplate(w)
    val branch = Steps.ensureBranch(w, flow.branch, main)
    Steps.ensurePurpose(w, flow.branch, branch, purpose, flow.changeId)
    step(StepKind.Note, s"Prepared the branch ${flow.branch} from main at ${main.take(7)}", Some(s"${repo.url}/tree/${flow.branch}"), key = Some("prepared"))
    // The agent's task: its id is the change's, so creating it twice is harmless.
    val brief = BuilderBrief.instructions(flow.changeId, flow.request, flow.before, purpose, flow.difference.get)
    try client.tasks.create(BuilderTasks.build, brief).withId(flow.changeId).create(): Unit
    catch case e: CommandError if e.code == ErrorCode.Conflict => ()
    client.forAutonomousAgent(Builder)(flow.changeId).assign(flow.changeId): Unit
    stepEffects
      .updateState(enter(Stage.Writing, flow).copy(retrying = None))
      .thenTransitionTo(ChangeWorkflow.writingStep.ref)
  }

  // ── writing: waiting for the agent ───────────────────────────────────────

  def writing: StepEffect =
    val flow   = s.copy(stage = Stage.Writing)
    val record = change.call(ChangeEntity.get).invoke()
    val usage  = Steps.builderUsage(client, flow.changeId) + flow.judgeUsage
    change.call(ChangeEntity.recordUsage).invoke(usage): Unit
    val limits = flow.limits.get
    val minutes = flow.startedAt.map(t => java.time.Duration.between(t, now).toMinutes).getOrElse(0L)
    if record.cancel.isDefined then ending(flow, Stage.Cancelled, s"cancelled by ${record.cancel.get.by}")
    else if flow.limitReached.isDefined then ending(flow, Stage.Failed, flow.limitReached.get.replace("the change's limit", "the change reached its limit"))
    else if usage.counted >= limits.tokens then
      ending(flow, Stage.Failed, s"the change reached its limit on model usage (${limits.tokens} tokens)")
    else if minutes >= limits.minutes then
      ending(flow, Stage.Failed, s"the change reached its limit on time (${limits.minutes} minutes)")
    else
      val task = client.forTask(flow.changeId).get()
      task.status match
        case TaskStatus.Completed =>
          (flow.proven, flow.checked) match
            case (Some(p), Some(c)) if p.passed && p.commit == c.commit =>
              stepEffects.updateState(flow).thenTransitionTo(ChangeWorkflow.sweepBeforeStep.ref)
            case _ =>
              ending(flow, Stage.Failed, "the agent finished without a version that passed every check")
        case TaskStatus.Failed =>
          ending(flow, Stage.Failed, s"the agent gave up: ${task.reason.getOrElse("no reason given")}")
        case TaskStatus.Cancelled =>
          ending(flow, Stage.Failed, s"the agent's task was cancelled: ${task.reason.getOrElse("")}")
        case _ =>
          flow.pending match
            case Some(r) =>
              val working = flow.update(r.copy(status = ToolRequest.Working)).copy(attempts = flow.attempts + 1, waitingSince = Some(now))
              change.call(ChangeEntity.countAttempt).invoke(working.attempts): Unit
              val next = if r.kind == ToolRequest.Check then ChangeWorkflow.commitStep else ChangeWorkflow.deployProvingStep
              stepEffects.updateState(working).thenTransitionTo(next.ref)
            case None =>
              // Nothing changed, so nothing is written: a step's state replaces the workflow's when
              // the step returns, and a `request` accepted while this one ran would be lost with it.
              if flow == s then stepEffects.thenPause(w.pace.writing, ChangeWorkflow.writingStep.ref)
              else stepEffects.updateState(flow).thenPause(w.pace.writing, ChangeWorkflow.writingStep.ref)

  /** The current tool request is answered, and the workflow goes back to waiting for the agent. */
  private def answer(flow: ChangeFlow, passed: Boolean, text: String): StepEffect =
    val r = flow.current.get
    val answered = flow.update(r.copy(status = ToolRequest.Done, passed = passed, text = text))
    stepEffects
      .updateState(enter(Stage.Writing, answered).copy(waitingSince = None, retrying = None))
      .thenTransitionTo(ChangeWorkflow.writingStep.ref)

  // ── checking ──────────────────────────────────────────────────────────────

  def commit: StepEffect = outside(ChangeWorkflow.commitStep.ref) {
    val flow = enter(Stage.Checking)
    val r    = flow.current.get
    val staged = client.forEventSourcedEntity(EntityId(flow.changeId)).call(WorkspaceEntity.get).invoke().staged
    val n = flow.edits + 1
    val trailer = s"Forge-Edit: ${flow.changeId}.$n"
    Steps.commitStaged(w, flow.branch, staged, r.message.getOrElse("Edit"), trailer) match
      case None =>
        answer(flow, passed = false, "nothing is staged: write or delete a file before calling check")
      case Some(sha) =>
        client.forEventSourcedEntity(EntityId(flow.changeId)).call(WorkspaceEntity.clear).invoke(Committed(staged)): Unit
        change.call(ChangeEntity.recordCommit).invoke(sha): Unit
        val url = s"https://github.com/${w.config.github.owner}/${w.config.github.repository}/commit/$sha"
        step(StepKind.Edit, r.message.getOrElse("Edit"), Some(url),
          Some(Json.obj("commit" -> Json.str(sha), "files" -> Json.Arr(staged.keys.toVector.sorted.map(Json.str)))), key = Some(s"edit-$n"))
        stepEffects
          .updateState(flow.update(r.copy(commit = Some(sha))).copy(edits = n, waitingSince = Some(now), lastTried = Some(s"edit ${sha.take(7)}: ${r.message.getOrElse("")}")))
          .thenTransitionTo(ChangeWorkflow.checkWaitStep.ref)
  }

  def checkWait: StepEffect = outside(ChangeWorkflow.checkWaitStep.ref) {
    val flow = s
    val r    = flow.current.get
    val sha  = r.commit.get
    val runs = w.github.runs(sha)
    runs.sortBy(-_.id).headOption match
      case None if waited(flow) > 5.minutes =>
        step(StepKind.CheckRun, s"No check run started for ${sha.take(7)} within 5 minutes", key = Some(s"run-$sha"))
        answer(flow.copy(checked = Some(Checked(sha, passed = false))), passed = false,
          "the repository's checks never started for this commit; try check again")
      case Some(run) if run.completed =>
        val passed = run.conclusion.contains("success")
        val excerpt =
          if passed then ""
          else
            val failed = w.github.jobs(run.id).filter(j => !j.conclusion.contains("success") && !j.conclusion.contains("skipped"))
            failed.map(j => s"Job '${j.name}':\n" + CheckOutput.excerpt(w.github.jobLog(j.id), secrets = w.config.secrets)).mkString("\n\n")
        step(StepKind.CheckRun, if passed then s"Checks passed for ${sha.take(7)}" else s"Checks failed for ${sha.take(7)}",
          Some(run.url), Some(Json.obj("conclusion" -> Json.str(run.conclusion.getOrElse("")), "excerpt" -> Json.str(excerpt))), key = Some(s"run-$sha"))
        answer(flow.copy(checked = Some(Checked(sha, passed))), passed,
          if passed then s"the checks passed for ${sha.take(7)}; you can prove it" else s"the checks failed for ${sha.take(7)}:\n$excerpt")
      case _ if waited(flow) > w.config.waitCheckRun =>
        step(StepKind.CheckRun, s"The check run for ${sha.take(7)} did not end within ${w.config.waitCheckRun.toMinutes} minutes", key = Some(s"run-$sha"))
        answer(flow.copy(checked = Some(Checked(sha, passed = false))), passed = false, "the check run did not end in time; try check again")
      case _ => stepEffects.updateState(flow).thenPause(w.pace.checkRun, ChangeWorkflow.checkWaitStep.ref)
  }

  // ── proving ───────────────────────────────────────────────────────────────

  def deployProving: StepEffect = outside(ChangeWorkflow.deployProvingStep.ref) {
    val flow = enter(Stage.Proving)
    val r = flow.current.get
    val commit = r.commit.getOrElse("")
    val main = w.github.ref("main")
    val protectedProblems = ProtectedPaths.problems(w.github, w.template, commit, main)
    if protectedProblems.nonEmpty then
      step(StepKind.Probe, "The commit changes what only the forge may change", detail = Some(Json.obj("problems" -> Json.Arr(protectedProblems.map(Json.str)))), key = Some(s"protected-$commit"))
      answer(flow.copy(proven = Some(Proven(commit, passed = false, ""))), passed = false, protectedProblems.mkString("\n"))
    else
      val descriptor = Descriptors.compose(w.config, Target.Proving, commit)
      val generation = Steps.applyOnce(w, descriptor)
      step(StepKind.Deployment, s"Deploying ${commit.take(7)} to the proving copy", detail = Some(Json.obj("image" -> Json.str(descriptor.service.image), "generation" -> Json.num(generation.toDouble))), key = Some(s"prove-deploy-$commit"))
      stepEffects.updateState(flow.copy(generation = Some(generation), waitingSince = Some(now))).thenTransitionTo(ChangeWorkflow.provingWaitStep.ref)
  }

  def provingWait: StepEffect = outside(ChangeWorkflow.provingWaitStep.ref) {
    val flow   = s
    val commit = flow.current.flatMap(_.commit).getOrElse("")
    Steps.rollout(w, w.config.provingService, flow.generation.getOrElse(0L), waited(flow), w.config.waitRollout) match
      case Steps.Rollout.Ready => stepEffects.updateState(flow).thenTransitionTo(ChangeWorkflow.proveRunStep.ref)
      case Steps.Rollout.Waiting => stepEffects.updateState(flow).thenPause(w.pace.rollout, ChangeWorkflow.provingWaitStep.ref)
      case Steps.Rollout.Refused(said) =>
        step(StepKind.Deployment, s"The proving copy did not become ready: $said", key = Some(s"prove-ready-$commit"))
        answer(flow.copy(proven = Some(Proven(commit, passed = false, ""))), passed = false,
          s"the proving copy did not become ready. The platform said: $said")
  }

  def proveRun: StepEffect = outside(ChangeWorkflow.proveRunStep.ref) {
    val flow    = s
    val commit  = flow.current.flatMap(_.commit).getOrElse("")
    val purpose = flow.purpose.get
    val token   = CheckRunner.token(flow.changeId, flow.attempts)
    val judge   = new forge.agents.JudgeCalls(client, s"judge-${flow.changeId}-${flow.attempts}")
    val topics  = w.config.broker.map(b => new TopicSteps(b, s"proving.${w.config.provingEpoch}."))
    val runner  = new CheckRunner(w.application, judge, topics = topics)
    val problems = Vector.newBuilder[String]
    VersionSpec.read(w.application, Deployment.Proving) match
      case Left(why) => problems += s"the proving copy's /_forge/spec could not be read: $why"
      case Right(spec) =>
        val mismatched = SpecMatch.problems(purpose, spec)
        val probed     = Probe.problems(spec, w.application)
        step(StepKind.Probe,
          if probed.isEmpty then s"Every one of ${spec.routes.size} routes refused a caller with no credentials" else s"${probed.size} route(s) answered a caller with no credentials",
          detail = Some(Json.obj("problems" -> Json.Arr((mismatched ++ probed).map(Json.str)))), key = Some(s"probe-$token"))
        problems ++= mismatched ++ probed
    // Data an earlier version wrote, read by this one (FR-028).
    val instance = client.forEventSourcedEntity(InstanceEntity.Id).call(InstanceEntity.get).invoke()
    val readBack =
      instance.lastProvenRun.filter(_ => instance.lastProvenEpoch.contains(w.config.provingEpoch)) match
        case Some(old) => ReadBack.run(runner, purpose, flow.difference.get, old)
        case None =>
          if instance.running.isDefined then
            step(StepKind.ReadBack, "Proven on fresh data only: the proving copy holds nothing from an earlier version", key = Some(s"readback-$token"))
          Vector.empty
    readBack.foreach { c =>
      step(StepKind.ReadBack, if c.passed then s"Read back '${c.checkId}' from an earlier version's records" else s"Could not read back '${c.checkId}'",
        detail = Some(Steps.checkJson(c)), key = Some(s"readback-$token-${c.checkId}"))
    }
    problems ++= readBack.filterNot(_.passed).map(c => "reading back records an earlier version stored: " + c.describeFailure)
    val runs = if problems.result().isEmpty then runner.run(purpose, purpose.checks, token) else Vector.empty
    runs.foreach { c =>
      step(StepKind.AcceptanceCheck, s"${if c.passed then "Passed" else "Failed"}: ${c.title}", detail = Some(Steps.checkJson(c)), key = Some(s"check-$token-${c.checkId}"))
    }
    problems ++= runs.filterNot(_.passed).map(_.describeFailure)
    if problems.result().isEmpty then problems ++= SpecMatch.recordProblems(purpose, w.application, Deployment.Proving)
    val all     = problems.result()
    val usage   = judge.usage()
    val passed  = all.isEmpty
    val proven  = Proven(commit, passed, token)
    answer(
      flow.copy(proven = Some(proven), judgeUsage = flow.judgeUsage + usage,
        lastTried = Some(s"proving ${commit.take(7)}")),
      passed,
      if passed then s"every check passed on the proving copy for ${commit.take(7)}; complete the task when you are done"
      else "proving failed:\n" + all.mkString("\n\n")
    )
  }

  // ── replacing ─────────────────────────────────────────────────────────────

  def sweepBefore: StepEffect = outside(ChangeWorkflow.sweepBeforeStep.ref) {
    val flow     = enter(Stage.Replacing)
    val instance = client.forEventSourcedEntity(InstanceEntity.Id).call(InstanceEntity.get).invoke()
    val swept = instance.running.flatMap(_ => flow.before) match
      case Some(before) =>
        val records = Sweep.before(before, w.application, w.config.sweepSample)
        step(StepKind.Sweep, s"Before replacing: read ${records.map(_.answered.size).sum} stored record(s)",
          detail = Some(Json.obj("before" -> Json.Arr(records.map(r => Json.obj("kind" -> Json.str(r.kind), "answered" -> Json.num(r.answered.size.toDouble)))))),
          key = Some("sweep-before"))
        records
      case None => Vector.empty
    stepEffects.updateState(flow.copy(swept = swept, previous = instance.running)).thenTransitionTo(ChangeWorkflow.replaceStep.ref)
  }

  def replace: StepEffect = outside(ChangeWorkflow.replaceStep.ref) {
    val flow   = s
    val commit = flow.proven.get.commit
    val descriptor = Descriptors.compose(w.config, Target.Running, commit)
    val generation = Steps.applyOnce(w, descriptor)
    val version = Version(s"v-${commit.take(7)}", commit, descriptor.service.image, Descriptors.toJson(descriptor), now)
    step(StepKind.Deployment, s"Replacing the running application with ${commit.take(7)}", detail = Some(Json.obj("image" -> Json.str(descriptor.service.image), "generation" -> Json.num(generation.toDouble))), key = Some(s"replace-$commit"))
    stepEffects
      .updateState(flow.copy(generation = Some(generation), candidate = Some(version), replaced = true, waitingSince = Some(now), lastTried = Some(s"replacing with ${commit.take(7)}")))
      .thenTransitionTo(ChangeWorkflow.replaceWaitStep.ref)
  }

  def replaceWait: StepEffect = outside(ChangeWorkflow.replaceWaitStep.ref) {
    val flow = s
    Steps.rollout(w, w.config.application, flow.generation.getOrElse(0L), waited(flow), w.config.waitRollout) match
      case Steps.Rollout.Ready   => stepEffects.updateState(flow).thenTransitionTo(ChangeWorkflow.sweepAfterStep.ref)
      case Steps.Rollout.Waiting => stepEffects.updateState(flow).thenPause(w.pace.rollout, ChangeWorkflow.replaceWaitStep.ref)
      case Steps.Rollout.Refused(said) =>
        step(StepKind.Deployment, s"The new version did not become ready: $said", key = Some("replace-ready"))
        stepEffects
          .updateState(flow.copy(ending = Some(Outcome(Stage.Failed, s"the new version did not become ready; the platform said: $said", Stage.Replacing, flow.lastTried))))
          .thenTransitionTo(ChangeWorkflow.putBackStep.ref)
  }

  def sweepAfter: StepEffect = outside(ChangeWorkflow.sweepAfterStep.ref) {
    val flow   = s
    val after  = Sweep.after(flow.purpose.get, flow.swept, w.application)
    val failed = after.filter(_.failed.nonEmpty)
    if flow.swept.nonEmpty then
      step(StepKind.Sweep,
        if failed.isEmpty then s"After replacing: every record read before answers" else s"After replacing: ${failed.map(_.failed.size).sum} record(s) that answered before do not",
        detail = Some(Json.obj("after" -> Json.Arr(after.map(r => Json.obj("kind" -> Json.str(r.kind), "read" -> Json.str(r.read), "failed" -> Json.num(r.failed.size.toDouble)))))),
        key = Some("sweep-after"))
    if failed.isEmpty then
      val record = change.call(ChangeEntity.get).invoke()
      if record.cancel.isDefined then
        stepEffects
          .updateState(flow.copy(ending = Some(Outcome(Stage.Cancelled, s"cancelled by ${record.cancel.get.by}", Stage.Replacing, flow.lastTried))))
          .thenTransitionTo(ChangeWorkflow.putBackStep.ref)
      else stepEffects.updateState(flow).thenTransitionTo(ChangeWorkflow.finishStep.ref)
    else
      val what = failed.map(f => s"${f.failed.size} '${f.kind}' record(s) through '${f.read}'").mkString(", ")
      stepEffects
        .updateState(flow.copy(ending = Some(Outcome(Stage.Failed, s"the new version cannot read what the old one stored: $what", Stage.Replacing, flow.lastTried))))
        .thenTransitionTo(ChangeWorkflow.putBackStep.ref)
  }

  def putBack: StepEffect = outside(ChangeWorkflow.putBackStep.ref) {
    val flow = enter(Stage.PuttingBack)
    flow.previous match
      case Some(previous) =>
        val generation = Steps.applyOnce(w, Descriptors.fromJson(previous.descriptor))
        step(StepKind.PutBack, s"Putting back ${previous.id}", key = Some("put-back"))
        stepEffects.updateState(flow.copy(generation = Some(generation), waitingSince = Some(now))).thenTransitionTo(ChangeWorkflow.putBackWaitStep.ref)
      case None =>
        // Nothing ran before this change: stop the new version rather than leave it running.
        w.controlPlane.pause(w.config.application): Unit
        step(StepKind.PutBack, "Stopped the new version: there was no earlier one to put back", key = Some("put-back"))
        stepEffects.updateState(flow.copy(replaced = false)).thenTransitionTo(ChangeWorkflow.endStep.ref)
  }

  def putBackWait: StepEffect = outside(ChangeWorkflow.putBackWaitStep.ref) {
    val flow = s
    Steps.rollout(w, w.config.application, flow.generation.getOrElse(0L), waited(flow), w.config.waitRollout) match
      case Steps.Rollout.Waiting => stepEffects.updateState(flow).thenPause(w.pace.rollout, ChangeWorkflow.putBackWaitStep.ref)
      case other =>
        val said = other match
          case Steps.Rollout.Refused(m) => s" (the platform said: $m)"
          case _                        => ""
        step(StepKind.PutBack, s"${flow.previous.map(_.id).getOrElse("The previous version")} is running again$said", key = Some("put-back-ready"))
        stepEffects.updateState(flow.copy(replaced = false)).thenTransitionTo(ChangeWorkflow.endStep.ref)
  }

  // ── finishing ─────────────────────────────────────────────────────────────

  def finish: StepEffect = outside(ChangeWorkflow.finishStep.ref) {
    val flow = enter(Stage.Finishing)
    val status = w.controlPlane.service(w.config.application)
    val exposed =
      if status.exists(_.exposed) then status
      else Some(w.controlPlane.expose(w.config.application))
    exposed.flatMap(_.hostname).foreach { url =>
      client.forEventSourcedEntity(InstanceEntity.Id).call(InstanceEntity.recordAddress).invoke(RecordAddress(url, now)): Unit
    }
    val commit = flow.proven.get.commit
    Steps.moveMain(w, commit)
    val version = flow.candidate.get
    client.forEventSourcedEntity(InstanceEntity.Id).call(InstanceEntity.completeChange)
      .invoke(CompleteChange(flow.changeId, flow.purpose.get, version, flow.proven.get.run, w.config.provingEpoch, now)): Unit
    change.call(ChangeEntity.end).invoke(End(Outcome(Stage.Done, s"${version.id} is running", Stage.Finishing, flow.lastTried), now)): Unit
    stepEffects.updateState(flow.copy(status = ChangeFlow.Ended, stage = Stage.Done)).thenEnd
  }

  /** Every way a change ends other than done: the outcome is recorded once, and nothing further runs. */
  def end: StepEffect =
    val flow    = s
    val outcome = flow.ending.getOrElse(Outcome(Stage.Failed, "the change ended", flow.stage, flow.lastTried))
    try
      val task = client.forTask(flow.changeId).get()
      if !task.status.terminal then client.forTask(flow.changeId).cancel(outcome.reason): Unit
    catch case _: CommandError => ()
    val instance = client.forEventSourcedEntity(InstanceEntity.Id).call(InstanceEntity.get).invoke()
    // The running version is what the platform runs: the previous one unless a replacement stuck.
    val running = if flow.replaced then flow.candidate else instance.running
    client.forEventSourcedEntity(InstanceEntity.Id).call(InstanceEntity.abandonChange)
      .invoke(AbandonChange(flow.changeId, running, now)): Unit
    change.call(ChangeEntity.end).invoke(End(outcome, now)): Unit
    stepEffects.updateState(flow.copy(status = ChangeFlow.Ended, stage = outcome.result)).thenEnd

  /** A step that failed past its retries: the change ends, saying so, rather than stopping silently. */
  def fail: StepEffect =
    val flow = s
    val reason = s"an unexpected failure in the ${flow.stage} stage; the forge's log has the detail"
    if flow.replaced && flow.previous.isDefined then
      stepEffects.updateState(flow.copy(ending = Some(Outcome(Stage.Failed, reason, flow.stage, flow.lastTried)))).thenTransitionTo(ChangeWorkflow.putBackStep.ref)
    else
      stepEffects.updateState(flow.copy(ending = Some(Outcome(Stage.Failed, reason, flow.stage, flow.lastTried)))).thenTransitionTo(ChangeWorkflow.endStep.ref)

object ChangeWorkflow
    extends Workflow.Companion[ChangeWorkflow, ChangeFlow](
      componentId = ComponentId("change-workflow"),
      stateSerializer = Codecs.serializer[ChangeFlow]("change-flow")
    ):
  given Serializer[StartChange]          = Codecs.serializer[StartChange]("start-change")
  given Serializer[RequestTool]          = Codecs.serializer[RequestTool]("request-tool")
  given Serializer[ToolRequest]          = Codecs.serializer[ToolRequest]("tool-request")
  given Serializer[Option[ToolRequest]]  = Codecs.serializer[Option[ToolRequest]]("tool-request-option")
  given Serializer[String]               = Codecs.serializer[String]("string")

  def create(context: WorkflowContext) = new ChangeWorkflow(context)

  val prepareStep       = step("prepare")(_.prepare)
  val writingStep       = step("writing")(_.writing)
  val commitStep        = step("commit")(_.commit)
  val checkWaitStep     = step("check-wait")(_.checkWait)
  val deployProvingStep = step("deploy-proving")(_.deployProving)
  val provingWaitStep   = step("proving-wait")(_.provingWait)
  val proveRunStep      = step("prove-run")(_.proveRun)
  val sweepBeforeStep   = step("sweep-before")(_.sweepBefore)
  val replaceStep       = step("replace")(_.replace)
  val replaceWaitStep   = step("replace-wait")(_.replaceWait)
  val sweepAfterStep    = step("sweep-after")(_.sweepAfter)
  val putBackStep       = step("put-back")(_.putBack)
  val putBackWaitStep   = step("put-back-wait")(_.putBackWait)
  val finishStep        = step("finish")(_.finish)
  val endStep           = step("end")(_.end)
  val failStep          = step("fail")(_.fail)

  val start         = command("start")(_.start)
  val request       = command("request")(_.request)
  val requestStatus = query("request-status")(_.requestStatus)
  val flow          = query("flow")(_.flow)
  val ended         = query("ended")(_.ended)
