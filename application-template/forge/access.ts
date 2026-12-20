// The access check. PROTECTED: this file is part of the forge's template and the agent cannot change
// it (contracts/application-template.md). Every endpoint the application has declares `api.acl` and
// builds its routes with the builders below, which run this check before the handler. A guard test
// (forge/test/guard.test.ts) fails the build when a route was made any other way, and the forge probes
// every route of every version before it runs.
//
// Why the check is here and not in `acl`: a TypeScript ACL can only be one of four declared values, and
// the one meant for signed-in people answers 503 because the platform has no verifier for a service's
// own users. So the person's token is verified here, from the `Authorization` header, against the
// identity provider's keys the forge puts in FORGE_JWKS.
import { AsyncLocalStorage } from "node:async_hooks"
import { createPublicKey, verify, type JsonWebKey, type KeyObject } from "node:crypto"
import {
  Acl,
  Callers,
  HttpProblem,
  del as sdkDel,
  get as sdkGet,
  patch as sdkPatch,
  post as sdkPost,
  put as sdkPut,
  sse as sdkSse,
  type Caller,
  type Params,
  type RequestContext,
  type RouteRef,
  type Schema,
  type Shape,
} from "ankka"

/** Who is calling the current request, as the access check established it. */
export interface Who {
  /** Stable for a person: what the application stores when something belongs to someone. */
  readonly subject: string
  readonly name: string | null
  /** A person signed in; a stand-in user the forge checks with; or the forge itself, reading. */
  readonly kind: "person" | "stand-in" | "core"
}

export type Mode = "running" | "proving" | "local"

/** What the check reads from the environment. Read once, at start. */
export interface AccessEnv {
  readonly mode: Mode
  readonly project: string
  readonly core: string
  readonly issuer: string
  readonly audience: string
  readonly role: string
  readonly jwks: string
}

const STAND_IN = "x-forge-stand-in"
const PROBE = "x-forge-probe"

export function accessEnv(env: NodeJS.ProcessEnv = process.env): AccessEnv {
  const mode = (env.FORGE_MODE ?? "local") as Mode
  if (mode !== "running" && mode !== "proving" && mode !== "local") throw new Error(`FORGE_MODE '${mode}' is not running, proving or local`)
  return {
    mode,
    project: env.FORGE_PROJECT ?? "",
    core: env.FORGE_CORE ?? "forge",
    issuer: env.FORGE_ISSUER ?? "",
    audience: env.FORGE_AUDIENCE ?? "",
    role: env.FORGE_APPLICATION_ROLE ?? "",
    jwks: env.FORGE_JWKS ?? '{"keys":[]}',
  }
}

let current: AccessEnv = accessEnv()

/** For tests: the check as if started with this environment. */
export function useAccessEnv(env: AccessEnv): void {
  current = env
  keys = undefined
}

// ── the decision ────────────────────────────────────────────────────────────────────────────────────

/** What a route is, as far as the check cares. */
export interface RouteFacts {
  readonly method: string
  readonly changes: boolean
}

export type Decision = { readonly allow: Who } | { readonly status: 401 | 403; readonly message: string }

function refuse(status: 401 | 403, message: string): Decision {
  return { status, message }
}

function readsOnly(route: RouteFacts): boolean {
  return route.method === "GET" && !route.changes
}

function isCore(caller: Caller, env: AccessEnv): boolean {
  return caller.kind === "service" && caller.name === env.core && (env.project === "" || caller.project === env.project)
}

/**
 * The decision table in contracts/application-template.md, row for row. It reads the caller the
 * platform established from the connection, never a header alone, to decide which row applies.
 */
export function decide(
  caller: Caller,
  header: (name: string) => string | null,
  route: RouteFacts,
  env: AccessEnv = current,
  nowSeconds: number = Date.now() / 1000,
): Decision {
  if (caller.kind === "service" && isCore(caller, env)) {
    if (header(PROBE) !== null) return refuse(401, "no credentials")
    const standIn = header(STAND_IN)
    if (standIn !== null) {
      if (env.mode !== "proving") return refuse(403, "stand-in users are honoured by the proving copy only")
      const name = standIn.trim()
      if (!/^[A-Za-z0-9_.-]{1,64}$/.test(name)) return refuse(403, "a stand-in user's name is 1 to 64 letters, digits, '.', '_' or '-'")
      return { allow: { subject: `stand-in:${name}`, name, kind: "stand-in" } }
    }
    if (readsOnly(route)) return { allow: { subject: "forge", name: "forge", kind: "core" } }
    return refuse(403, "the forge may only read")
  }
  if (caller.kind === "gateway") {
    if (env.mode !== "running") return refuse(403, "the proving copy is not for people")
    return person(header("authorization"), env, nowSeconds)
  }
  if (caller.kind === "local") {
    if (env.mode !== "local") return refuse(403, "not permitted")
    if (header(PROBE) !== null) return refuse(401, "no credentials")
    const standIn = header(STAND_IN)
    if (standIn === null) return refuse(401, `name the caller with ${STAND_IN}`)
    return { allow: { subject: `stand-in:${standIn.trim()}`, name: standIn.trim(), kind: "stand-in" } }
  }
  return refuse(403, "not permitted")
}

