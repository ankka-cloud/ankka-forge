---
title: The application repository
description: What is in the repository an instance creates, which paths are protected and which the agent writes, how branches and commits are used, what the workflow does, and the access check's contract.
kind: reference
languages: [typescript]
related: [concepts/roles-and-access.md, deploy/github.md, contributing/platform-upgrade.md]
---

# The application repository

The application is one TypeScript ankka service in one private GitHub repository, created by the core
from a template it carries and written only by the core. The template is the platform's TypeScript
project template with the forge's fixed parts added under `forge/`. A developer who has never used the
forge can clone it, test it and deploy it by hand by following its README.

## Layout

**P** protected: written by the core from its template, never by the agent. **A** agent: the only paths
the agent's tools accept. **C** core: written by the core for each change.

| Path | Owner | What it is |
|---|---|---|
| `.github/workflows/ci.yml` | P | Type-check, test, then build and push the image. The only workflow |
| `forge/access.ts` | P | The access check and the route builders every route uses |
| `forge/main.ts` | P | The entry point: registers `src/components.ts` and the `/_forge` endpoint |
| `forge/topics.ts` | P | `topic(name)`: the topic name for this deployment |
| `forge/test/guard.test.ts` | P | Fails the build when any route is outside the access check |
| `forge/test/access.test.ts` | P | The access check's own tests |
| `package.json`, `package-lock.json` | P | Fixed dependencies: `ankka` and the test tooling |
| `tsconfig.json`, `Dockerfile`, `.dockerignore`, `.gitignore`, `docker-compose.yml` | P | As the platform's template, with `forge/` added |
| `service.json` | P | A descriptor for deploying by hand; the core does not use it |
| `README.md` | P | How to test, run and deploy by hand |
| `PURPOSE.md` | C | The purpose this version was built to, and its acceptance checks |
| `src/components.ts` | A | `export const components = [...]`: every component class |
| `src/**`, `test/**` | A | The application and its own tests |

There is no deploy workflow and no credential for an installation in the repository.

## Branches and commits

- `main` holds the source of the running version. It moves only by fast-forward, only when a change is
  done.
- `change/<changeId>` holds one change's work, branched from `main`. A failed or cancelled change leaves
  its branch as it was.
- A change's first commit is the core's and records the proposed purpose in `PURPOSE.md`. Every later
  commit is one attempt by the agent, with the agent's message and the trailer `Forge-Edit:
  <changeId>.<n>`.
- The repository's first commits are GitHub's initial commit and the template, `The forge's template`.

## The workflow

On every push to any branch:

1. Job `test`: `npm ci`, `npm run typecheck`, `npm test`. `npm test` runs `forge/test/**` and `test/**`,
   including the integration tests that start Postgres and the real ankka sidecar in Docker.
2. Job `image`, after `test`, with `packages: write`: build and push
   `ghcr.io/<owner>/<repository>:<commit sha>`.

A commit is deployable when its run concluded `success`; its image is the one tagged with its SHA.

## `forge/access.ts`

```ts
import { Endpoint, s } from "ankka"
import { api, who } from "../forge/access.ts"

export class ItemEndpoint extends Endpoint {
  static readonly prefix = "/items"
  static readonly acl = api.acl
  static readonly routes = {
    getItem: api.get("/{id}", Item, (ep: ItemEndpoint, req) => /* ... */),
    receive: api.post("/{id}/stock", Receive, Done, (ep: ItemEndpoint, req, body) => /* ... */),
    lookUp:  api.get("/{code}/target", s.string, (ep: ItemEndpoint, req) => /* ... */, { changes: true }),
  }
}
```

| Export | What it is |
|---|---|
| `api.acl` | The one ACL every endpoint declares. Admits the installation's gateway and the core |
| `api.get`, `api.post`, `api.put`, `api.patch`, `api.del`, `api.sse` | The SDK's route builders, wrapped so the handler runs only after the access check passes |
| `{ changes: true }` | On a `get` or `sse` route that changes something. Required for every operation the purpose marks as changing |
| `who()` | The current caller, `{ subject, name, kind }`; `kind` is `person`, `stand-in` or `core`. `subject` is stable for a person |

### The decision

The check decides from the caller the platform established for the connection, never from a header
alone.

| Caller | Mode | Admitted to | Otherwise |
|---|---|---|---|
| A person, through the gateway | `running` | Every route, with a bearer token that verifies against `FORGE_JWKS`, has issuer `FORGE_ISSUER` and audience `FORGE_AUDIENCE`, has not expired, and carries `FORGE_APPLICATION_ROLE` | `401` without a valid token, `403` without the role |
| A person, through the gateway | `proving` | Nothing: the proving copy is not exposed | `403` |
| The core | either | Routes that only read | `403` |
| The core with `x-forge-stand-in: <name>` | `running` | Nothing | `403` |
| The core with `x-forge-stand-in: <name>` | `proving` | Every route, as that stand-in user | |
| The core with `x-forge-probe` | either | Nothing; answered as a caller with no token | `401` |
| Any other service | either | Nothing | `403` |
| A local caller | `local` | Every route, as the stand-in user named by `x-forge-stand-in` | `401` |

`forge/main.ts` refuses to start in a cluster without `FORGE_MODE`, so `local` cannot be reached on a
deployed service.

## `/_forge/spec`

`forge/main.ts` registers one endpoint of its own, admitted to the core alone:

```json
{
  "template": "1",
  "sdk": "0.22.0",
  "routes": [ { "method": "GET", "path": "/items/{id}", "streaming": false, "changes": false } ],
  "components": [ { "id": "item", "kind": "event-sourced-entity" } ],
  "topics": { "consumes": ["proving.3.deliveries"], "produces": ["proving.3.shipments"] }
}
```

The core uses it to probe every route, to match the routes against the purpose's operations, and to
learn which topics the proving copy uses.

## `forge/topics.ts`

```ts
static readonly topic = topic("deliveries")   // "deliveries" running, "proving.3.deliveries" on the proving copy
```

A topic named any other way would be the same topic on both deployments, so the proving copy would read
the running application's messages. The guard test refuses it.

## `forge/test/guard.test.ts`

Builds the service's registry without starting it and fails, naming the route or component, when an
endpoint other than `/_forge` declares an ACL other than `api.acl`, or a route declares its own; when a
route's handler was not made by a builder from `forge/access.ts`; when an endpoint claims `/_forge`; or
when a topic name was not made by `topic()`. It runs in every workflow run, so a commit that fails it
has no image.
