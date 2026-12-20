package forge.proving

import ankka.agent.Json
import forge.domain.{Check, CheckStep, Expect, Operation, Purpose}

import java.net.URLEncoder
import java.nio.charset.StandardCharsets

/** What a judge decides about an answer an agent wrote (FR-012a). */
trait Judge:
  def conveys(request: String, answer: String, statement: String): Judgement

final case class Judgement(conveys: Boolean, reason: String)

/** One step of one check as it ran: exactly what is given to the agent and shown to a builder (FR-031). */
final case class StepRun(
    step: Int,
    request: String,
    expected: String,
    status: Option[Int],
    received: String,
    passed: Boolean,
    tries: Int,
    reason: Option[String] = None
)

final case class CheckRun(checkId: String, title: String, passed: Boolean, steps: Vector[StepRun]):
  def failure: Option[StepRun] = steps.find(!_.passed)

  /** Which check failed, what was expected and what was received: what the agent is told. */
  def describeFailure: String =
    failure match
      case None => s"check '$checkId' passed"
      case Some(s) =>
        s"check '$checkId' (${title}) failed at step ${s.step}: ${s.request}\n  expected: ${s.expected}\n  received: ${s.received}" +
          s.reason.map(r => s"\n  why: $r").getOrElse("")

/**
 * Runs a purpose's acceptance checks against a deployment as stand-in users, itself, independently
 * of the application's own tests (FR-027). Every id a check creates carries the run's token, so a
 * run works on records of its own and never passes on an answer that predates it (FR-032).
 */
final class CheckRunner(
    calls: ApplicationCalls,
    judge: Judge,
    sleep: Long => Unit = ms => Thread.sleep(ms),
    topics: Option[TopicSteps] = None
):
  private val started = System.currentTimeMillis()

  def run(purpose: Purpose, checks: Vector[Check], token: String, to: Deployment = Deployment.Proving): Vector[CheckRun] =
    checks.map(c => runCheck(purpose, c, token, c.steps.indices.toVector, to))

  /** Runs only the steps at `indices` of a check: what reading back an earlier run's records does. */
  def runCheck(purpose: Purpose, check: Check, token: String, indices: Vector[Int], to: Deployment): CheckRun =
    val runs = Vector.newBuilder[StepRun]
    var failed = false
    indices.foreach { i =>
      if !failed then
        val result = runStep(purpose, check.steps(i), i + 1, token, to)
        runs += result
        if !result.passed then failed = true
    }
    CheckRun(check.id, check.title, !failed, runs.result())

  private def runStep(purpose: Purpose, step: CheckStep, n: Int, token: String, to: Deployment): StepRun =
    step.kind match
      case CheckStep.Kind.Call =>
        val op = purpose.operation(step.call.get)
        op match
          case None     => StepRun(n, s"call '${step.call.get}'", "an operation of the purpose", None, "no such operation", passed = false, 0)
          case Some(op) => callStep(op, step, n, token, to)
      case CheckStep.Kind.Publish =>
        val described = Purpose.describe(step)
        topics match
          case None => StepRun(n, described, "a broker", None, "no broker", passed = false, 0, Some("no broker is configured for this instance"))
          case Some(t) =>
            val key = CheckRunner.substitute(step.key.getOrElse(token), token)
            t.publish(step.publish.get, key, CheckRunner.substitute(step.message.getOrElse(Json.obj()), token), token) match
              case Right(_)  => StepRun(n, described, "published", None, "published", passed = true, 1)
              case Left(why) => StepRun(n, described, "published", None, why, passed = false, 1)
      case CheckStep.Kind.ExpectMessage =>
        val described = Purpose.describe(step)
        topics match
          case None => StepRun(n, described, "a broker", None, "no broker", passed = false, 0, Some("no broker is configured for this instance"))
          case Some(t) =>
            val includes = CheckRunner.substitute(step.includes.getOrElse(Json.obj()), token)
            t.find(step.expectMessage.get, includes, started, java.time.Duration.ofSeconds(step.within.getOrElse(10).toLong)) match
              case Right(found) => StepRun(n, described, s"a message including ${includes.render}", None, found.render, passed = true, 1)
              case Left(why)    => StepRun(n, described, s"a message including ${includes.render}", None, why, passed = false, 1)
      case CheckStep.Kind.Invalid =>
        StepRun(n, "an invalid step", "a valid step", None, "invalid", passed = false, 0)

  private def callStep(op: Operation, step: CheckStep, n: Int, token: String, to: Deployment): StepRun =
    val params = step.params.getOrElse(Map.empty).view.mapValues(CheckRunner.substitute(_, token)).toMap
    val path   = CheckRunner.fill(op.path, params)
    val query  = step.query.getOrElse(Map.empty).view.mapValues(CheckRunner.substitute(_, token)).toMap
    val body   = step.body.map(CheckRunner.substitute(_, token))
    val expect = step.expect.getOrElse(Expect(200))
    val as     = step.as.getOrElse("anonymous")
    val request =
      s"as $as: ${op.method} ${ApplicationCalls.pathWithQuery(path, query)}" + body.map(b => s" ${b.render}").getOrElse("")
    val expected = Purpose.describe(expect.copy(body = expect.body.map(b =>
      b.copy(equals = b.equals.map(CheckRunner.substitute(_, token)), includes = b.includes.map(CheckRunner.substitute(_, token)))
    )))
    val deadline = System.currentTimeMillis() + expect.eventually.getOrElse(0) * 1000L
    var tries = 0
    var last: StepRun = null
    var done = false
    while !done do
      tries += 1
      last =
        try
          val response = calls.call(to, CallAs.StandIn(as), op.method, path, query, body)
          val (passed, reason) = Expectations.meets(expect, response, token, judge, request)
          StepRun(n, request, expected, Some(response.status), CheckRunner.excerpt(response), passed, tries, reason)
        catch
          case failure: AppUnavailable =>
            StepRun(n, request, expected, None, failure.getMessage, passed = false, tries, Some("the application did not answer"))
      done = last.passed || System.currentTimeMillis() >= deadline
      if !done then sleep(1000)
    last

