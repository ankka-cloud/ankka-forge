package forge.github

class CheckOutputSuite extends munit.FunSuite:

  private val typeErrorLog =
    """2026-10-01T12:00:01.0000000Z ##[group]Run npm run typecheck
      |2026-10-01T12:00:02.0000000Z > tsc
      |2026-10-01T12:00:03.0000000Z src/bad.ts(8,6): error TS1294: This syntax is not allowed when 'erasableSyntaxOnly' is enabled.
      |2026-10-01T12:00:03.0000000Z src/bad.ts(28,67): error TS2769: No overload matches this call.
      |2026-10-01T12:00:03.0000000Z   The last overload gave the following error.
      |2026-10-01T12:00:03.0000000Z     Property 'acl' is missing in type 'typeof NoAcl'.
      |2026-10-01T12:00:04.0000000Z ##[error]Process completed with exit code 2.
      |""".stripMargin

  private val testLog =
    """2026-10-01T12:00:01.0000000Z ✔ adding works (2.1ms)
      |2026-10-01T12:00:01.0000000Z ✖ removing refuses (1.0ms)
      |2026-10-01T12:00:01.0000000Z ℹ tests 2
      |2026-10-01T12:00:01.0000000Z ✖ failing tests:
      |2026-10-01T12:00:01.0000000Z test at test/a.test.ts:9:1
      |2026-10-01T12:00:01.0000000Z ✖ removing refuses (1.0ms)
      |2026-10-01T12:00:01.0000000Z   AssertionError [ERR_ASSERTION]: Expected values to be strictly equal:
      |2026-10-01T12:00:01.0000000Z   + actual - expected
      |2026-10-01T12:00:01.0000000Z       at TestContext.<anonymous> (file:///home/runner/work/a/test/a.test.ts:12:10)
      |2026-10-01T12:00:01.0000000Z       at Test.runInAsyncScope (node:internal/async_hooks:206:9)
      |2026-10-01T12:00:02.0000000Z ##[error]Process completed with exit code 1.
      |""".stripMargin

  test("type errors are kept with their elaboration, timestamps dropped") {
    val out = CheckOutput.excerpt(typeErrorLog)
    assert(out.startsWith("Type errors"), out)
    assert(out.contains("src/bad.ts(8,6): error TS1294"), out)
    assert(out.contains("    Property 'acl' is missing"), out)
    assert(!out.contains("2026-10-01T"), out)
    assert(!out.contains("##[group]"), out)
  }

  test("the test runner's failure block is kept, without the runner's own stack frames") {
    val out = CheckOutput.excerpt(testLog)
    assert(out.contains("test at test/a.test.ts:9:1"), out)
    assert(out.contains("AssertionError"), out)
    assert(out.contains("a.test.ts:12:10"), out)
    assert(!out.contains("node:internal"), out)
    assert(!out.contains("adding works"), out)
  }

  test("with neither, the end of the log") {
    val out = CheckOutput.excerpt("npm ERR! code ERESOLVE\nnpm ERR! could not resolve\n")
    assert(out.contains("ERESOLVE"), out)
  }

  test("anything shaped like a credential is removed, and so is every configured secret") {
    val log =
      "token ghp_abcdefghijklmnopqrstuvwxyz0123 and ankka_0123456789abcdef_" + ("ab" * 32) +
        " Authorization: Bearer eyJhbGciOiJSUzI1NiJ9.eyJzdWIiOiJ4In0x.c2lnbmF0dXJlc2lnbmF0dXJl and my-own-secret-value"
    val out = CheckOutput.scrub(log, Seq("my-own-secret-value"))
    assert(!out.contains("ghp_abc"), out)
    assert(!out.contains("ankka_0123"), out)
    assert(!out.contains("eyJhbG"), out)
    assert(!out.contains("my-own-secret-value"), out)
  }

  test("long output is cut from the middle, and says so") {
    val long = (1 to 2000).map(i => s"src/x.ts($i,1): error TS2322: line $i").mkString("\n")
    val out  = CheckOutput.excerpt(long, limit = 1000)
    assert(out.length <= 1000, out.length.toString)
    assert(out.contains("cut from the middle"), out)
    assert(out.contains("line 1\n") || out.contains("line 1 "), out.take(200))
    assert(out.contains("line 2000"), out.takeRight(200))
  }
