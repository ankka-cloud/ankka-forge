// The application's entry point. PROTECTED: part of the forge's template; the agent cannot change it.
//
// It registers every component in src/components.ts, which is the agent's, and one endpoint of its own,
// /_forge, which only the forge may call: it tells the forge what this version offers, so the forge can
// probe every route and match them against the purpose. `npm start` runs this file; so does the image.
import { Acl, Ankka, Callers, Endpoint, VERSION, get, s, type Infer, type Registry, type ServiceBuilder } from "ankka"
import { components } from "../src/components.ts"
import { accessEnv, routeChanges } from "./access.ts"
import { FORGE_PREFIX } from "./guard.ts"

/** Which version of the forge's template this is. The forge reads it from /_forge/spec. */
export const TEMPLATE_VERSION = "1"

const SpecRoute = s.record("ForgeRoute", { method: s.string, path: s.string, streaming: s.boolean, changes: s.boolean })
const SpecComponent = s.record("ForgeComponent", { id: s.string, kind: s.string })
const SpecTopics = s.record("ForgeTopics", { consumes: s.list(s.string), produces: s.list(s.string) })
export const Spec = s.record("ForgeSpec", {
  template: s.string,
  sdk: s.string,
  routes: s.list(SpecRoute),
  components: s.list(SpecComponent),
  topics: SpecTopics,
})
export type Spec = Infer<typeof Spec>

let registry: Registry | undefined

/** What this version offers: every route but the forge's own, every component, every topic. */
export function describe(of: Registry): Spec {
  const routes = [...of.endpoints.values()]
    .filter((e) => e.cls !== ForgeEndpoint)
    .flatMap((e) =>
      [...e.routes.values()].map((r) => ({ method: r.method, path: `${e.prefix}${r.template}`, streaming: r.streaming, changes: routeChanges(r) })),
    )
  const consumes: string[] = []
  const produces: string[] = []
  for (const c of of.components.values()) {
    if ((c.kind === "view" || c.kind === "consumer") && "topic" in c.source) consumes.push(c.source.topic)
    if (c.kind === "consumer" && c.producesTo !== undefined) produces.push(c.producesTo)
  }
  return {
    template: TEMPLATE_VERSION,
    sdk: VERSION,
    routes,
    components: [...of.components.values()].filter((c) => !c.id.startsWith("ankka-")).map((c) => ({ id: c.id, kind: c.kind })),
    topics: { consumes, produces },
  }
}

export class ForgeEndpoint extends Endpoint {
  static readonly prefix = FORGE_PREFIX
  static readonly acl = Acl.allowCallers(Callers.service(accessEnv().core))
  static readonly routes = {
    spec: get("/spec", Spec, (): Spec => describe(registry ?? service().validate())),
  }
}

/** The service: the agent's components, then the forge's endpoint. */
export function service(): ServiceBuilder {
  let builder = Ankka.service()
  for (const component of components) builder = builder.register(component as never)
  return builder.register(ForgeEndpoint)
}

function inCluster(env: NodeJS.ProcessEnv): boolean {
  return env.KUBERNETES_SERVICE_HOST !== undefined
}

if (import.meta.main) {
  if (inCluster(process.env) && process.env.FORGE_MODE === undefined) {
    console.error("refusing to start: FORGE_MODE is not set, and this is a cluster")
    process.exit(1)
  }
  const built = service()
  registry = built.validate()
  await built.listen()
}
