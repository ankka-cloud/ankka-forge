package forge.domain

import com.github.plokhotnyuk.jsoniter_scala.core.JsonValueCodec
import ankka.agent.Json
import ankka.core.Codecs

import java.time.Instant

/** Where a change is (data-model.md, "Stages"). Strings, because they are shown and stored. */
object Stage:
  val Preparing   = "preparing"
  val Writing     = "writing"
  val Checking    = "checking"
  val Proving     = "proving"
  val Replacing   = "replacing"
  val PuttingBack = "putting-back"
  val Finishing   = "finishing"
  val Done        = "done"
  val Failed      = "failed"
  val Cancelled   = "cancelled"

  val Ended: Set[String] = Set(Done, Failed, Cancelled)

/** One thing that happened in a change (FR-043). `detail` is free-form per kind. */
final case class Step(
    n: Int,
    at: Instant,
    kind: String,
    summary: String,
    link: Option[String] = None,
    detail: Option[Json] = None
)

object StepKind:
  val Edit            = "edit"
  val CheckRun        = "check-run"
  val Deployment      = "deployment"
  val Probe           = "probe"
  val ReadBack        = "read-back"
  val AcceptanceCheck = "acceptance-check"
  val Sweep           = "sweep"
  val PutBack         = "put-back"
  val Note            = "note"

final case class Limits(attempts: Int, tokens: Long, minutes: Int)

/** Model usage. Every counter the provider reports is kept; limits count input plus output. */
final case class Usage(
    input: Long = 0,
    output: Long = 0,
    cacheRead: Long = 0,
    cacheWrite: Long = 0
):
  def +(other: Usage): Usage =
    Usage(input + other.input, output + other.output, cacheRead + other.cacheRead, cacheWrite + other.cacheWrite)
  def -(other: Usage): Usage =
    Usage(
      (input - other.input).max(0),
      (output - other.output).max(0),
      (cacheRead - other.cacheRead).max(0),
      (cacheWrite - other.cacheWrite).max(0)
    )
  /** What a limit on tokens counts. */
  def counted: Long = input + output

final case class Outcome(
    result: String,
    reason: String,
    stageReached: String,
    lastTried: Option[String] = None
)

/**
 * A state of the application's source that was deployed. `descriptor` is the whole descriptor
 * applied for the running application: names and references, never a secret (FR-058).
 */
final case class Version(
    id: String,
    commit: String,
    image: String,
    descriptor: String,
    provenAt: Instant,
    runningFrom: Option[Instant] = None,
    runningUntil: Option[Instant] = None
)

object Change:
  given JsonValueCodec[Step]    = forge.api.Wire.make
  given JsonValueCodec[Limits]  = forge.api.Wire.make
  given JsonValueCodec[Usage]   = forge.api.Wire.make
  given JsonValueCodec[Outcome] = forge.api.Wire.make
  given JsonValueCodec[Version] = forge.api.Wire.make
