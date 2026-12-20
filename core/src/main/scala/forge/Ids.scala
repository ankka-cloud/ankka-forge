package forge

import java.security.SecureRandom

/** The ids the core mints: a prefix and a short random part (data-model.md, "Components"). */
object Ids:
  private val random   = new SecureRandom()
  private val alphabet = "abcdefghijkmnpqrstuvwxyz23456789"

  def short(length: Int = 8): String =
    (1 to length).map(_ => alphabet.charAt(random.nextInt(alphabet.length))).mkString
