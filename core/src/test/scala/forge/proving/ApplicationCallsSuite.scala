package forge.proving

/** Where a call to the application goes, and what it carries (contracts/application-template.md). */
class ApplicationCallsSuite extends munit.FunSuite:

  test("the core and its stand-in users go in by the forge's own path") {
    assertEquals(ApplicationCalls.target(CallAs.Core, "/items/widget"), "/_forge/call/items/widget")
    assertEquals(ApplicationCalls.target(CallAs.StandIn("alice"), "/items/widget/stock"), "/_forge/call/items/widget/stock")
    assertEquals(ApplicationCalls.target(CallAs.Core, "/items"), "/_forge/call/items")
  }

  test("what the forge's endpoint itself answers is asked for where it is") {
    assertEquals(ApplicationCalls.target(CallAs.Core, "/_forge/spec"), "/_forge/spec")
  }

  test("the probe goes to a route's own path, with nothing") {
    assertEquals(ApplicationCalls.target(CallAs.Probe, "/items/probe"), "/items/probe")
    assertEquals(ApplicationCalls.headers(CallAs.Probe), Nil)
  }

  test("only a stand-in user is named by a header") {
    assertEquals(ApplicationCalls.headers(CallAs.Core), Nil)
    assertEquals(ApplicationCalls.headers(CallAs.StandIn("alice")), Seq("x-forge-stand-in" -> "alice"))
  }
