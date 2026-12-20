package forge.proving

import ankka.agent.Json
import forge.domain.{Check, CheckStep, Difference, Purpose, RecordKind}
import forge.github.GitHub
import forge.template.Template

/** One route a version offers, as its `/_forge/spec` says. */
final case class Route(method: String, path: String, streaming: Boolean, changes: Boolean)

final case class VersionSpec(template: String, sdk: String, routes: Vector[Route], consumes: Vector[String], produces: Vector[String])

object VersionSpec:
  /** Reads `/_forge/spec` from a deployment, as the core. */
  def read(calls: ApplicationCalls, to: Deployment): Either[String, VersionSpec] =
    val response =
      try calls.call(to, CallAs.Core, "GET", "/_forge/spec")
      catch case failure: AppUnavailable => return Left(failure.getMessage)
    if response.status != 200 then Left(s"/_forge/spec answered ${response.status}: ${response.body.take(300)}")
    else
      response.json.toRight("/_forge/spec did not answer JSON").map { j =>
        def strs(v: Option[Json]) = v.flatMap(_.asArray).getOrElse(Vector.empty).flatMap(_.asString)
        VersionSpec(
          j("template").flatMap(_.asString).getOrElse(""),
          j("sdk").flatMap(_.asString).getOrElse(""),
          j("routes").flatMap(_.asArray).getOrElse(Vector.empty).map { r =>
            Route(
              r("method").flatMap(_.asString).getOrElse(""),
              r("path").flatMap(_.asString).getOrElse(""),
              r("streaming").flatMap(_.asBoolean).getOrElse(false),
              r("changes").flatMap(_.asBoolean).getOrElse(true)
            )
          },
          strs(j("topics").flatMap(_("consumes"))),
          strs(j("topics").flatMap(_("produces")))
        )
      }

/** The routes a version offers match the operations its purpose names (tasks.md, SpecMatch). */
object SpecMatch:

  /** `/items/` and `/items` are one route; parameter names do not matter, only where they are. */
  def normalise(path: String): String =
    val trimmed = if path.length > 1 then path.stripSuffix("/") else path
    trimmed.replaceAll("""\{[^}]*\}""", "{}")

  def problems(purpose: Purpose, spec: VersionSpec): Vector[String] =
    val routes = spec.routes.map(r => (r.method, normalise(r.path)) -> r).toMap
    val named  = purpose.operations.map(o => (o.method, normalise(o.path))).toSet
    val missing = purpose.operations.flatMap { o =>
      routes.get((o.method, normalise(o.path))) match
        case None => Some(s"operation '${o.id}' (${o.method} ${o.path}) is not a route this version offers")
        case Some(r) if o.changes && !r.changes =>
          Some(s"operation '${o.id}' changes something, and its route is not followed by .changes()")
        case Some(r) if o.reads && r.changes =>
          Some(s"operation '${o.id}' only reads, and its route ${r.method} ${r.path} is marked as changing")
        case _ => None
    }
    val extra = spec.routes.filterNot(r => named.contains((r.method, normalise(r.path)))).map { r =>
      s"the route ${r.method} ${r.path} is not an operation of the purpose; every route must be one"
    }
    missing ++ extra

  /**
   * Every record kind's `find`, called as the core, answers a list, and its `read` answers for an
   * element of it: the core can be asked about what the application holds (FR-013).
   */
  def recordProblems(purpose: Purpose, calls: ApplicationCalls, to: Deployment): Vector[String] =
    purpose.records.flatMap { r =>
      (purpose.operation(r.find), purpose.operation(r.read)) match
        case (Some(find), Some(read)) =>
          try
            val listed = calls.call(to, CallAs.Core, "GET", find.path)
            if listed.status != 200 then Some(s"record kind '${r.kind}': '${find.id}' answered the forge ${listed.status}, not 200")
            else
              listed.json.flatMap(_.asArray) match
                case None => Some(s"record kind '${r.kind}': '${find.id}' did not answer a JSON list")
                case Some(items) =>
                  items.headOption.flatMap(idOf(_, r)) match
                    case None => None
                    case Some(id) =>
                      val one = calls.call(to, CallAs.Core, "GET", CheckRunner.fill(read.path, Map(r.id -> id)))
                      Option.when(one.status != 200)(
                        s"record kind '${r.kind}': '${read.id}' answered the forge ${one.status} for '$id', a record '${find.id}' listed"
                      )
          catch case failure: AppUnavailable => Some(failure.getMessage)
        case _ => Some(s"record kind '${r.kind}' names operations the purpose does not have")
    }

  /** The id of a listed record: the field named as the kind's id, else `id`. */
  def idOf(item: Json, kind: RecordKind): Option[String] =
    item(kind.id).orElse(item("id")).flatMap(j => j.asString.orElse(j.asDouble.map(d => if d.isWhole then d.toLong.toString else d.toString)))

/**
 * Every route refuses a caller with no credentials (FR-027a). The core calls each route at its own
 * path with no token, where the platform itself must answer 401 before the application is asked.
 */
