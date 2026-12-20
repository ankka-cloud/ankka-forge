package forge.application

import ankka.agent.Json
import ankka.agent.{forSessionMemory, SessionMemoryEntity}
import ankka.core.SessionId
import ankka.controlplane.api.{ServiceDescriptor, ServiceLifecycle}
import ankka.sdk.ComponentClient
import forge.Wiring
import forge.domain.{Purpose, Usage}
import forge.github.GitHubFailure
import forge.platform.ControlPlaneClient
import forge.proving.CheckRun
import forge.template.Template

import java.nio.charset.StandardCharsets.UTF_8
import scala.concurrent.duration.FiniteDuration

/**
 * The change workflow's outside effects, each asking before it acts so that a step run again after
 * a restart finds the effect there and does not repeat it (data-model.md, "What happens once").
 */
object Steps:

  /** Create the repository if absent. */
  def ensureRepository(w: Wiring): RepositoryInfo =
    val repo = w.github.repository().getOrElse {
      try w.github.createRepository()
      catch
        // Created by an earlier attempt whose answer was lost.
        case GitHubFailure(GitHubFailure.Conflict, _, _) =>
          w.github.repository().getOrElse(throw GitHubFailure(GitHubFailure.Unavailable, 0, "the repository is not there yet"))
    }
    RepositoryInfo(repo.owner, repo.name, repo.url)

  private val TemplateMarker = "forge/Cargo.toml"

  /** Write the template as the first commit on `main`, if `main` does not have it. Returns `main`'s head. */
  def ensureTemplate(w: Wiring): String =
    val head = w.github.ref("main").getOrElse(throw GitHubFailure(GitHubFailure.Unavailable, 0, "the repository has no main branch yet"))
    val commit = w.github.commit(head)
    if w.github.tree(commit.tree).exists(_.path == TemplateMarker) then head
    else
      val files = w.template.files.map(f => f.path -> Some(w.template.content(f.path))).toMap
      val tree  = w.github.createTree(commit.tree, files)
      val sha   = w.github.createCommit("The forge's template\n\nForge-Template: 2", tree, Vector(head))
      try w.github.updateRef("main", sha)
      catch case GitHubFailure(GitHubFailure.Conflict, _, _) => throw GitHubFailure(GitHubFailure.Unavailable, 0, "main moved while the template was written")
      sha

  def ensureBranch(w: Wiring, branch: String, from: String): String =
    w.github.ref(branch).getOrElse {
      try
        w.github.createRef(branch, from)
        from
      catch
        case GitHubFailure(GitHubFailure.Conflict, _, _) =>
          w.github.ref(branch).getOrElse(throw GitHubFailure(GitHubFailure.Unavailable, 0, s"$branch is not there yet"))
    }

  /** The proposed purpose, as `PURPOSE.md`, as the first commit on the change's branch. */
  def ensurePurpose(w: Wiring, branch: String, head: String, purpose: Purpose, changeId: String): String =
    val trailer = s"Forge-Purpose: $changeId"
    val commit  = w.github.commit(head)
    if commit.message.contains(trailer) then head
    else
      val tree = w.github.createTree(commit.tree, Map(Template.PurposePath -> Some(Purpose.render(purpose).getBytes(UTF_8))))
      val sha  = w.github.createCommit(s"Purpose, revision ${purpose.revision}\n\n$trailer", tree, Vector(head))
      moveBranch(w, branch, sha, trailer)

  /**
   * The staged edits as one commit with the agent's message and `trailer`. If the branch's head
   * already carries the trailer, the commit was made by an earlier attempt and is reused. `None`
   * when nothing is staged and nothing was committed.
   */
  def commitStaged(w: Wiring, branch: String, staged: Map[String, Option[String]], message: String, trailer: String): Option[String] =
    val head   = w.github.ref(branch).getOrElse(throw GitHubFailure(GitHubFailure.Unavailable, 0, s"$branch is missing"))
    val commit = w.github.commit(head)
    if commit.message.contains(trailer) then Some(head)
    else if staged.isEmpty then None
    else
      val tree = w.github.createTree(commit.tree, staged.view.mapValues(_.map(_.getBytes(UTF_8))).toMap)
      val sha  = w.github.createCommit(s"${message.trim}\n\n$trailer", tree, Vector(head))
      Some(moveBranch(w, branch, sha, trailer))

  private def moveBranch(w: Wiring, branch: String, sha: String, trailer: String): String =
    try
      w.github.updateRef(branch, sha)
      sha
    catch
      case GitHubFailure(GitHubFailure.Conflict, _, _) =>
        val now = w.github.ref(branch).getOrElse("")
        if now.nonEmpty && w.github.commit(now).message.contains(trailer) then now
        else throw GitHubFailure(GitHubFailure.Unavailable, 0, s"$branch moved while a commit was made")

  def moveMain(w: Wiring, commit: String): Unit =
    if !w.github.ref("main").contains(commit) then w.github.updateRef("main", commit)

  /** Applies a descriptor unless the service already runs its image; returns the generation to wait for. */
  def applyOnce(w: Wiring, descriptor: ServiceDescriptor): Long =
    w.controlPlane.service(descriptor.name) match
      case Some(status) if status.image == descriptor.service.image && !status.paused => status.generation
      case _ => w.controlPlane.apply(descriptor).generation

  enum Rollout:
    case Ready
    case Waiting
    case Refused(said: String)

  /** One reading of a rollout: ready at the generation, still going, or not going to be ready. */
  def rollout(w: Wiring, name: String, generation: Long, waited: FiniteDuration, max: FiniteDuration): Rollout =
    w.controlPlane.service(name) match
      case Some(status) if ControlPlaneClient.readyAt(status, generation) => Rollout.Ready
      case Some(status) if status.generation >= generation && status.lifecycle == ServiceLifecycle.Failed =>
        Rollout.Refused(status.detail.getOrElse("the rollout failed"))
      case Some(status) if waited > max =>
        Rollout.Refused(s"not ready within ${max.toMinutes} minutes (${status.lifecycle}${status.detail.map(d => s": $d").getOrElse("")})")
      case None if waited > max => Rollout.Refused("the service was not found")
      case _                    => Rollout.Waiting

  /**
   * What the Builder has spent on this change: the running total of its task's session. Read from
   * the session's record, never by asking the agent instance, which may be inside a tool waiting on
   * the very workflow that is asking.
   */
  def builderUsage(client: ComponentClient, changeId: String): Usage =
    try
      val u = client.forSessionMemory(SessionId(s"task:$changeId")).call(SessionMemoryEntity.history).invoke().usage
      Usage(u.inputTokens.toLong, u.outputTokens.toLong, u.cacheReadTokens.toLong, u.cacheWriteTokens.toLong)
    catch case _: Exception => Usage()

  def checkJson(c: CheckRun): Json =
    Json.obj(
      "check"  -> Json.str(c.checkId),
      "passed" -> Json.bool(c.passed),
      "steps" -> Json.Arr(c.steps.map { s =>
        Json.obj(
          "step"     -> Json.num(s.step.toDouble),
          "request"  -> Json.str(s.request),
          "expected" -> Json.str(s.expected),
          "received" -> Json.str(s.received),
          "passed"   -> Json.bool(s.passed),
          "tries"    -> Json.num(s.tries.toDouble),
          "reason"   -> s.reason.map(Json.str).getOrElse(Json.Null)
        )
      })
    )