// ── a person's token ────────────────────────────────────────────────────────────────────────────────

let keys: Map<string, KeyObject> | undefined

function keyFor(kid: string | undefined, env: AccessEnv): KeyObject | undefined {
  if (keys === undefined) {
    keys = new Map()
    try {
      const set = JSON.parse(env.jwks) as { keys?: (JsonWebKey & { kid?: string; use?: string })[] }
      for (const jwk of set.keys ?? []) {
        if (jwk.kty !== "RSA" || (jwk.use !== undefined && jwk.use !== "sig")) continue
        keys.set(jwk.kid ?? "", createPublicKey({ key: jwk, format: "jwk" }))
      }
    } catch {
      keys = new Map()
    }
  }
  if (kid !== undefined) return keys.get(kid)
  return keys.size === 1 ? [...keys.values()][0] : undefined
}

function decodePart(part: string): Record<string, unknown> | undefined {
  try {
    const value: unknown = JSON.parse(Buffer.from(part, "base64url").toString("utf8"))
    return typeof value === "object" && value !== null ? (value as Record<string, unknown>) : undefined
  } catch {
    return undefined
  }
}

function person(authorization: string | null, env: AccessEnv, now: number): Decision {
  const unauthenticated = refuse(401, "sign in, and send your token as 'Authorization: Bearer <token>'")
  if (authorization === null || !/^bearer\s+/i.test(authorization)) return unauthenticated
  const token = authorization.replace(/^bearer\s+/i, "").trim()
  const parts = token.split(".")
  if (parts.length !== 3) return unauthenticated
  const header = decodePart(parts[0]!)
  const claims = decodePart(parts[1]!)
  if (header === undefined || claims === undefined || header.alg !== "RS256") return unauthenticated
  const key = keyFor(typeof header.kid === "string" ? header.kid : undefined, env)
  if (key === undefined) return unauthenticated
  const signed = verify("RSA-SHA256", Buffer.from(`${parts[0]}.${parts[1]}`), key, Buffer.from(parts[2]!, "base64url"))
  if (!signed) return unauthenticated
  const skew = 60
  if (claims.iss !== env.issuer) return unauthenticated
  const aud = claims.aud
  if (!(aud === env.audience || (Array.isArray(aud) && aud.includes(env.audience)))) return unauthenticated
  if (typeof claims.exp !== "number" || claims.exp + skew < now) return unauthenticated
  if (typeof claims.nbf === "number" && claims.nbf - skew > now) return unauthenticated
  if (claims.typ !== undefined && claims.typ !== "Bearer") return unauthenticated
  if (typeof claims.sub !== "string" || claims.sub === "") return unauthenticated
  const realm = claims.realm_access as { roles?: unknown } | undefined
  const roles = Array.isArray(realm?.roles) ? (realm.roles as unknown[]) : []
  if (!roles.includes(env.role)) return refuse(403, "you do not have the role that uses this application")
  const name = typeof claims.name === "string" ? claims.name : typeof claims.preferred_username === "string" ? claims.preferred_username : null
  return { allow: { subject: claims.sub, name, kind: "person" } }
}

// ── who is calling ──────────────────────────────────────────────────────────────────────────────────

const calling = new AsyncLocalStorage<Who>()

/** The caller of the current request. Only inside a route made by `api`. */
export function who(): Who {
  const w = calling.getStore()
  if (w === undefined) throw new Error("who() is only available inside a route made by `api` from forge/access.ts")
  return w
}

// ── the route builders ──────────────────────────────────────────────────────────────────────────────

