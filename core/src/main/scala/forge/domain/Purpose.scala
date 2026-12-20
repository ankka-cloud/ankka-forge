package forge.domain

import com.github.plokhotnyuk.jsoniter_scala.core.{readFromString, writeToString, JsonValueCodec}
import ankka.agent.Json
import ankka.core.Codecs

/**
 * What the application does: the shapes in contracts/purpose-and-checks.md, field for field. A
 * purpose is data the core writes, shows to a builder, gives to the agent and runs the checks of.
 */
final case class Purpose(
    revision: Int,
    summary: String,
    operations: Vector[Operation],
    records: Vector[RecordKind] = Vector.empty,
    topics: Vector[Topic] = Vector.empty,
    leftOut: Vector[LeftOut] = Vector.empty,
    checks: Vector[Check] = Vector.empty
):
  def operation(id: String): Option[Operation] = operations.find(_.id == id)

/** One thing the application offers, as an HTTP route. */
final case class Operation(
    id: String,
    method: String,
    path: String,
    effect: String,
    answeredBy: String = "code",
    does: String = ""
):
  def reads: Boolean            = effect == Operation.Reads
  def changes: Boolean          = effect == Operation.Changes
  def answeredByAgent: Boolean  = answeredBy == Operation.Agent
  def pathParameters: Vector[String] =
    Operation.Parameter.findAllMatchIn(path).map(_.group(1)).toVector

object Operation:
  val Reads   = "reads"
  val Changes = "changes"
  val Code    = "code"
  val Agent   = "agent"
  val Methods = Set("GET", "POST", "PUT", "PATCH", "DELETE")
  private val Parameter = """\{([A-Za-z_][A-Za-z0-9_]*)\}""".r

/** A kind of record the application keeps, and the operations that read one and find them. */
final case class RecordKind(kind: String, read: String, find: String, id: String)

final case class Topic(name: String, direction: String, carries: String = "")

object Topic:
  val Produces = "produces"
  val Consumes = "consumes"

final case class LeftOut(what: String, why: String)

/** A sequence of requests to the application and the answer each must give. */
final case class Check(
    id: String,
    title: String,
    steps: Vector[CheckStep],
    settles: Boolean = true
)

/**
 * One step of a check: a call (`call` set), a message the core publishes (`publish` set), or a
 * message the core must find (`expectMessage` set). Exactly one of the three is set; ProposalRules
 * refuses anything else. One shape rather than a sum type, so the JSON is the contract's, with no
 * discriminator field.
 */
final case class CheckStep(
    as: Option[String] = None,
    call: Option[String] = None,
    params: Option[Map[String, String]] = None,
    query: Option[Map[String, String]] = None,
    body: Option[Json] = None,
    expect: Option[Expect] = None,
    publish: Option[String] = None,
    key: Option[String] = None,
    message: Option[Json] = None,
    expectMessage: Option[String] = None,
    within: Option[Int] = None,
    includes: Option[Json] = None
):
  def kind: CheckStep.Kind =
    (call, publish, expectMessage) match
      case (Some(_), None, None) => CheckStep.Kind.Call
      case (None, Some(_), None) => CheckStep.Kind.Publish
      case (None, None, Some(_)) => CheckStep.Kind.ExpectMessage
      case _                     => CheckStep.Kind.Invalid

object CheckStep:
  enum Kind:
    case Call, Publish, ExpectMessage, Invalid

final case class Expect(
    status: Int,
    body: Option[ExpectBody] = None,
    eventually: Option[Int] = None
)

/** What the answer's body must be. At most one field is set. */
final case class ExpectBody(
    equals: Option[Json] = None,
    includes: Option[Json] = None,
    text: Option[String] = None,
    conveys: Option[String] = None
):
  def setCount: Int = Seq(equals, includes, text, conveys).count(_.isDefined)

object Purpose:
  given JsonValueCodec[Purpose] = forge.api.Wire.make

  /** The token replaced in a check's ids, so every run works on records of its own. */
  val RunToken = "${run}"

  def toJson(purpose: Purpose): String           = writeToString(purpose)
  def fromJson(text: String): Either[String, Purpose] =
    try Right(readFromString[Purpose](text))
    catch case failure: Exception => Left(failure.getMessage)

  /** `PURPOSE.md`: the purpose as a person reads it, written into the repository by the core. */
  def render(purpose: Purpose): String =
    val b = new StringBuilder
    b ++= s"# Purpose (revision ${purpose.revision})\n\n${purpose.summary}\n\n## Operations\n\n"
    b ++= "| Id | Route | Effect | Answered by | Does |\n|---|---|---|---|---|\n"
    purpose.operations.foreach { o =>
      b ++= s"| `${o.id}` | `${o.method} ${o.path}` | ${o.effect} | ${o.answeredBy} | ${o.does} |\n"
    }
    if purpose.records.nonEmpty then
      b ++= "\n## Records\n\n| Kind | Read | Find | Id |\n|---|---|---|---|\n"
      purpose.records.foreach(r => b ++= s"| ${r.kind} | `${r.read}` | `${r.find}` | `${r.id}` |\n")
    if purpose.topics.nonEmpty then
      b ++= "\n## Topics\n\n"
      purpose.topics.foreach(t => b ++= s"- `${t.name}` (${t.direction}): ${t.carries}\n")
    if purpose.leftOut.nonEmpty then
      b ++= "\n## Left out\n\n"
      purpose.leftOut.foreach(l => b ++= s"- ${l.what}: ${l.why}\n")
    b ++= "\n## Acceptance checks\n"
    purpose.checks.foreach { c =>
      b ++= s"\n### ${c.title} (`${c.id}`)\n\n"
      c.steps.zipWithIndex.foreach((s, i) => b ++= s"${i + 1}. ${describe(s)}\n")
    }
    b ++= "\nThe checks in machine-readable form, exactly as the core runs them:\n\n```json\n"
    b ++= toJson(purpose)
    b ++= "\n```\n"
    b.result()

  /** One step as a sentence: shown on the page and in `PURPOSE.md`. */
  def describe(step: CheckStep): String = step.kind match
    case CheckStep.Kind.Call =>
      val params = step.params.filter(_.nonEmpty).map(p => p.map((k, v) => s"$k=$v").mkString(", "))
      val body   = step.body.map(b => s" with `${b.render}`").getOrElse("")
      val expect = step.expect.map(describe).getOrElse("")
      s"As **${step.as.getOrElse("?")}**, `${step.call.get}`${params.map(p => s" ($p)").getOrElse("")}$body: $expect"
    case CheckStep.Kind.Publish =>
      s"Publish to `${step.publish.get}`: `${step.message.map(_.render).getOrElse("")}`"
    case CheckStep.Kind.ExpectMessage =>
      s"Expect on `${step.expectMessage.get}` within ${step.within.getOrElse(0)}s a message including `${step.includes.map(_.render).getOrElse("")}`"
    case CheckStep.Kind.Invalid => "(an invalid step)"

  def describe(expect: Expect): String =
    val body = expect.body.map { b =>
      b.equals.map(j => s", body equal to `${j.render}`")
        .orElse(b.includes.map(j => s", body including `${j.render}`"))
        .orElse(b.text.map(t => s", body `$t`"))
        .orElse(b.conveys.map(c => s", conveying: $c"))
        .getOrElse("")
    }.getOrElse("")
    val eventually = expect.eventually.map(s => s" (within ${s}s)").getOrElse("")
    s"answers ${expect.status}$body$eventually"