object CheckRunner:
  /** A token for one run of the checks: short, and safe in a path, a query and a JSON string. */
  def token(prefix: String, attempt: Int): String =
    val clean = prefix.filter(c => c.isLetterOrDigit).takeRight(8).toLowerCase
    s"r$clean$attempt"

  def substitute(text: String, token: String): String = text.replace(Purpose.RunToken, token)

  def substitute(json: Json, token: String): Json = json match
    case Json.Str(s)    => Json.Str(substitute(s, token))
    case Json.Arr(vs)   => Json.Arr(vs.map(substitute(_, token)))
    case Json.Obj(fs)   => Json.Obj(fs.map((k, v) => substitute(k, token) -> substitute(v, token)))
    case other          => other

  /** A route's path with its parameters filled in, each encoded as one path segment. */
  def fill(template: String, params: Map[String, String]): String =
    """\{([A-Za-z_][A-Za-z0-9_]*)\}""".r.replaceAllIn(
      template,
      m =>
        java.util.regex.Matcher.quoteReplacement(
          URLEncoder.encode(params.getOrElse(m.group(1), ""), StandardCharsets.UTF_8).replace("+", "%20")
        )
    )

  def excerpt(response: AppResponse, limit: Int = 2000): String =
    val body = if response.body.length > limit then response.body.take(limit) + " …" else response.body
    s"${response.status} $body".trim

/** Whether an answer meets what a step expects (contracts/purpose-and-checks.md, "What a step expects"). */
object Expectations:

  def meets(expect: Expect, response: AppResponse, token: String, judge: Judge, request: String): (Boolean, Option[String]) =
    if response.status != expect.status then (false, Some(s"the status was ${response.status}, not ${expect.status}"))
    else
      expect.body match
        case None => (true, None)
        case Some(b) =>
          b.equals.map(e => CheckRunner.substitute(e, token)) match
            case Some(e) =>
              response.json match
                case Some(actual) if same(actual, e) => (true, None)
                case Some(_)                         => (false, Some("the body is not equal to what was expected"))
                case None                            => (false, Some("the body is not JSON"))
            case None =>
              b.includes.map(e => CheckRunner.substitute(e, token)) match
                case Some(e) =>
                  response.json match
                    case Some(actual) if includes(actual, e) => (true, None)
                    case Some(_)                             => (false, Some("the body does not include what was expected"))
                    case None                                => (false, Some("the body is not JSON"))
                case None =>
                  b.text match
                    case Some(t) =>
                      val expected = CheckRunner.substitute(t, token)
                      if response.body.stripSuffix("\n") == expected then (true, None)
                      else (false, Some("the body's text is not what was expected"))
                    case None =>
                      b.conveys match
                        case Some(statement) =>
                          val j = judge.conveys(request, response.body, statement)
                          (j.conveys, Some(s"judged: ${j.reason}"))
                        case None => (true, None)

  /** JSON equality where numbers compare by value: `3` and `3.0` are the same answer. */
  def same(a: Json, b: Json): Boolean = (a, b) match
    case (Json.Obj(x), Json.Obj(y)) => x.keySet == y.keySet && x.forall((k, v) => same(v, y(k)))
    case (Json.Arr(x), Json.Arr(y)) => x.size == y.size && x.zip(y).forall(same)
    case (Json.Num(x), Json.Num(y)) => x == y
    case _                          => a == b

  /**
   * `actual` includes `expected`: every field of an expected object is in the actual one with this
   * value (itself compared by inclusion); for an actual list, some element includes it.
   */
  def includes(actual: Json, expected: Json): Boolean = (actual, expected) match
    case (Json.Arr(items), Json.Arr(wanted)) => wanted.forall(w => items.exists(includes(_, w)))
    case (Json.Arr(items), e)                => items.exists(includes(_, e))
    case (Json.Obj(fields), Json.Obj(wanted)) =>
      wanted.forall((k, v) => fields.get(k).exists(includes(_, v)))
    case (a, e) => same(a, e)
