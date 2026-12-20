package forge.github

class CheckOutputSuite extends munit.FunSuite:

  // What `cargo clippy -- -D warnings` printed for an unused import and a call whose reply type
  // cannot be inferred, as a workflow's log holds it.
  private val compileLog =
    """2026-12-20T12:00:00.0000000Z ##[group]Run cargo clippy --workspace --all-targets --features slow --locked -- -D warnings
      |2026-12-20T12:00:00.0000000Z ##[endgroup]
      |2026-12-20T12:00:01.0000000Z     Checking application v0.1.0 (/home/runner/work/application/application)
      |2026-12-20T12:00:01.0000000Z error: unused import: `std::collections::BTreeMap`
      |2026-12-20T12:00:01.0000000Z  --> src/api.rs:8:5
      |2026-12-20T12:00:01.0000000Z   |
      |2026-12-20T12:00:01.0000000Z 8 | use std::collections::BTreeMap;
      |2026-12-20T12:00:01.0000000Z   |     ^^^^^^^^^^^^^^^^^^^^^^^^^^
      |2026-12-20T12:00:01.0000000Z   |
      |2026-12-20T12:00:01.0000000Z   = note: `-D unused-imports` implied by `-D warnings`
      |2026-12-20T12:00:01.0000000Z   = help: to override `-D warnings` add `#[allow(unused_imports)]`
      |2026-12-20T12:00:01.0000000Z
      |2026-12-20T12:00:01.0000000Z error[E0282]: type annotations needed
      |2026-12-20T12:00:01.0000000Z   --> src/api.rs:20:14
      |2026-12-20T12:00:01.0000000Z    |
      |2026-12-20T12:00:01.0000000Z 20 |             .invoke(ItemEntity, request.path("itemId"), "get", 7u8)
      |2026-12-20T12:00:01.0000000Z    |              ^^^^^^ cannot infer type of the type parameter `R` declared on the method `invoke`
      |2026-12-20T12:00:01.0000000Z    |
      |2026-12-20T12:00:01.0000000Z help: consider specifying the generic arguments
      |2026-12-20T12:00:01.0000000Z    |
      |2026-12-20T12:00:01.0000000Z 20 |             .invoke::<item_entity::ItemEntity, ankka::components::kinds::EventSourced, R, u8>(ItemEntity, request.path("itemId"), "get", 7u8)
      |2026-12-20T12:00:01.0000000Z    |                    ++++++++++++++++++++++++++++++++++++++++++++++++++++++++++++++++++++++++++
      |2026-12-20T12:00:01.0000000Z
      |2026-12-20T12:00:01.0000000Z For more information about this error, try `rustc --explain E0282`.
      |2026-12-20T12:00:01.0000000Z error: could not compile `application` (lib) due to 2 previous errors
      |2026-12-20T12:00:01.0000000Z warning: build failed, waiting for other jobs to finish...
      |2026-12-20T12:00:01.0000000Z error: could not compile `application` (lib test) due to 2 previous errors
      |2026-12-20T12:00:04.0000000Z ##[error]Process completed with exit code 101.
      |""".stripMargin

  // What `cargo test` printed for one failing assertion.
  private val testLog =
    """2026-12-20T12:00:01.0000000Z      Running tests/item.rs (target/debug/deps/item-dcd8082ffc471bf4)
      |2026-12-20T12:00:01.0000000Z
      |2026-12-20T12:00:01.0000000Z running 3 tests
      |2026-12-20T12:00:01.0000000Z test nothing_received_is_refused ... ok
      |2026-12-20T12:00:01.0000000Z test received_stock_is_kept ... ok
      |2026-12-20T12:00:01.0000000Z test the_api_answers_from_the_entity_behind_it ... FAILED
      |2026-12-20T12:00:01.0000000Z
      |2026-12-20T12:00:01.0000000Z failures:
      |2026-12-20T12:00:01.0000000Z
      |2026-12-20T12:00:01.0000000Z ---- the_api_answers_from_the_entity_behind_it stdout ----
      |2026-12-20T12:00:01.0000000Z
      |2026-12-20T12:00:01.0000000Z thread 'the_api_answers_from_the_entity_behind_it' panicked at tests/item.rs:38:5:
      |2026-12-20T12:00:01.0000000Z assertion `left == right` failed
      |2026-12-20T12:00:01.0000000Z   left: 2
      |2026-12-20T12:00:01.0000000Z  right: 3
      |2026-12-20T12:00:01.0000000Z note: run with `RUST_BACKTRACE=1` environment variable to display a backtrace
      |2026-12-20T12:00:01.0000000Z
      |2026-12-20T12:00:01.0000000Z
      |2026-12-20T12:00:01.0000000Z failures:
      |2026-12-20T12:00:01.0000000Z     the_api_answers_from_the_entity_behind_it
      |2026-12-20T12:00:01.0000000Z
      |2026-12-20T12:00:01.0000000Z test result: FAILED. 2 passed; 1 failed; 0 ignored; 0 measured; 0 filtered out; finished in 0.00s
      |2026-12-20T12:00:01.0000000Z
      |2026-12-20T12:00:01.0000000Z error: test failed, to rerun pass `-p application --test item`
      |2026-12-20T12:00:02.0000000Z ##[error]Process completed with exit code 101.
      |""".stripMargin

  test("the compiler's errors are kept whole, with file, line and what was expected, timestamps dropped") {
    val out = CheckOutput.excerpt(compileLog)
    assert(out.startsWith("Compiler and lint errors"), out)
    assert(out.contains("error: unused import: `std::collections::BTreeMap`"), out)
    assert(out.contains(" --> src/api.rs:8:5"), out)
    assert(out.contains("error[E0282]: type annotations needed"), out)
    assert(out.contains("cannot infer type of the type parameter `R`"), out)
    assert(out.contains("help: consider specifying the generic arguments"), out)
    assert(!out.contains("2026-12-20T"), out)
    assert(!out.contains("##[group]"), out)
  }

  test("cargo's own summary of a failed compile is left out") {
    val out = CheckOutput.excerpt(compileLog)
    assert(!out.contains("could not compile"), out)
    assert(!out.contains("waiting for other jobs"), out)
    assert(!out.contains("rustc --explain"), out)
  }

  test("a diagnostic reported for the library and again for its tests is shown once") {
    val twice = compileLog + compileLog
    val out   = CheckOutput.excerpt(twice)
    assertEquals("error\\[E0282\\]".r.findAllIn(out).length, 1, out)
  }

  test("a failing test is named with where it panicked and what it compared") {
    val out = CheckOutput.excerpt(testLog)
    assert(out.startsWith("Failing tests"), out)
    assert(out.contains("---- the_api_answers_from_the_entity_behind_it stdout ----"), out)
    assert(out.contains("panicked at tests/item.rs:38:5"), out)
    assert(out.contains("  left: 2"), out)
    assert(out.contains(" right: 3"), out)
    assert(out.contains("test result: FAILED. 2 passed; 1 failed"), out)
    assert(out.contains("error: test failed, to rerun pass `-p application --test item`"), out)
    assert(!out.contains("received_stock_is_kept"), out)
    assert(!out.contains("RUST_BACKTRACE"), out)
  }

  test("with neither, the end of the log") {
    val out = CheckOutput.excerpt("info: syncing channel updates for '1.99.1'\nrustup could not reach the server\n##[error]Process completed with exit code 1.\n")
    assert(out.startsWith("The end of the log"), out)
    assert(out.contains("rustup could not reach the server"), out)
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
    val long = (1 to 400).map(i => s"error[E0308]: mismatched types\n --> src/x.rs:$i:1\n  = note: line $i\n").mkString("\n")
    val out  = CheckOutput.excerpt(long, limit = 1000)
    assert(out.length <= 1000, out.length.toString)
    assert(out.contains("cut from the middle"), out)
    assert(out.contains("src/x.rs:1:1"), out.take(200))
    assert(out.contains("line 400"), out.takeRight(200))
  }
