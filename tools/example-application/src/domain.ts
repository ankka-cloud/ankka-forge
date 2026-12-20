// src/domain.ts
import { s, type Infer } from "ankka"
export const Item = s.record("Item", { id: s.string, stock: s.int })
export type Item = Infer<typeof Item>
export const ItemEvent = s.sumType("ItemEvent", { Received: { quantity: s.int } })
export type ItemEvent = Infer<typeof ItemEvent>
export const Receive = s.record("Receive", { quantity: s.int })
export type Receive = Infer<typeof Receive>
