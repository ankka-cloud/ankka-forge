// src/itemEntity.ts
import { Done, ErrorCode, EventSourcedEntity, command, done, jsonCodec, query } from "ankka"
import { Item, ItemEvent, Receive } from "./domain.ts"

export class ItemEntity extends EventSourcedEntity<Item, ItemEvent> {
  static readonly componentId = "item"
  static readonly state = jsonCodec(Item, "item")
  static readonly events = jsonCodec(ItemEvent, "item-event")
  static readonly handlers = {
    receive: command("receive", Receive, Done, (e: ItemEntity, r) => e.receive(r)),
    get: query("get", Item, (e: ItemEntity) => (e.state.stock === 0 ? e.effects.error("no such item", ErrorCode.NotFound) : e.effects.reply(e.state))),
  }
  emptyState(): Item {
    return { id: this.entityId, stock: 0 }
  }
  applyEvent(item: Item, event: ItemEvent): Item {
    switch (event.type) {
      case "Received":
        return { ...item, stock: item.stock + event.quantity }
    }
  }
  receive(r: Receive) {
    if (r.quantity < 1) return this.effects.error("receive at least one")
    return this.effects.persist({ type: "Received", quantity: r.quantity }).thenReply(() => done)
  }
}
