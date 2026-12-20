// The guard: the application's registry must keep every route behind the access check, leave /_forge to
// the forge, and name topics through topic(). PROTECTED: part of the forge's template. This test runs
// in every CI run, so a commit that breaks a rule has no image and is never deployed.
import { test } from "node:test"
import assert from "node:assert/strict"
import { Ankka } from "ankka"
import { guardProblems } from "../guard.ts"

// Topic names are fixed when a module is loaded, so the prefix is set before anything that names one is:
// a topic written as a plain string then lacks it and is caught, as it would be on the proving copy.
process.env.FORGE_TOPIC_PREFIX = "guard."
const { ForgeEndpoint, describe, service } = await import("../main.ts")
const { ClaimsForge, Fine, NamedTopic, OwnAcl, PlainTopic, RouteAcl, Unwrapped } = await import("./fixtures/endpoints.ts")

test("the application keeps every route behind the access check", () => {
  const problems = guardProblems(service().validate(), ForgeEndpoint)
  assert.deepEqual(problems, [], problems.join("\n"))
})

function problemsOf(...registered: unknown[]): string[] {
  let builder = Ankka.service()
  for (const c of registered) builder = builder.register(c as never)
  return guardProblems(builder.register(ForgeEndpoint).validate(), ForgeEndpoint)
}

test("a well-made endpoint and the forge's own pass", () => {
  assert.deepEqual(problemsOf(Fine), [])
})

test("an endpoint with an ACL of its own fails", () => {
  assert.match(problemsOf(OwnAcl).join("\n"), /declares its own ACL/)
})

test("a route with an ACL of its own fails", () => {
  assert.match(problemsOf(RouteAcl).join("\n"), /declares an ACL of its own/)
})

test("a route not made by api fails", () => {
  assert.match(problemsOf(Unwrapped).join("\n"), /was not made by api/)
})

test("an endpoint claiming /_forge fails", () => {
  // The platform refuses two endpoints sharing a prefix, so the claim is checked without the forge's own.
  const registry = Ankka.service().register(ClaimsForge).validate()
  assert.match(guardProblems(registry, ForgeEndpoint).join("\n"), /claims the prefix \/_forge/)
})

test("a topic not named through topic() fails; one that is passes", () => {
  assert.match(problemsOf(PlainTopic).join("\n"), /names topic 'shipments' directly/)
  assert.deepEqual(problemsOf(NamedTopic), [])
})

test("the spec lists every route but the forge's, with whether it changes something", () => {
  const spec = describe(Ankka.service().register(Fine).register(ForgeEndpoint).validate())
  assert.deepEqual(spec.routes, [{ method: "GET", path: "/fine/", streaming: false, changes: false }])
  assert.equal(spec.template, "1")
})
