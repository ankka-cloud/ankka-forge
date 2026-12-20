// src/api.ts
import { Done, Endpoint, s } from "ankka"
import { api } from "../forge/access.ts"
import { Item, Receive } from "./domain.ts"
import { ItemEntity } from "./itemEntity.ts"
import { ItemRows } from "./itemRows.ts"

export class ItemEndpoint extends Endpoint {
  static readonly prefix = "/items"
  static readonly acl = api.acl
  static readonly routes = {
    list: api.get("/", s.list(Item), (ep: ItemEndpoint) => ep.client.views.all(ItemRows.componentId, Item)),
    get: api.get("/{itemId}", Item, (ep: ItemEndpoint, req) => ep.client.of(ItemEntity, req.params.itemId).call(ItemEntity.handlers.get).invoke()),
    receive: api.post("/{itemId}/stock", Receive, Done, (ep: ItemEndpoint, req, body) =>
      ep.client.of(ItemEntity, req.params.itemId).call(ItemEntity.handlers.receive).invoke(body),
    ),
  }
}
