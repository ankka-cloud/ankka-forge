package forge.github

import ankka.agent.Json
import forge.GitHubConfig

import java.net.URI
import java.net.http.{HttpClient, HttpRequest, HttpResponse}
import java.time.Duration
import java.util.Base64

/**
 * GitHub over its REST API with one token (research.md R9). The token goes in the header and
 * nowhere else; a failure carries GitHub's message, not the request.
 */
final class GitHubClient(config: GitHubConfig, http: HttpClient = GitHubClient.defaultHttp) extends GitHub:

  private val repo = s"/repos/${config.owner}/${config.repository}"

  private def request(method: String, path: String, body: Option[Json] = None): HttpResponse[String] =
    val builder = HttpRequest
      .newBuilder(URI.create(s"${config.api.stripSuffix("/")}$path"))
      .timeout(Duration.ofSeconds(30))
      .header("Authorization", s"Bearer ${config.token}")
      .header("Accept", "application/vnd.github+json")
      .header("X-GitHub-Api-Version", "2022-11-28")
      .header("User-Agent", "ankka-forge")
    val withBody = body match
      case Some(json) =>
        builder.header("Content-Type", "application/json").method(method, HttpRequest.BodyPublishers.ofString(json.render))
      case None => builder.method(method, HttpRequest.BodyPublishers.noBody())
    try http.send(withBody.build(), HttpResponse.BodyHandlers.ofString())
    catch
      case failure: java.io.IOException =>
        throw GitHubFailure(GitHubFailure.Unavailable, 0, s"could not reach GitHub (${failure.getClass.getSimpleName})")

  private def json(method: String, path: String, body: Option[Json] = None): Json =
    val response = request(method, path, body)
    if response.statusCode() / 100 == 2 then
      if response.body().isBlank then Json.Null else Json.parse(response.body()).getOrElse(Json.Null)
    else throw failure(response)

  private def failure(response: HttpResponse[String]): GitHubFailure =
    val message = Json.parse(response.body()).toOption.flatMap(_("message")).flatMap(_.asString)
      .getOrElse(response.body().take(200))
    val remaining = response.headers().firstValue("x-ratelimit-remaining").orElse("")
    response.statusCode() match
      case 404                                   => GitHubFailure(GitHubFailure.NotFound, 404, message)
      case 409 | 422                             => GitHubFailure(GitHubFailure.Conflict, response.statusCode(), message)
      case 403 | 429 if remaining == "0" || message.toLowerCase.contains("rate limit") =>
        GitHubFailure(GitHubFailure.RateLimited, response.statusCode(), message)
      case 401 | 403                             => GitHubFailure(GitHubFailure.Refused, response.statusCode(), message)
      case s if s >= 500                         => GitHubFailure(GitHubFailure.Unavailable, s, message)
      case s                                     => GitHubFailure(GitHubFailure.Refused, s, message)

  private def str(j: Json, field: String): String = j(field).flatMap(_.asString).getOrElse("")
  private def num(j: Json, field: String): Long   = j(field).flatMap(_.asDouble).map(_.toLong).getOrElse(0L)

  private def toRepository(j: Json): Repository =
    Repository(
      j("owner").map(str(_, "login")).getOrElse(config.owner),
      str(j, "name"),
      str(j, "html_url"),
      Option(str(j, "default_branch")).filter(_.nonEmpty).getOrElse("main")
    )

  def repository(): Option[Repository] =
    try Some(toRepository(json("GET", repo)))
    catch case GitHubFailure(GitHubFailure.NotFound, _, _) => None

  /**
   * Creates the private repository with one initial commit on `main`: the Git Data API cannot write
   * to an empty repository, so GitHub writes a README first and the template's commit follows it.
   */
  def createRepository(): Repository =
    val login = str(json("GET", "/user"), "login")
    val path  = if login.equalsIgnoreCase(config.owner) then "/user/repos" else s"/orgs/${config.owner}/repos"
    toRepository(
      json(
        "POST",
        path,
        Some(
          Json.obj(
            "name"           -> Json.str(config.repository),
            "private"        -> Json.bool(true),
            "auto_init"      -> Json.bool(true),
            "description"    -> Json.str("Written and deployed by an ankka-forge instance"),
            "has_issues"     -> Json.bool(false),
            "has_wiki"       -> Json.bool(false),
            "has_projects"   -> Json.bool(false)
          )
        )
      )
    )

  def ref(branch: String): Option[String] =
    try json("GET", s"$repo/git/ref/heads/$branch")("object").map(str(_, "sha")).filter(_.nonEmpty)
    catch
      case GitHubFailure(GitHubFailure.NotFound, _, _) => None
      // An empty repository answers 409 to every ref.
      case GitHubFailure(GitHubFailure.Conflict, 409, _) => None

  def createRef(branch: String, sha: String): Unit =
    json("POST", s"$repo/git/refs", Some(Json.obj("ref" -> Json.str(s"refs/heads/$branch"), "sha" -> Json.str(sha)))): Unit

  def updateRef(branch: String, sha: String): Unit =
    json("PATCH", s"$repo/git/refs/heads/$branch", Some(Json.obj("sha" -> Json.str(sha), "force" -> Json.bool(false)))): Unit

  def commit(sha: String): Commit =
    val j = json("GET", s"$repo/git/commits/$sha")
    Commit(
      str(j, "sha"),
      j("tree").map(str(_, "sha")).getOrElse(""),
      str(j, "message"),
      j("parents").flatMap(_.asArray).getOrElse(Vector.empty).map(str(_, "sha"))
    )

  def tree(sha: String): Vector[TreeEntry] =
    json("GET", s"$repo/git/trees/$sha?recursive=1")("tree").flatMap(_.asArray).getOrElse(Vector.empty)
      .map(e => TreeEntry(str(e, "path"), str(e, "sha"), str(e, "type")))

  def createTree(base: String, changes: Map[String, Option[Array[Byte]]]): String =
    val entries = changes.toVector.sortBy(_._1).map {
      case (path, Some(bytes)) =>
        val blob = json(
          "POST",
          s"$repo/git/blobs",
          Some(Json.obj("content" -> Json.str(Base64.getEncoder.encodeToString(bytes)), "encoding" -> Json.str("base64")))
        )
        Json.obj("path" -> Json.str(path), "mode" -> Json.str("100644"), "type" -> Json.str("blob"), "sha" -> Json.str(str(blob, "sha")))
      case (path, None) =>
        Json.obj("path" -> Json.str(path), "mode" -> Json.str("100644"), "type" -> Json.str("blob"), "sha" -> Json.Null)
    }
    str(json("POST", s"$repo/git/trees", Some(Json.obj("base_tree" -> Json.str(base), "tree" -> Json.Arr(entries)))), "sha")

  def createCommit(message: String, tree: String, parents: Vector[String]): String =
    str(
      json(
        "POST",
        s"$repo/git/commits",
        Some(Json.obj("message" -> Json.str(message), "tree" -> Json.str(tree), "parents" -> Json.Arr(parents.map(Json.str))))
      ),
      "sha"
    )

  def file(path: String, ref: String): Option[Array[Byte]] =
    try
      val j = json("GET", s"$repo/contents/$path?ref=$ref")
      j("content").flatMap(_.asString).map(c => Base64.getMimeDecoder.decode(c))
    catch case GitHubFailure(GitHubFailure.NotFound, _, _) => None

  def runs(headSha: String): Vector[Run] =
    json("GET", s"$repo/actions/runs?head_sha=$headSha&per_page=20")("workflow_runs").flatMap(_.asArray)
      .getOrElse(Vector.empty)
      .map(r =>
        Run(num(r, "id"), str(r, "name"), str(r, "status"), r("conclusion").flatMap(_.asString), str(r, "html_url"))
      )

  def jobs(runId: Long): Vector[Job] =
    json("GET", s"$repo/actions/runs/$runId/jobs?per_page=50")("jobs").flatMap(_.asArray).getOrElse(Vector.empty)
      .map(j => Job(num(j, "id"), str(j, "name"), j("conclusion").flatMap(_.asString), str(j, "html_url")))

  /**
   * A job's log. GitHub answers with a redirect to a short-lived signed URL; that one is fetched
   * without the token, so the token never leaves for another host.
   */
  def jobLog(jobId: Long): String =
    val response = request("GET", s"$repo/actions/jobs/$jobId/logs")
    if response.statusCode() / 100 == 2 then response.body()
    else if response.statusCode() / 100 == 3 then
      val location = response.headers().firstValue("location").orElseThrow(() => failure(response))
      try
        val signed = http.send(
          HttpRequest.newBuilder(URI.create(location)).timeout(Duration.ofSeconds(60)).GET().build(),
          HttpResponse.BodyHandlers.ofString()
        )
        if signed.statusCode() / 100 == 2 then signed.body()
        else throw GitHubFailure(GitHubFailure.Unavailable, signed.statusCode(), "the job's log could not be fetched")
      catch
        case _: java.io.IOException =>
          throw GitHubFailure(GitHubFailure.Unavailable, 0, "the job's log could not be fetched")
    else throw failure(response)

object GitHubClient:
  /** Never follows a redirect on its own: see `jobLog`. */
  val defaultHttp: HttpClient =
    HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).connectTimeout(Duration.ofSeconds(10)).build()