/** Options on a route: schemas narrowing path parameters, and whether a GET or SSE route changes something. */
export interface ApiRouteOptions<PS extends Readonly<Record<string, Schema>> = {}> {
  readonly params?: PS
  /** Set on a GET or SSE route that changes something. The purpose marks the same operation `changes`. */
  readonly changes?: boolean
}

type MaybePromise<T> = T | Promise<T>
type NoBodyRun<Ep, T extends string, PS, R> = (self: Ep, request: RequestContext<Params<T, PS>>) => MaybePromise<R>
type BodyRun<Ep, T extends string, PS, B, R> = (self: Ep, request: RequestContext<Params<T, PS>>, body: B) => MaybePromise<R>

const made = new WeakSet<object>()
const changing = new WeakMap<object, boolean>()

/** Whether a route was made by a builder here. Used by the guard and the spec; not by the agent. */
export function madeByApi(route: object): boolean {
  return made.has(route)
}

/** Whether a route was marked as changing something. A POST, PUT, PATCH or DELETE always is. */
export function routeChanges(route: RouteRef<any, any, any, any>): boolean {
  return route.method !== "GET" || changing.get(route) === true
}

function guarded(method: string, changes: boolean, run: (...args: any[]) => any): (...args: any[]) => any {
  const facts: RouteFacts = { method, changes }
  return (self: unknown, request: RequestContext, body: unknown) => {
    const decision = decide(request.caller, (name) => request.headers.get(name), facts)
    if ("status" in decision) throw new HttpProblem(decision.status, decision.message)
    return calling.run(decision.allow, () => run(self, request, body))
  }
}

function record<R extends object>(route: R, changes: boolean): R {
  made.add(route)
  changing.set(route, changes)
  return route
}

function sdkOptions(options: ApiRouteOptions<any> | undefined): any {
  // Only `params` reaches the SDK: a route made here never states an ACL of its own.
  return options?.params === undefined ? {} : { params: options.params }
}

type WithBody = {
  <Ep, T extends string, B, R, PS extends Readonly<Record<string, Schema>> = {}>(
    template: T,
    body: Shape<B>,
    reply: Shape<R>,
    run: BodyRun<Ep, T, PS, B, R>,
    options?: ApiRouteOptions<PS>,
  ): RouteRef<Ep, Params<T, PS>, B, R>
  <Ep, T extends string, R, PS extends Readonly<Record<string, Schema>> = {}>(
    template: T,
    reply: Shape<R>,
    run: NoBodyRun<Ep, T, PS, R>,
    options?: ApiRouteOptions<PS>,
  ): RouteRef<Ep, Params<T, PS>, undefined, R>
}

function withBody(method: string, sdk: (...args: any[]) => any): WithBody {
  return ((template: string, a: any, b: any, c?: any, d?: any) => {
    if (typeof b === "function") {
      const options = c as ApiRouteOptions<any> | undefined
      return record(sdk(template, a, guarded(method, true, b), sdkOptions(options)), true)
    }
    const options = d as ApiRouteOptions<any> | undefined
    return record(sdk(template, a, b, guarded(method, true, c), sdkOptions(options)), true)
  }) as WithBody
}

export const api = Object.freeze({
  /** The one ACL every endpoint declares: the installation's gateway and the forge, nothing else. */
  acl: Acl.allowCallers(Callers.internet, Callers.service(current.core)),

  get<Ep, T extends string, R, PS extends Readonly<Record<string, Schema>> = {}>(
    template: T,
    reply: Shape<R>,
    run: NoBodyRun<Ep, T, PS, R>,
    options?: ApiRouteOptions<PS>,
  ): RouteRef<Ep, Params<T, PS>, undefined, R> {
    const changes = options?.changes === true
    return record(sdkGet(template, reply, guarded("GET", changes, run) as NoBodyRun<Ep, T, PS, R>, sdkOptions(options)), changes)
  },

  post: withBody("POST", sdkPost),
  put: withBody("PUT", sdkPut),
  patch: withBody("PATCH", sdkPatch),
  del: withBody("DELETE", sdkDel),

  sse<Ep, T extends string, PS extends Readonly<Record<string, Schema>> = {}>(
    template: T,
    run: (self: Ep, request: RequestContext<Params<T, PS>>) => AsyncIterable<string> | Promise<AsyncIterable<string>>,
    options?: ApiRouteOptions<PS>,
  ): RouteRef<Ep, Params<T, PS>, undefined, never> {
    const changes = options?.changes === true
    return record(sdkSse(template, guarded("GET", changes, run) as typeof run, sdkOptions(options)), changes)
  },
})
