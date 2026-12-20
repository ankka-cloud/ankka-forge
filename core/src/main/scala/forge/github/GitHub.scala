package forge.github

/** The repository as the core sees it: one repository, read and written through the Git Data API. */
trait GitHub:
  def repository(): Option[Repository]
  def createRepository(): Repository

  def ref(branch: String): Option[String]
  def createRef(branch: String, sha: String): Unit
  /** Moves a branch to `sha`. Refused unless it is a fast-forward, so a moved branch is never lost. */
  def updateRef(branch: String, sha: String): Unit

  def commit(sha: String): Commit
  def tree(sha: String): Vector[TreeEntry]
  /** A tree on `base` with these paths written (`Some`) or deleted (`None`). */
  def createTree(base: String, changes: Map[String, Option[Array[Byte]]]): String
  def createCommit(message: String, tree: String, parents: Vector[String]): String
  def file(path: String, ref: String): Option[Array[Byte]]

  def runs(headSha: String): Vector[Run]
  def jobs(runId: Long): Vector[Job]
  def jobLog(jobId: Long): String

final case class Repository(owner: String, name: String, url: String, defaultBranch: String)
final case class Commit(sha: String, tree: String, message: String, parents: Vector[String])
final case class TreeEntry(path: String, sha: String, kind: String)
final case class Run(id: Long, name: String, status: String, conclusion: Option[String], url: String):
  def completed: Boolean = status == "completed"
final case class Job(id: Long, name: String, conclusion: Option[String], url: String)

/**
 * A request GitHub refused or could not answer. `kind` decides what a step does with it: retry
 * (`unavailable`), give up naming the reason (`refused`, `rate-limited`), or treat it as an answer
 * (`not-found`, `conflict`). The message never contains the token.
 */
final case class GitHubFailure(kind: String, status: Int, message: String)
    extends RuntimeException(s"GitHub: $message"):
  override def fillInStackTrace(): Throwable = this

object GitHubFailure:
  val NotFound    = "not-found"
  val Conflict    = "conflict"
  val Refused     = "refused"
  val RateLimited = "rate-limited"
  val Unavailable = "unavailable"
