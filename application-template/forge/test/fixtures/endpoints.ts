// Endpoints that each break one rule the guard enforces. PROTECTED: part of the forge's template.
import { Acl, Consumer, Endpoint, StartFrom, get, jsonCodec, s } from "ankka"
import { api } from "../../access.ts"
import { topic } from "../../topics.ts"

const Text = s.string

export class Fine extends Endpoint {
  static readonly prefix = "/fine"
  static readonly acl = api.acl
  static readonly routes = { ok: api.get("/", Text, () => "ok") }
}

export class OwnAcl extends Endpoint {
  static readonly prefix = "/own-acl"
  static readonly acl = Acl.allowAll
  static readonly routes = { ok: api.get("/", Text, () => "ok") }
}

export class RouteAcl extends Endpoint {
  static readonly prefix = "/route-acl"
  static readonly acl = api.acl
  static readonly routes = { open: get("/", Text, () => "open", { acl: Acl.allowAll }) }
}

export class Unwrapped extends Endpoint {
  static readonly prefix = "/unwrapped"
  static readonly acl = api.acl
  static readonly routes = { raw: get("/", Text, () => "raw") }
}

export class ClaimsForge extends Endpoint {
  static readonly prefix = "/_forge"
  static readonly acl = api.acl
  static readonly routes = { ok: api.get("/mine", Text, () => "mine") }
}

const Message = s.record("Message", { id: s.string })

export class PlainTopic extends Consumer<{ id: string }, { id: string }> {
  static readonly componentId = "plain-topic"
  static readonly topic = "shipments"
  static readonly startFrom = StartFrom.earliest
  static readonly message = jsonCodec(Message, "message")
  onMessage() {
    return this.effects.done()
  }
}

export class NamedTopic extends Consumer<{ id: string }, { id: string }> {
  static readonly componentId = "named-topic"
  static readonly topic = topic("deliveries")
  static readonly startFrom = StartFrom.earliest
  static readonly message = jsonCodec(Message, "message")
  onMessage() {
    return this.effects.done()
  }
}
