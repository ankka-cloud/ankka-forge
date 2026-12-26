package forge.application

/**
 * What an act was made through, when it was not made at the page: the actor, as the person's token
 * names it, and the reference it gave, the words the person made the act with (spec 003,
 * data-model.md). Recorded beside the person, never in place of them. One value, so that a
 * reference without an actor cannot be written down.
 */
final case class Acting(actor: String, reference: Option[String] = None):
  /** To follow a person's name in a sentence, on one line whatever the reference holds. */
  def words: String = s" through $actor" + reference.fold("")(r => s" (reference: ${r.replaceAll("\\s+", " ")})")

object Acting:

  val MaxReference = 500

  /**
   * The acting of one call: `actor` is the caller's, `reference` what the body carried. A reference is
   * kept as given apart from the space around it, and never interpreted. `Left` is why the call is
   * refused, in the contract's words.
   */
  def of(actor: Option[String], reference: Option[String], required: Boolean = false): Either[String, Option[Acting]] =
    val words = reference.map(_.strip).filter(_.nonEmpty)
    (actor, words) match
      case (None, Some(_))                                                     => Left("a reference needs an actor")
      case (None, None)                                                        => Right(None)
      case (Some(_), Some(r)) if r.codePointCount(0, r.length) > MaxReference => Left(s"a reference is at most $MaxReference characters")
      case (Some(_), None) if required                                        => Left("an actor needs a reference to confirm")
      case (Some(a), r)                                                        => Right(Some(Acting(a, r)))
