package forge.agents

import com.github.plokhotnyuk.jsoniter_scala.core.JsonValueCodec
import ankka.agent.FunctionTool
import ankka.agent.autonomous.*
import ankka.core.*
import ankka.sdk.ComponentClient
import forge.Wiring
import forge.application.*
import forge.domain.{Difference, Purpose}
import forge.github.CheckOutput
import forge.template.Template

import java.nio.charset.StandardCharsets.UTF_8
import java.security.MessageDigest

/** How the Builder ends a task: the change it built and what it did. */
final case class BuildResult(changeId: String, summary: String)

object BuildResult:
  given JsonValueCodec[BuildResult] = Codecs.make
  given JsonSchema[BuildResult]     = JsonSchema.derived

object BuilderTasks:
  /**
   * One task per change, its id the change's. The task is accepted as complete only when the
   * branch's head is the commit that was last proven and it passed: the agent cannot finish early.
   */
  val build: TaskType[BuildResult] = Task
    .named("build-change")
    .describedAs("Make the application match the proposed purpose, so that every acceptance check passes")
    .resultConformsTo[BuildResult]
    .rule("proven") { result =>
      val changeId = AutonomousAgent.currentTask.getOrElse(result.changeId)
      val flow = Wiring.current.client().forWorkflow(EntityId(changeId)).call(ChangeWorkflow.flow).invoke()
      (flow.checked, flow.proven) match
        case (Some(c), Some(p)) if p.passed && p.commit == c.commit => TaskRule.Accepted
        case (_, Some(p)) if !p.passed => TaskRule.Rejected("the last proving failed; fix what failed, check, and prove again")
        case (Some(c), Some(p)) if p.commit != c.commit =>
          TaskRule.Rejected(s"commit ${c.commit.take(7)} was checked after the last proving; prove it before completing")
        case _ => TaskRule.Rejected("nothing has been proven yet: check, then prove, then complete")
    }

/**
 * Writes the application (contracts/agent-tools.md, "Builder"). An autonomous agent, so the
 * platform restarts it and never repeats a model call it recorded; its tools run at least once,
 * which is why `check` and `prove` only ask the change's workflow, by key, and wait.
 */
final class Builder(context: AutonomousAgentContext) extends AutonomousAgent(context):

  private def client: ComponentClient = context.componentClient
  private def w: Wiring = Wiring.current
  private def changeId: String =
    AutonomousAgent.currentTask.getOrElse(throw IllegalStateException("a Builder tool ran outside a task"))

  override def tools: Seq[FunctionTool] = Seq(
    FunctionTool
      .named("list_files")
      .describedAs("Lists the files of the change's branch under a directory, with your staged edits applied. Use \"\" for the whole repository.")
      .param[String]("path", "A directory, such as src or tests, or \"\" for everything.")
      .handle(path => BuilderTools.listFiles(w, client, changeId, path)),
    FunctionTool
      .named("read_file")
      .describedAs("Reads one file of the change's branch, your staged edit first if there is one.")
      .param[String]("path", "The file's path, such as src/lib.rs.")
      .handle(path => BuilderTools.readFile(w, client, changeId, path)),
    FunctionTool
      .named("write_file")
      .describedAs("Stages a file's whole new content. Only paths under src/ and tests/ are yours, and src/main.rs is not. Nothing reaches the repository until check.")
      .param[String]("path", "The file's path, under src/ or tests/.")
      .param[String]("content", "The whole content of the file.")
      .handle((path, content) => BuilderTools.stage(client, changeId, path, Some(content))),
    FunctionTool
      .named("delete_file")
      .describedAs("Stages the deletion of a file under src/ or tests/.")
      .param[String]("path", "The file's path.")
      .handle(path => BuilderTools.stage(client, changeId, path, None)),
    FunctionTool
      .named("read_guidance")
      .describedAs("Reads a page of the ankka platform's reference documentation. With \"\", lists the pages.")
      .param[String]("page", "A page from the listing, such as build/views.md, or \"\".")
      .handle(page => if page.trim.isEmpty then Guidance.listing else Guidance.page(page).merge),
    FunctionTool
      .named("check")
      .describedAs(
        "Records your staged edits as one commit with this message, waits for the repository's checks " +
          "(compile, lint and tests) and returns 'passed' or what failed. Takes minutes."
      )
      .param[String]("message", "The commit message: what this edit does, in one line.")
      .handle(message => BuilderTools.check(w, client, changeId, message)),
    FunctionTool
      .named("prove")
      .describedAs(
        "Deploys the last checked commit to the proving copy and runs every acceptance check of the proposed " +
          "purpose against it. Returns 'passed', or each failure with what was expected and what was received. Takes minutes."
      )
      .handle(() => BuilderTools.prove(w, client, changeId))
  )

