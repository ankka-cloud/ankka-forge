package forge.github

/**
 * What the agent and a builder are shown of a failed check run (FR-021): the type-checker's errors
 * and the test runner's failure block, not the whole log. Long output is cut from the middle, and
 * says so. Everything is scrubbed of anything shaped like a credential first (FR-059): the check
 * run uses no secrets, but its output is text a model reads.
 */
object CheckOutput:

  val DefaultLimit = 12000

  private val Timestamp   = """^\d{4}-\d\d-\d\dT\d\d:\d\d:\d\d(\.\d+)?Z ?""".r
  private val TypeError   = """^\S.*\(\d+,\d+\): error TS\d+: .*""".r
  private val Annotation  = """^##\[(group|endgroup|command|debug|section)\].*""".r

  /** The parts of a job's log worth reading, scrubbed and cut to `limit` characters. */
  def excerpt(log: String, limit: Int = DefaultLimit, secrets: Seq[String] = Nil): String =
    val lines = log.linesIterator.map(l => Timestamp.replaceFirstIn(l, "")).toVector
    val typeErrors = collectTypeErrors(lines)
    val failures   = failingTests(lines)
    val body =
      if typeErrors.nonEmpty || failures.nonEmpty then
        Vector(
          Option.when(typeErrors.nonEmpty)("Type errors (npm run typecheck):\n" + typeErrors.mkString("\n")),
          Option.when(failures.nonEmpty)("Failing tests (npm test):\n" + failures.mkString("\n"))
        ).flatten.mkString("\n\n")
      else
        // Neither: an install failure, a registration error at start, a build error. The end of the
        // log is where the reason is.
        val meaningful = lines.filterNot(l => Annotation.matches(l) || l.isBlank)
        "The end of the log:\n" + meaningful.takeRight(120).mkString("\n")
    cut(scrub(body, secrets), limit)

  private def collectTypeErrors(lines: Vector[String]): Vector[String] =
    val out = Vector.newBuilder[String]
    var inError = false
    lines.foreach { line =>
      if TypeError.matches(line) then
        out += line
        inError = true
      else if inError && line.startsWith("  ") then out += line
      else inError = false
    }
    out.result()

  /** Node's test runner prints its failures again after `✖ failing tests:`; that block is the one. */
  private def failingTests(lines: Vector[String]): Vector[String] =
    val start = lines.indexWhere(_.contains("✖ failing tests:"))
    if start >= 0 then
      lines.drop(start + 1)
        .takeWhile(l => !l.startsWith("##[error]") && !l.startsWith("Post job cleanup"))
        .filterNot(l => l.trim.startsWith("at ") && (l.contains("node:internal") || l.contains("node_modules")))
    else
      // A runner that never reached its summary: the lines it marked as failing.
      lines.filter(l => l.startsWith("✖ ") || l.contains("RegistrationError")).take(40)

  private val Shapes = Seq(
    """gh[pousr]_[A-Za-z0-9]{20,}""".r,
    """github_pat_[A-Za-z0-9_]{20,}""".r,
    """ankka_[0-9a-f]{16}_[0-9a-f]{32,}""".r,
    """sk-ant-[A-Za-z0-9_-]{10,}""".r,
    """eyJ[A-Za-z0-9_-]{10,}\.[A-Za-z0-9_-]{10,}\.[A-Za-z0-9_-]{10,}""".r,
    """(?i)(bearer|token|password|secret)(["':= ]+)[A-Za-z0-9._~+/-]{12,}""".r
  )

  /** Removes anything shaped like a credential, and every configured secret verbatim. */
  def scrub(text: String, secrets: Seq[String] = Nil): String =
    val known = secrets.filter(_.length >= 6).foldLeft(text)((t, s) => t.replace(s, "[redacted]"))
    Shapes.foldLeft(known) { (t, shape) =>
      shape.replaceAllIn(
        t,
        m =>
          if m.groupCount >= 2 && m.group(1) != null then java.util.regex.Matcher.quoteReplacement(s"${m.group(1)}${m.group(2)}[redacted]")
          else "[redacted]"
      )
    }

  /** At most `limit` characters, cut from the middle so both the start and the end survive. */
  def cut(text: String, limit: Int): String =
    if text.length <= limit then text
    else
      val keep = (limit - 80).max(0) / 2
      val removed = text.length - 2 * keep
      s"${text.take(keep)}\n\n[… $removed characters cut from the middle …]\n\n${text.takeRight(keep)}"
