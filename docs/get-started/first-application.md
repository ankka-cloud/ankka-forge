---
title: Your first application
description: Give an empty instance its purpose — a stock room — confirm the proposal, follow the change to a running application, and call it with your own token.
kind: tutorial
related: [build/request-a-change.md, build/follow-a-change.md, build/call-the-application.md, concepts/changes.md]
---

# Your first application

This walks an empty instance from its first request to a running application you can call. It needs
an installed instance whose page says it has no purpose ([Install an instance](install.md)), and a
person holding both roles: `forge-builder` to talk to the instance, `forge-application-user` to call
what it builds. It takes about a quarter of an hour, most of it waiting for the repository's workflow.

## 1. Describe what it is for

Open the core's page and sign in. Under **Conversation**, send:

```text
You run the stock room for a small shop. Track stock for items: receive stock for an item, read an
item's stock, and list the items whose stock is below a level I give.
```

The instance reads its purpose, finds it has none, and writes a proposal. That takes up to a minute.
Nothing outside the core exists yet: no repository, no service but `forge`.

## 2. Read the proposal

The reply ends with the proposal, which shows:

- **What it does**: one sentence.
- **Operations**: each route, whether it reads or changes, and what it does. For the stock room:
  receive stock (`POST /items/{itemId}/stock`), read an item (`GET /items/{itemId}`), list every item
  (`GET /items`) and list the items below a level (`GET /low-stock/{level}`).
- **Left out**: anything asked for that it will not build, and why.
- **Acceptance checks**: concrete requests and the answers they must get, for example "receive 5 of
  an item, then read it: 200 with stock 5", and "receive a quantity of 0: 400".

The list of every item is there although the request did not ask for it: every kind of record the
application keeps must have an operation that finds them and one that reads one back, so that the
instance can later be asked what it holds.

If something is wrong, say what in the conversation and the instance writes a new proposal. When it is
right, press **Confirm and build**.

## 3. Follow the change

The page opens the change. Each step appears as it happens, without a reload:

```text
preparing   repository created; template committed; Purpose, revision 1
writing     the agent reads the template and writes src/ and test/
checking    edit ba0cfd1: checks passed                                 (link to the workflow run)
proving     deployed to application-proving-1; probe; 9 acceptance checks
writing     check 'list-shows-received-item' failed: expected …, received 200 []
...
replacing   sweep before; application applied; ready; exposed; sweep after
finishing   main moved to 1b2b883
done
```

A failed check on the proving copy is not the end of the change: the agent is told which check
failed, what was expected and what was received, and tries again, within the change's limits of 12
attempts, 15 million tokens and 45 minutes. You can close the browser; the change goes on, and the page
shows everything that happened when you come back.

When the change is done, the page's **Instance** panel shows the purpose, the running version and
links to the repository and to the application.

## 4. Call the application

Under **Your token**, press **Copy my token**, then call the application at its own address:

```bash
TOKEN=<pasted>
curl -X POST -H "Authorization: Bearer $TOKEN" -H 'content-type: application/json' \
  -d '{"quantity":5}' https://application-<project>.<base domain>/items/widget/stock
curl -H "Authorization: Bearer $TOKEN" https://application-<project>.<base domain>/items/widget
```

```text
{"id":"widget","stock":5}
```

A call with no token is refused with `401`, and one from a person without the application-user role
with `403`. The token lasts five minutes; copy a fresh one when calls start answering `401`.

## 5. Look at what was built

The repository the core created holds the template, a commit recording the purpose, and one commit
per attempt the agent checked:

```text
1b2b883 Bound catalog calls and fall back to the view so receipts never time out
f62baa2 List items from a catalog entity so lists reflect receipts at once
9c92677 Read the receipt body after the access check so unauthenticated callers get 401
ba0cfd1 Add item stock: receive, read, list and low-stock routes
811ae18 Purpose, revision 1
8e2a78d The forge's template
```

`PURPOSE.md` in the repository is the purpose as a person reads it, with every acceptance check.
The project now has three services: `forge`, `application` (exposed) and `application-proving-1`
(not exposed).

## Next

- Tell it more: [Request a change](../build/request-a-change.md). Store a few items first, and they
  are read back around the replacement.
- Ask it about itself: [Asking the instance](../concepts/asking.md).