object Builder extends AutonomousAgent.Companion[Builder](ComponentId("builder")):
  def create(context: AutonomousAgentContext) = new Builder(context)

  def definition: AutonomousAgentDefinition =
    define
      .describedAs("Writes the application, a TypeScript ankka service, to match a proposed purpose")
      .instructions(BuilderBrief.system)
      .model(Wiring.current.models.builder)
      .capability(TaskAcceptance.of(BuilderTasks.build).maxIterationsPerTask(BuilderBrief.MaxIterations))

/** What the Builder's tools do. Each one is safe to run twice. */
object BuilderTools:
  private val log = org.slf4j.LoggerFactory.getLogger("forge.builder")

  private def workspace(client: ComponentClient, changeId: String) =
    client.forEventSourcedEntity(EntityId(changeId)).call(WorkspaceEntity.get).invoke()

  private def flow(client: ComponentClient, changeId: String) =
    client.forWorkflow(EntityId(changeId)).call(ChangeWorkflow.flow).invoke()

  private def head(w: Wiring, branch: String): String =
    w.github.ref(branch).getOrElse(throw IllegalStateException(s"the branch $branch is missing"))

  def listFiles(w: Wiring, client: ComponentClient, changeId: String, path: String): String =
    val f      = flow(client, changeId)
    val prefix = Template.normalise(path).stripSuffix("/")
    val tree   = w.github.tree(w.github.commit(head(w, f.branch)).tree).filter(_.kind == "blob").map(_.path).toSet
    val staged = workspace(client, changeId).staged
    val all    = (tree ++ staged.collect { case (p, Some(_)) => p }) -- staged.collect { case (p, None) => p }
    val under  = all.filter(p => prefix.isEmpty || p == prefix || p.startsWith(prefix + "/")).toVector.sorted
    val shown = under.map { p =>
      val mark = if staged.contains(p) then " (staged)" else if !Template.isAgentPath(p) then " (the forge's; read only)" else ""
      p + mark
    }
    if shown.isEmpty then s"no files under '$path'" else shown.mkString("\n")

  def readFile(w: Wiring, client: ComponentClient, changeId: String, path: String): String =
    val clean = Template.normalise(path)
    workspace(client, changeId).staged.get(clean) match
      case Some(Some(content)) => content
      case Some(None)          => s"'$clean' is staged for deletion"
      case None =>
        val f = flow(client, changeId)
        w.github.file(clean, head(w, f.branch)) match
          case Some(bytes) => CheckOutput.scrub(String(bytes, UTF_8), w.config.secrets)
          case None        => s"there is no file '$clean'"

  def stage(client: ComponentClient, changeId: String, path: String, content: Option[String]): String =
    try
      client.forEventSourcedEntity(EntityId(changeId)).call(WorkspaceEntity.stage).invoke(StageFile(path, content)): Unit
      content.fold(s"staged the deletion of '$path'")(c => s"staged '$path' (${c.length} characters)")
    catch case e: CommandError => s"refused: ${e.getMessage}"

  /**
   * Asks the workflow by key, then waits for the answer, reading its query every two seconds. A
   * request the workflow no longer holds is asked for again: a step that was running when it was
   * accepted may have written the state it started with over it, and asking by key is harmless.
   */
  private def ask(client: ComponentClient, changeId: String, key: String, kind: String, message: Option[String]): String =
    val wf = client.forWorkflow(EntityId(changeId))
    log.info(s"$changeId: $kind requested ($key)")
    def request() = wf.call(ChangeWorkflow.request).invoke(RequestTool(key, kind, message))
    var r = request()
    while r.status != ToolRequest.Done do
      Thread.sleep(Wiring.current.pace.toolPoll.toMillis)
      r = wf.call(ChangeWorkflow.requestStatus).invoke(key).getOrElse(request())
    log.info(s"$changeId: $kind answered (${if r.passed then "passed" else "not passed"})")
    r.text

  /**
   * Keyed by what is staged. A `check` run again after a restart finds nothing staged (the first run
   * committed it) and re-attaches to the last check with the same message, so it waits for the same
   * run rather than asking for another.
   */
  def check(w: Wiring, client: ComponentClient, changeId: String, message: String): String =
    val ws = workspace(client, changeId)
    val key =
      if ws.staged.isEmpty then
        flow(client, changeId).requests.reverse
          .find(r => r.kind == ToolRequest.Check && r.message.contains(message) && r.commit.isDefined)
          .map(_.key)
          .getOrElse("check-" + sha(s"empty\n$message"))
      else "check-" + sha(ws.staged.toVector.sortBy(_._1).map((p, c) => s"$p\u0000${c.getOrElse("\u0001deleted")}").mkString("\u0000") + s"\n$message")
    ask(client, changeId, key, ToolRequest.Check, Some(message))

  def prove(w: Wiring, client: ComponentClient, changeId: String): String =
    val commit = flow(client, changeId).checked.map(_.commit).getOrElse("none")
    ask(client, changeId, s"prove-$commit", ToolRequest.Prove, None)

  private def sha(text: String): String =
    MessageDigest.getInstance("SHA-256").digest(text.getBytes(UTF_8)).take(8).map("%02x".format(_)).mkString

