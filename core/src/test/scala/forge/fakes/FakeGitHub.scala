package forge.fakes

import forge.github.*
import forge.template.Template

import java.nio.charset.StandardCharsets.UTF_8
import java.util.concurrent.atomic.AtomicLong
import scala.collection.mutable

/**
 * A repository in memory, with the Git Data API's semantics the core relies on: trees on a base, a
 * fast-forward-only ref update, and a check run per commit whose outcome the test decides. Every
 * write is recorded, so a test can count what happened.
 */
final class FakeGitHub extends GitHub:

  final case class FakeCommit(sha: String, tree: Map[String, Array[Byte]], message: String, parents: Vector[String])

  private val commits = mutable.Map.empty[String, FakeCommit]
  private val refs    = mutable.Map.empty[String, String]
  private val runIds  = AtomicLong(1000)
  private var repo: Option[Repository] = None

  /** Every write: "create-repository", "create-commit <message>", "update-ref <branch>", "create-ref <branch>". */
  val writes: mutable.Buffer[String] = mutable.ArrayBuffer.empty

  /** The check run's outcome for a commit: `None` to keep it running. The default passes. */
  @volatile var ciOutcome: FakeCommit => Option[(String, String)] = _ => Some("success" -> "")

  @volatile var unavailable: Boolean = false
  /** Branches whose ref cannot be moved until released: a test's way of holding a change. */
  @volatile var refsHeld: Set[String] = Set.empty

  private def guard(): Unit =
    if unavailable then throw GitHubFailure(GitHubFailure.Unavailable, 503, "GitHub is down (in the test)")

  private def sha(seed: String): String =
    java.security.MessageDigest.getInstance("SHA-1").digest(seed.getBytes(UTF_8)).map("%02x".format(_)).mkString

  def repository(): Option[Repository] = synchronized { guard(); repo }

  def createRepository(): Repository = synchronized {
    guard()
    if repo.isDefined then throw GitHubFailure(GitHubFailure.Conflict, 422, "name already exists on this account")
    writes += "create-repository"
    val readme = FakeCommit(sha("initial"), Map("README.md" -> "# application\n".getBytes(UTF_8)), "Initial commit", Vector.empty)
    commits(readme.sha) = readme
    refs("main") = readme.sha
    val r = Repository("forge-test", "application", "https://github.com/forge-test/application", "main")
    repo = Some(r)
    r
  }

  def ref(branch: String): Option[String] = synchronized { guard(); refs.get(branch) }

  def createRef(branch: String, at: String): Unit = synchronized {
    guard()
    if refs.contains(branch) then throw GitHubFailure(GitHubFailure.Conflict, 422, "Reference already exists")
    writes += s"create-ref $branch"
    refs(branch) = at
  }

  def updateRef(branch: String, to: String): Unit = synchronized {
    guard()
    if refsHeld.contains(branch) then throw GitHubFailure(GitHubFailure.Unavailable, 503, "held by the test")
    val current = refs.getOrElse(branch, throw GitHubFailure(GitHubFailure.NotFound, 404, "Not Found"))
    if !ancestors(to).contains(current) then throw GitHubFailure(GitHubFailure.Conflict, 422, "Update is not a fast forward")
    writes += s"update-ref $branch"
    refs(branch) = to
  }

  private def ancestors(of: String): Set[String] =
    commits.get(of).fold(Set.empty[String])(c => c.parents.toSet.flatMap(ancestors) + of)

  def commit(at: String): Commit = synchronized {
    guard()
    val c = commits.getOrElse(at, throw GitHubFailure(GitHubFailure.NotFound, 404, "Not Found"))
    Commit(c.sha, s"tree-${c.sha}", c.message, c.parents)
  }

  private def treeOf(id: String): Map[String, Array[Byte]] =
    if id.startsWith("tree-") then commits(id.drop(5)).tree else pendingTrees(id)

  private val pendingTrees = mutable.Map.empty[String, Map[String, Array[Byte]]]

  def tree(id: String): Vector[TreeEntry] = synchronized {
    guard()
    treeOf(id).toVector.sortBy(_._1).map((p, b) => TreeEntry(p, Template.blobSha(b), "blob"))
  }

  def createTree(base: String, changes: Map[String, Option[Array[Byte]]]): String = synchronized {
    guard()
    val next = changes.foldLeft(treeOf(base)) {
      case (t, (p, Some(b))) => t.updated(p, b)
      case (t, (p, None))    => t - p
    }
    val id = s"pending-${sha(next.toVector.sortBy(_._1).map((p, b) => p + Template.blobSha(b)).mkString)}"
    pendingTrees(id) = next
    id
  }

  def createCommit(message: String, treeId: String, parents: Vector[String]): String = synchronized {
    guard()
    val tree = treeOf(treeId)
    val c    = FakeCommit(sha(s"$message$treeId${parents.mkString}${System.nanoTime()}"), tree, message, parents)
    writes += s"create-commit ${message.linesIterator.next()}"
    commits(c.sha) = c
    c.sha
  }

  def file(path: String, at: String): Option[Array[Byte]] = synchronized {
    guard()
    commits.get(at).flatMap(_.tree.get(path))
  }

  private val runs = mutable.Map.empty[String, Run]

  def runs(headSha: String): Vector[Run] = synchronized {
    guard()
    commits.get(headSha) match
      case None => Vector.empty
      case Some(c) =>
        val existing = runs.getOrElseUpdate(headSha, Run(runIds.incrementAndGet(), "ci", "in_progress", None, s"https://github.com/runs/$headSha"))
        val updated = ciOutcome(c) match
          case Some((conclusion, log)) =>
            logs(existing.id) = log
            existing.copy(status = "completed", conclusion = Some(conclusion))
          case None => existing
        runs(headSha) = updated
        Vector(updated)
  }

  private val logs = mutable.Map.empty[Long, String]

  def jobs(runId: Long): Vector[Job] = synchronized {
    val run = runs.values.find(_.id == runId)
    Vector(Job(runId, "test", run.flatMap(_.conclusion), s"https://github.com/jobs/$runId"))
  }

  def jobLog(jobId: Long): String = synchronized(logs.getOrElse(jobId, ""))

  // ── for assertions ──────────────────────────────────────────────────────

  /** The messages of a branch's history, newest first. */
  def history(branch: String): Vector[String] = synchronized {
    def walk(at: Option[String]): Vector[String] = at.flatMap(commits.get) match
      case None    => Vector.empty
      case Some(c) => c.message +: walk(c.parents.headOption)
    walk(refs.get(branch))
  }

  def head(branch: String): Option[FakeCommit] = synchronized(refs.get(branch).flatMap(commits.get))
  def text(branch: String, path: String): Option[String] = head(branch).flatMap(_.tree.get(path)).map(String(_, UTF_8))
  def count(prefix: String): Int = synchronized(writes.count(_.startsWith(prefix)))
