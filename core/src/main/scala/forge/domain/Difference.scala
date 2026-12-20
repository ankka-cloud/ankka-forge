package forge.domain

import com.github.plokhotnyuk.jsoniter_scala.core.{writeToString, JsonValueCodec}
import ankka.core.Codecs

final case class OperationDifference(
    added: Vector[String] = Vector.empty,
    altered: Vector[String] = Vector.empty,
    removed: Vector[String] = Vector.empty
)

final case class CheckDifference(
    `new`: Vector[String] = Vector.empty,
    altered: Vector[String] = Vector.empty,
    removed: Vector[String] = Vector.empty,
    unchanged: Vector[String] = Vector.empty
)

/** What a proposal changes, computed by the core and never written by a model. */
final case class Difference(operations: OperationDifference, checks: CheckDifference):
  def isEmpty: Boolean =
    operations.added.isEmpty && operations.altered.isEmpty && operations.removed.isEmpty &&
      checks.`new`.isEmpty && checks.altered.isEmpty && checks.removed.isEmpty

object Difference:
  given JsonValueCodec[Difference] = forge.api.Wire.make
  private given JsonValueCodec[Check] = forge.api.Wire.make

  /**
   * The difference from `before` (none for a first proposal) to `after`.
   *
   * A check is unchanged when its JSON is identical and no operation it calls was altered or
   * removed: a check whose words are the same but whose operation now answers differently is
   * altered, because what it relied on changed (spec, Edge Cases).
   */
  def between(before: Option[Purpose], after: Purpose): Difference =
    val oldOps = before.map(_.operations).getOrElse(Vector.empty).map(o => o.id -> o).toMap
    val newOps = after.operations.map(o => o.id -> o).toMap
    val operations = OperationDifference(
      added = after.operations.map(_.id).filterNot(oldOps.contains),
      altered = after.operations.collect {
        case o if oldOps.get(o.id).exists(_ != o) => o.id
      },
      removed = before.map(_.operations).getOrElse(Vector.empty).map(_.id).filterNot(newOps.contains)
    )
    val touched = (operations.altered ++ operations.removed).toSet
    val oldChecks = before.map(_.checks).getOrElse(Vector.empty).map(c => c.id -> c).toMap
    val newIds    = after.checks.map(_.id).toSet
    val (fresh, kept) = after.checks.partition(c => !oldChecks.contains(c.id))
    val (unchanged, altered) = kept.partition { c =>
      writeToString(c) == writeToString(oldChecks(c.id)) && !c.steps.flatMap(_.call).exists(touched)
    }
    Difference(
      operations,
      CheckDifference(
        `new` = fresh.map(_.id),
        altered = altered.map(_.id),
        removed = before.map(_.checks).getOrElse(Vector.empty).map(_.id).filterNot(newIds),
        unchanged = unchanged.map(_.id)
      )
    )