/** The Builder's instructions: the platform's guidance, and what the forge adds to it. */
object BuilderBrief:
  val MaxIterations = 200

  private def resource(name: String): String =
    Option(getClass.getClassLoader.getResourceAsStream(name)).map { in =>
      try String(in.readAllBytes(), UTF_8)
      finally in.close()
    }.getOrElse("")

  lazy val system: String =
    resource("instructions/builder.md") + "\n\n# The platform's guidance\n\n" + Guidance.skills

  /** One task's instructions: the request, the proposal and the purpose as it stands. */
  def instructions(changeId: String, request: String, before: Option[Purpose], purpose: Purpose, difference: Difference): String =
    val d = difference
    s"""Change id: $changeId (put it in your result's changeId).
       |
       |The builder asked for:
       |
       |> ${request.replace("\n", "\n> ")}
       |
       |${before.fold("The application does not exist yet: this is its first version. The repository holds the forge's template and nothing else of yours.")(b => s"The application's current purpose is revision ${b.revision}. Its source is on the branch; amend it, do not start again.")}
       |
       |What changes: operations added ${d.operations.added.mkString(", ").ifEmpty("none")}; altered ${d.operations.altered.mkString(", ").ifEmpty("none")}; removed ${d.operations.removed.mkString(", ").ifEmpty("none")}.
       |Checks new ${d.checks.`new`.mkString(", ").ifEmpty("none")}; altered ${d.checks.altered.mkString(", ").ifEmpty("none")}; removed ${d.checks.removed.mkString(", ").ifEmpty("none")}; unchanged ${d.checks.unchanged.mkString(", ").ifEmpty("none")}.
       |
       |The purpose the application must meet, with its acceptance checks, is below. It is also in PURPOSE.md on the branch.
       |
       |${Purpose.render(purpose)}
       |""".stripMargin

  extension (s: String) private def ifEmpty(other: String): String = if s.isEmpty then other else s