object Probe:
  val Refused: Set[Int] = Set(401)

  def problems(spec: VersionSpec, calls: ApplicationCalls, to: Deployment = Deployment.Proving): Vector[String] =
    spec.routes.filterNot(_.path.startsWith("/_forge")).flatMap { r =>
      val path = """\{[^}]*\}""".r.replaceAllIn(r.path, "probe")
      val body = Option.when(r.method != "GET")(Json.obj())
      try
        val answer = calls.call(to, CallAs.Probe, r.method, path, Map.empty, body)
        // 401 is the platform refusing a request with no verified token. Anything else got further
        // than it may.
        Option.when(!Probe.Refused.contains(answer.status))(
          s"the route ${r.method} ${r.path} answered a caller with no credentials ${answer.status}; every route must refuse with 401"
        )
      catch case failure: AppUnavailable => Some(s"the route ${r.method} ${r.path} could not be probed: ${failure.getMessage}")
    }

/** The commit's protected files are the template's, and nothing outside the agent's paths moved. */
object ProtectedPaths:
  def problems(github: GitHub, template: Template, commit: String, main: Option[String]): Vector[String] =
    val tree     = github.tree(github.commit(commit).tree).filter(_.kind == "blob").map(e => e.path -> e.sha).toMap
    val mainTree = main.map(m => github.tree(github.commit(m).tree).filter(_.kind == "blob").map(e => e.path -> e.sha).toMap)
    val changed = template.protectedBlobs.toVector.sortBy(_._1).flatMap { (path, sha) =>
      tree.get(path) match
        case None                     => Some(s"the protected file '$path' is missing")
        case Some(found) if found != sha => Some(s"the protected file '$path' differs from the forge's template")
        case _                        => None
    }
    val outside = mainTree.toVector.flatMap { before =>
      (tree.keySet ++ before.keySet).toVector.sorted.filter { p =>
        !Template.isAgentPath(p) && p != Template.PurposePath && !template.protectedBlobs.contains(p) &&
        tree.get(p) != before.get(p)
      }.map(p => s"'$p' is outside the paths the agent may write, and it changed")
    }
    changed ++ outside

/**
 * Repeats the reading steps of every unchanged, settled check against the records the last
 * successful change's run left in the proving copy (FR-028): data an earlier version wrote, read by
 * the new one.
 */
object ReadBack:
  /** The steps after a check's last changing step: the ones that only read. */
  def trailingReads(purpose: Purpose, check: Check): Vector[Int] =
    val changing = check.steps.zipWithIndex.collect {
      case (s, i) if s.kind != CheckStep.Kind.Call || s.call.flatMap(purpose.operation).forall(_.changes) => i
    }
    val last = changing.maxOption.getOrElse(-1)
    check.steps.indices.filter(_ > last).toVector

  def run(runner: CheckRunner, purpose: Purpose, difference: Difference, token: String): Vector[CheckRun] =
    purpose.checks
      .filter(c => difference.checks.unchanged.contains(c.id) && c.settles)
      .flatMap { c =>
        val reads = trailingReads(purpose, c)
        Option.when(reads.nonEmpty)(runner.runCheck(purpose, c, token, reads, Deployment.Proving))
      }

/** What a sweep found for one kind of record (FR-030a): which ids answered. Never their content. */
final case class SweepRecord(kind: String, read: String, answered: Vector[String], failed: Vector[String] = Vector.empty)

/**
 * Reads a sample of the stored records of each kind on the running application, before a
 * replacement and the same ids after it. The core writes nothing and keeps of each reading only
 * whether it answered.
 */
object Sweep:
  def before(purpose: Purpose, calls: ApplicationCalls, sample: Int): Vector[SweepRecord] =
    purpose.records.flatMap { r =>
      (purpose.operation(r.find), purpose.operation(r.read)) match
        case (Some(find), Some(read)) =>
          val listed =
            try Some(calls.call(Deployment.Running, CallAs.Core, "GET", find.path))
            catch case _: AppUnavailable => None
          val ids = listed.filter(_.status == 200).flatMap(_.json).flatMap(_.asArray).getOrElse(Vector.empty)
            .flatMap(SpecMatch.idOf(_, r)).take(sample)
          val answered = ids.filter { id =>
            try calls.call(Deployment.Running, CallAs.Core, "GET", CheckRunner.fill(read.path, Map(r.id -> id))).status == 200
            catch case _: AppUnavailable => false
          }
          Some(SweepRecord(r.kind, read.id, answered))
        case _ => None
    }

  /** The same ids again, through the new purpose's reading operation for each kind still there. */
  def after(purpose: Purpose, before: Vector[SweepRecord], calls: ApplicationCalls): Vector[SweepRecord] =
    before.flatMap { b =>
      purpose.records.find(_.kind == b.kind).flatMap(r => purpose.operation(r.read).map(r -> _)) match
        case None => None // the kind, or its reading operation, was removed: not repeated
        case Some((r, read)) =>
          val failed = b.answered.filter { id =>
            val status =
              try calls.call(Deployment.Running, CallAs.Core, "GET", CheckRunner.fill(read.path, Map(r.id -> id))).status
              catch case _: AppUnavailable => 503
            // A record a user removed in between is not counted; anything else that is not an answer is.
            status != 200 && status != 404
          }
          Some(b.copy(read = read.id, failed = failed))
    }
