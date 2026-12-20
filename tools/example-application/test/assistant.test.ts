// test/assistant.test.ts
import { test } from "node:test"
import assert from "node:assert/strict"
import { AgentTestKit, ScriptedModel } from "ankka/testkit"
import { Assistant } from "../src/assistant.ts"

test("the assistant looks an item up before answering", async () => {
  const model = new ScriptedModel().expectToolCall("stock-of", { itemId: "widget" }).expectText("There are 5 widgets.")
  const stub = { of: () => ({ call: () => ({ invoke: async () => ({ id: "widget", stock: 5 }) }) }) }
  const kit = AgentTestKit.of(Assistant, "s1", model, stub as never)
  assert.equal(await kit.ask(Assistant.handlers.ask, "How many widgets?"), "There are 5 widgets.")
  assert.equal(model.remaining, 0)
})
