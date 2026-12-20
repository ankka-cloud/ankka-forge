// src/itemRows.ts
import { View, jsonCodec } from "ankka"
import { Item, type ItemEvent } from "./domain.ts"
import { ItemEntity } from "./itemEntity.ts"

export class ItemRows extends View<ItemEvent, Item> {
  static readonly componentId = "item-rows"
  static readonly source = ItemEntity
  static readonly events = ItemEntity.events
  static readonly row = jsonCodec(Item, "item-row")
  onChange(event: ItemEvent) {
    const current = this.row ?? { id: this.subject, stock: 0 }
    return this.effects.updateRow({ ...current, stock: current.stock + event.quantity })
  }
}
