package forge.github

/**
 * What the agent and a builder are shown of a failed check run (FR-021): the compiler's and the
 * linter's errors and the test runner's account of each failing test, not the whole log. Long
 * output is cut from the middle, and says so. Everything is scrubbed of anything shaped like a
 * credential first (FR-059): the check run uses no secrets, but its output is text a model reads.
 */
object CheckOutput:

  val DefaultLimit = 12000

  private val Timestamp  = """^\d{4}-\d\d-\d\dT\d\d:\d\d:\d\d(\.\d+)?Z ?""".r
  private val Diagnostic = """^error(\[E\d+\])?: .*""".r
  private val Annotation = """^##\[(group|endgroup|command|debug|section)\].*""".r

  /** The parts of a job's log worth reading, scrubbed and cut to `limit` characters. */
  def excerpt(log: String, limit: Int = DefaultLimit, secrets: Seq[String] = Nil): String =
    val lines    = log.linesIterator.map(l => Timestamp.replaceFirstIn(l, "")).toVector
    val errors   = diagnostics(lines)
    val failures = failingTests(lines)
    val body =
      if errors.nonEmpty || failures.nonEmpty then
        Vector(
          Option.when(errors.nonEmpty)("Compiler and lint errors (cargo clippy):\n" + errors.mkString("\n\n")),
          Option.when(failures.nonEmpty)("Failing tests (cargo test):\n" + failures.mkString("\n"))
        ).flatten.mkString("\n\n")
      else
        // Neither: the toolchain did not install, the image did not build, the runner gave up. The
        // end of the log is where the reason is.
        val meaningful = lines.filterNot(l => Annotation.matches(l) || l.isBlank)
        "The end of the log:\n" + meaningful.takeRight(120).mkString("\n")
    cut(scrub(body, secrets), limit)

  /**
   * The compiler's diagnostics, each from its `error` line to the blank line that ends it, so with
   * the file, the line, the source and what was expected. Cargo's own summary lines say nothing
   * the diagnostics did not, and the same diagnostic for the library and for its tests is one.
   */
  private def diagnostics(lines: Vector[String]): Vector[String] =
    val out     = Vector.newBuilder[String]
    var current = Vector.empty[String]
    def close(): Unit =
      if current.nonEmpty then out += current.mkString("\n")
      current = Vector.empty
    lines.foreach { line =>
      if current.nonEmpty then
        if line.isBlank then close() else current :+= line
      else if Diagnostic.matches(line) && !line.startsWith("error: could not compile") && !line.startsWith("error: test failed") then
        current = Vector(line)
    }
    close()
    out.result().distinct

  /**
   * The test harness prints, for each test program with a failure, `failures:`, every failing
   * test's output and panic, and the program's result; cargo then names the program.
   */
  private def failingTests(lines: Vector[String]): Vector[String] =
    val out    = Vector.newBuilder[String]
    var inside = false
    lines.foreach { line =>
      if inside then
        if !line.startsWith("note: run with `RUST_BACKTRACE") then out += line
        if line.startsWith("test result:") then inside = false
      else if line.trim == "failures:" then
        inside = true
        out += line
      else if line.startsWith("error: test failed") then out += line
    }
    val kept = out.result()
    // Runs of blank lines say nothing.
    kept.zipWithIndex.collect { case (l, i) if !(l.isBlank && i > 0 && kept(i - 1).isBlank) => l }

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
