// What the guard test refuses. PROTECTED: part of the forge's template; the agent cannot change it.
//
// Run over the service's registry in every CI run (forge/test/guard.test.ts), so a commit with a route
// outside the access check has no image. The forge repeats the route checks as a probe against the
// proving copy, because a test proves what the source says and the probe proves what the service does.
import type { Registry } from "ankka"
import { api, madeByApi } from "./access.ts"
import { madeByTopic, topicPrefix } from "./topics.ts"

/** The forge's own endpoint, the one exception to the route rules. */
export const FORGE_PREFIX = "/_forge"

function sameAcl(a: unknown, b: unknown): boolean {
  return JSON.stringify(a) === JSON.stringify(b)
}

/** Every way the registry breaks the rules in contracts/application-template.md, naming the route or component. */
export function guardProblems(registry: Registry, forgeEndpoint: unknown): string[] {
  const problems: string[] = []
  for (const endpoint of registry.endpoints.values()) {
    const isForge = endpoint.cls === forgeEndpoint
    if (!isForge && (endpoint.prefix === FORGE_PREFIX || endpoint.prefix.startsWith(`${FORGE_PREFIX}/`))) {
      problems.push(`endpoint '${endpoint.id}' claims the prefix ${FORGE_PREFIX}, which is the forge's`)
      continue
    }
    if (isForge) continue
    if (!sameAcl(endpoint.acl, api.acl)) {
      problems.push(`endpoint '${endpoint.id}' declares its own ACL; every endpoint declares api.acl from forge/access.ts`)
    }
    for (const [routeId, route] of endpoint.routes) {
      const where = `route '${routeId}' (${route.method} ${endpoint.prefix}${route.template}) of '${endpoint.id}'`
      if (route.acl !== undefined) problems.push(`${where} declares an ACL of its own; routes inherit api.acl`)
      if (!madeByApi(route)) problems.push(`${where} was not made by api.get/post/put/patch/del/sse from forge/access.ts`)
    }
  }
  const prefix = topicPrefix()
  for (const component of registry.components.values()) {
    const names: string[] = []
    if ((component.kind === "view" || component.kind === "consumer") && "topic" in component.source) names.push(component.source.topic)
    if (component.kind === "consumer" && component.producesTo !== undefined) names.push(component.producesTo)
    for (const name of names) {
      if (!madeByTopic(name)) problems.push(`component '${component.id}' names topic '${name}' directly; use topic("…") from forge/topics.ts`)
      else if (prefix !== "" && !name.startsWith(prefix)) problems.push(`component '${component.id}' names topic '${name}' without this deployment's prefix`)
    }
  }
  return problems
}
