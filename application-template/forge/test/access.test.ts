// The access check's decision table (contracts/application-template.md), row by row, and the route
// builders around it. PROTECTED: part of the forge's template.
import { test } from "node:test"
import assert from "node:assert/strict"
import { generateKeyPairSync, sign } from "node:crypto"
import { Done, done, Endpoint, s, type Caller } from "ankka"
import { EndpointTestKit } from "ankka/testkit"
import { api, decide, useAccessEnv, who, type AccessEnv, type Decision, type RouteFacts } from "../access.ts"

const { publicKey, privateKey } = generateKeyPairSync("rsa", { modulusLength: 2048 })
const other = generateKeyPairSync("rsa", { modulusLength: 2048 })
const jwk = { ...publicKey.export({ format: "jwk" }), kid: "k1", use: "sig", alg: "RS256" }

const base: AccessEnv = {
  mode: "running",
  project: "shop",
  core: "forge",
  issuer: "https://auth.example/realms/ankka",
  audience: "ankka-forge",
  role: "forge-application-user",
  jwks: JSON.stringify({ keys: [jwk] }),
}
const now = 1_900_000_000

function token(claims: Record<string, unknown>, options: { key?: typeof privateKey; kid?: string; alg?: string } = {}): string {
  const header = Buffer.from(JSON.stringify({ alg: options.alg ?? "RS256", kid: options.kid ?? "k1", typ: "JWT" })).toString("base64url")
  const body = Buffer.from(
    JSON.stringify({
      iss: base.issuer,
      aud: base.audience,
      sub: "u-123",
      exp: now + 300,
      typ: "Bearer",
      name: "Carol",
      realm_access: { roles: [base.role] },
      ...claims,
    }),
  ).toString("base64url")
  const signature = sign("RSA-SHA256", Buffer.from(`${header}.${body}`), options.key ?? privateKey).toString("base64url")
  return `${header}.${body}.${signature}`
}

const read: RouteFacts = { method: "GET", changes: false }
const write: RouteFacts = { method: "POST", changes: true }
const gateway: Caller = { kind: "gateway" }
const core: Caller = { kind: "service", project: "shop", name: "forge" }

function run(caller: Caller, headers: Record<string, string>, route: RouteFacts, env: Partial<AccessEnv> = {}): Decision {
  useAccessEnv({ ...base, ...env })
  const lower = Object.fromEntries(Object.entries(headers).map(([k, v]) => [k.toLowerCase(), v]))
  return decide(caller, (name) => lower[name.toLowerCase()] ?? null, route, { ...base, ...env }, now)
}

function allowed(d: Decision): string {
  assert.ok("allow" in d, `expected to be allowed, got ${JSON.stringify(d)}`)
  return `${d.allow.kind}:${d.allow.subject}`
}

function status(d: Decision): number {
  assert.ok("status" in d, `expected a refusal, got ${JSON.stringify(d)}`)
  return d.status
}

test("a person with the role, through the gateway, on the running application", () => {
  assert.equal(allowed(run(gateway, { authorization: `Bearer ${token({})}` }, write)), "person:u-123")
})

test("a person without a valid token is 401, without the role 403", () => {
  assert.equal(status(run(gateway, {}, read)), 401)
  assert.equal(status(run(gateway, { authorization: "Basic abc" }, read)), 401)
  assert.equal(status(run(gateway, { authorization: `Bearer ${token({}, { key: other.privateKey })}` }, read)), 401)
  assert.equal(status(run(gateway, { authorization: `Bearer ${token({ exp: now - 120 })}` }, read)), 401)
  assert.equal(status(run(gateway, { authorization: `Bearer ${token({ iss: "https://elsewhere" })}` }, read)), 401)
  assert.equal(status(run(gateway, { authorization: `Bearer ${token({ aud: "ankka-controlplane" })}` }, read)), 401)
  assert.equal(allowed(run(gateway, { authorization: `Bearer ${token({ aud: ["x", "ankka-forge"] })}` }, read)), "person:u-123")
  assert.equal(status(run(gateway, { authorization: `Bearer ${token({}, { alg: "HS256" })}` }, read)), 401)
  assert.equal(status(run(gateway, { authorization: `Bearer ${token({}, { kid: "unknown" })}` }, read)), 401)
  assert.equal(status(run(gateway, { authorization: `Bearer ${token({ realm_access: { roles: ["forge-builder"] } })}` }, read)), 403)
})

test("the gateway on the proving copy is refused", () => {
  assert.equal(status(run(gateway, { authorization: `Bearer ${token({})}` }, read, { mode: "proving" })), 403)
})

test("the forge on the running application may only read", () => {
  assert.equal(allowed(run(core, {}, read)), "core:forge")
  assert.equal(status(run(core, {}, write)), 403)
  assert.equal(status(run(core, {}, { method: "GET", changes: true })), 403)
})

test("a stand-in user is honoured by the proving copy only", () => {
  assert.equal(status(run(core, { "x-forge-stand-in": "alice" }, read)), 403)
  assert.equal(allowed(run(core, { "x-forge-stand-in": "alice" }, write, { mode: "proving" })), "stand-in:stand-in:alice")
  assert.equal(status(run(core, { "x-forge-stand-in": "not a name!" }, write, { mode: "proving" })), 403)
})

test("the forge without a stand-in on the proving copy may only read", () => {
  assert.equal(allowed(run(core, {}, read, { mode: "proving" })), "core:forge")
  assert.equal(status(run(core, {}, write, { mode: "proving" })), 403)
})

test("a probe is answered as a caller with no credentials, whatever the route and mode", () => {
  for (const mode of ["running", "proving"] as const) {
    for (const route of [read, write]) {
      assert.equal(status(run(core, { "x-forge-probe": "1", "x-forge-stand-in": "alice" }, route, { mode })), 401)
    }
  }
})

test("any other service is refused, including one with the forge's name in another project", () => {
  assert.equal(status(run({ kind: "service", project: "shop", name: "orders" }, {}, read)), 403)
  assert.equal(status(run({ kind: "service", project: "elsewhere", name: "forge" }, {}, read)), 403)
})

test("a local caller names itself with a stand-in header, in local mode only", () => {
  const local: Caller = { kind: "local" }
  assert.equal(allowed(run(local, { "x-forge-stand-in": "bob" }, write, { mode: "local" })), "stand-in:stand-in:bob")
  assert.equal(status(run(local, {}, read, { mode: "local" })), 401)
  assert.equal(status(run(local, { "x-forge-stand-in": "bob" }, read, { mode: "running" })), 403)
})

// The builders: a route made by `api` runs the check first and sets `who()`.

const Echo = s.record("Echo", { subject: s.string, kind: s.string })

class WhoEndpoint extends Endpoint {
  static readonly prefix = "/who"
  static readonly acl = api.acl
  static readonly routes = {
    me: api.get("/", Echo, () => ({ subject: who().subject, kind: who().kind })),
    poke: api.post("/{id}", Done, () => done),
  }
}

test("a route made by api runs the check and knows who is calling", async () => {
  useAccessEnv({ ...base, mode: "local" })
  const kit = EndpointTestKit.of(WhoEndpoint)
  const me = await kit.get("/who/", { headers: { "x-forge-stand-in": "dana" } })
  assert.equal(me.status, 200, me.text())
  assert.deepEqual(me.json(), { subject: "stand-in:dana", kind: "stand-in" })
  const refused = await kit.post("/who/x")
  assert.equal(refused.status, 401)
})
