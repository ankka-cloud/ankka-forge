import { test } from "node:test"
import assert from "node:assert/strict"
import { AnkkaTestKit } from "ankka/testkit"
import { service } from "../forge/main.ts"

test("through the real sidecar: the access check, the routes and the spec", async () => {
  const kit = await AnkkaTestKit.start(service())
  try {
    const anon = await kit.http.get("/items/widget")
    console.log("anonymous", anon.status, anon.text())
    const probe = await kit.http.post("/items/widget/stock", { quantity: 1 }, { "x-forge-probe": "1" })
    console.log("probe", probe.status, probe.text())
    const recv = await kit.http.post("/items/widget/stock", { quantity: 5 }, { "x-forge-stand-in": "alice" })
    console.log("receive", recv.status, recv.text())
    const got = await kit.http.get("/items/widget", { "x-forge-stand-in": "alice" })
    console.log("get", got.status, got.text())
    const spec = await kit.http.get("/_forge/spec")
    console.log("spec", spec.status, spec.text())
    assert.equal(anon.status, 401)
    assert.equal(probe.status, 401)
    assert.equal(recv.status, 204)
    assert.deepEqual(got.json(), { id: "widget", stock: 5 })
    assert.equal(spec.status, 200)
  } finally {
    await kit.stop()
  }
})
