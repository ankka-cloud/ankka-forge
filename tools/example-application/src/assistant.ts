// src/assistant.ts
import { Agent, Endpoint, s, stream, tool } from "ankka"
import { api, who } from "../forge/access.ts"
import { ItemEntity } from "./itemEntity.ts"

export class Assistant extends Agent {
  static readonly componentId = "assistant"
  static readonly tools = {
    stockOf: tool("stock-of", "The stock of one item, by its id.", s.record("StockOf", { itemId: s.string }), async (a: Assistant, input) => {
      const item = await a.client.of(ItemEntity, input.itemId).call(ItemEntity.handlers.get).invoke()
      return `${item.id} has ${item.stock} in stock`
    }),
  }
  static readonly handlers = {
    ask: stream("ask", s.string, (a: Assistant, question) =>
      a.effects
        .systemMessage("You answer questions about the shop's stock. Look an item up with stock-of before answering about it.")
        .userMessage(question)
        .tools("stock-of")
        .thenReply(),
    ),
  }
}

// An agent's answer takes longer than an ordinary route may wait: stream it.
export class AssistantEndpoint extends Endpoint {
  static readonly prefix = "/assistant"
  static readonly acl = api.acl
  static readonly routes = {
    ask: api.sse("/", (ep: AssistantEndpoint, req) =>
      ep.client.of(Assistant, `assistant-${who().subject}`).call(Assistant.handlers.ask).stream(req.query.get("q") ?? ""),
    ),
  }
}
