// test/item.test.ts
import { test } from "node:test"
import assert from "node:assert/strict"
import { EventSourcedTestKit } from "ankka/testkit"
import { ItemEntity } from "../src/itemEntity.ts"

test("received stock is kept", async () => {
  const kit = EventSourcedTestKit.of(ItemEntity, "widget")
  await kit.call(ItemEntity.handlers.receive, { quantity: 5 })
  assert.deepEqual((await kit.call(ItemEntity.handlers.get)).reply, { id: "widget", stock: 5 })
})
