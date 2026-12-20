package forge.domain

import ankka.agent.Json

/** A small, valid purpose to vary in tests: request 1 of the reference journey. */
object Samples:

  val receive = Operation("receive-stock", "POST", "/items/{itemId}/stock", "changes", does = "Adds stock.")
  val getItem = Operation("get-item", "GET", "/items/{itemId}", "reads", does = "An item's stock.")
  val list    = Operation("list-items", "GET", "/items", "reads", does = "Every item.")
  val low     = Operation("low-stock", "GET", "/low-stock", "reads", does = "Items below a level.")

  def call(as: String, op: String, params: Map[String, String] = Map.empty, body: Option[Json] = None)(
      expect: Expect
  ): CheckStep =
    CheckStep(as = Some(as), call = Some(op), params = Some(params), body = body, expect = Some(expect))

  val receiveThenRead: Check = Check(
    "receive-then-read",
    "Received stock can be read back",
    Vector(
      call("alice", "receive-stock", Map("itemId" -> "${run}-widget"), Some(Json.obj("quantity" -> Json.num(5))))(
        Expect(204)
      ),
      call("alice", "get-item", Map("itemId" -> "${run}-widget"))(
        Expect(200, Some(ExpectBody(equals = Some(Json.obj("id" -> Json.str("${run}-widget"), "stock" -> Json.num(5))))))
      )
    )
  )

  val lowListing: Check = Check(
    "low-stock-listing",
    "An item below the level is listed",
    Vector(
      call("bob", "receive-stock", Map("itemId" -> "${run}-bolt"), Some(Json.obj("quantity" -> Json.num(1))))(Expect(204)),
      call("bob", "low-stock")(
        Expect(200, Some(ExpectBody(includes = Some(Json.obj("id" -> Json.str("${run}-bolt"))))), eventually = Some(10))
      )
    )
  )

  val stock: Purpose = Purpose(
    revision = 1,
    summary = "Runs the stock room for a small shop.",
    operations = Vector(receive, getItem, list, low),
    records = Vector(RecordKind("item", "get-item", "list-items", "itemId")),
    checks = Vector(receiveThenRead, lowListing)
  )
