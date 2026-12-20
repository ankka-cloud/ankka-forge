# Contract: the application repository

The application is one TypeScript ankka service in one GitHub repository. The core creates the
repository from a template it carries, and is the only thing that ever writes to it. This
contract fixes what is in the repository, which parts the agent may write, and what the fixed
parts promise to the core. Reasons are in [research.md](../research.md) R3, R6, R7 and R12.

## Layout

`P` protected: written by the core from its template, never by the agent. `A` agent: the only
paths the agent's tools accept. `C` core: written by the core for each change.

| Path | Owner | What it is |
|---|---|---|
| `.github/workflows/ci.yml` | P | Type-check, test, then build and push the image. The only workflow. |
| `forge/access.ts` | P | The access check and the route builders the agent must use. |
| `forge/main.ts` | P | The entry point. Registers `src/components.ts` and the `/_forge` endpoint. |
| `forge/topics.ts` | P | `topic(name)`: the topic name for this deployment. |
| `forge/test/guard.test.ts` | P | Fails the build when any route is outside the access check. |
| `forge/test/access.test.ts` | P | The access check's own tests. |
| `package.json`, `package-lock.json` | P | Fixed dependencies: `ankka`, and the test tooling. |
| `tsconfig.json`, `Dockerfile`, `.dockerignore`, `.gitignore`, `docker-compose.yml` | P | As the platform's template, with `forge/` added to the image and the type-check. |
| `service.json` | P | A descriptor a person can deploy by hand. The core does not use it. |
| `README.md` | P | How to test, run and deploy by hand, and what `forge/` is. |
| `PURPOSE.md` | C | The purpose this version was built to, and its acceptance checks, as text. |
| `src/components.ts` | A | `export const components = [...]`: every component class. |
| `src/**` | A | The application. |
| `test/**` | A | The application's own tests. |

There is no deploy workflow and no deploy credential in the repository. The core deploys.

## Branches and history

- `main` always holds the source of the running version. It moves only by fast-forward, and only
  when a change is done.
- `change/<changeId>` holds the work of one change, branched from `main`. A failed or cancelled
  change leaves its branch as it was.
- The first commit on a change branch is the core's and records the proposed purpose in
  `PURPOSE.md`. Every later commit is one edit by the agent, with the agent's message and a
  trailer `Forge-Edit: <changeId>.<n>`.

## `ci.yml`

Runs on every push to any branch. No inputs, no secrets beyond the job's own `GITHUB_TOKEN`.

1. Job `test`: `npm ci`, `npm run typecheck`, `npm test`. `npm test` runs `forge/test/**` and
   `test/**`, including the integration test that starts the real sidecar.
2. Job `image`, needs `test`, permissions `packages: write`: build and push
   `ghcr.io/<owner>/<repository>:<commit sha>`.

The core identifies a run by the commit's SHA. A commit is deployable when its run concluded
`success`; its image is the one tagged with its SHA.

## `forge/access.ts`

What the agent uses. The route builders have the signatures of the SDK's own, so nothing else
about writing an endpoint changes.

```ts
import { api, who } from "../forge/access.ts"

export class ItemEndpoint extends Endpoint {
  static readonly prefix = "/items"
  static readonly acl = api.acl
  static readonly routes = {
    getItem: api.get("/{id}", Item, (ep: ItemEndpoint, req) => ...),
    receive: api.post("/{id}/stock", Receive, Done, (ep: ItemEndpoint, req, body) => ...),
    lookUp:  api.get("/{code}/target", s.string, (ep, req) => ..., { changes: true }),
  }
}
```

- `api.acl`: the one ACL every endpoint declares. It admits the installation's gateway and the
  core, and nothing else.
- `api.get`, `api.post`, `api.put`, `api.patch`, `api.del`, `api.sse`: wrap the handler so that
  it runs only after the access check has passed.
- `{ changes: true }` on a `get` or `sse` route marks a route that reads by its method and
  changes something. It must be set for every operation the purpose marks as changing.
- `who()`: the caller of the current request, `{ subject, name, kind }`, where `kind` is
  `"person"`, `"stand-in"` or `"core"`. `subject` is stable for a person and is what the
  application stores when something belongs to someone.

### The decision

The check reads the caller the platform established from the connection (`req.caller`), never a
header alone, to decide which rule applies.

| Caller | Mode | Rule | Otherwise |
|---|---|---|---|
| Gateway (a person, from outside) | `running` | A bearer token that verifies against `FORGE_JWKS`, with issuer `FORGE_ISSUER`, audience `FORGE_AUDIENCE`, not expired, and the role `FORGE_APPLICATION_ROLE`. `who()` is that person. | `401` without a valid token, `403` without the role |
| Gateway | `proving` | Never. The proving copy is not exposed; this is the answer if it ever were. | `403` |
| The core | `running` | Routes that read only: `get` and `sse` without `changes`. `who()` is the core. | `403` |
| The core, with `x-forge-stand-in: <name>` | `running` | Never. | `403` |
| The core, with `x-forge-stand-in: <name>` | `proving` | Every route. `who()` is the stand-in user of that name. | |
| The core, without it | `proving` | Routes that read only. | `403` |
| The core, with `x-forge-probe` | either | Never. Answered as a caller with no token. | `401` |
| Any other service | either | Never. | `403` |
| A local caller (tests, `docker compose`) | `local` | `x-forge-stand-in: <name>` names the caller; without it, `401`. | |

`forge/main.ts` refuses to start in a cluster with no `FORGE_MODE`, so `local` cannot be reached
on a deployed service.

### Environment

Set by the core in the descriptor it applies. None is a secret.

| Variable | Value |
|---|---|
| `FORGE_MODE` | `running` or `proving` |
| `FORGE_PROJECT`, `FORGE_CORE` | The project and service name of the core |
| `FORGE_ISSUER`, `FORGE_AUDIENCE`, `FORGE_APPLICATION_ROLE` | What a person's token must carry |
| `FORGE_JWKS` | The identity provider's public keys, as JSON |
| `FORGE_TOPIC_PREFIX` | Empty when running; `proving.<epoch>.` on the proving copy |

The application's model key and broker address are also in the descriptor, the key by reference
to a Secret the operator made. They reach the sidecar, not the process.

## `forge/main.ts` and `/_forge`

`main.ts` registers everything in `components` and one endpoint of its own, admitted to the core
alone:

- `GET /_forge/spec` answers what this version offers:

```json
{
  "template": "1",
  "sdk": "0.9.1",
  "routes": [ { "method": "GET", "path": "/items/{id}", "streaming": false, "changes": false } ],
  "components": [ { "id": "item", "kind": "event-sourced-entity" } ],
  "topics": { "consumes": ["proving.3.deliveries"], "produces": ["proving.3.shipments"] }
}
```

The core uses it to probe every route (FR-027a), to confirm that the routes match the
operations in the purpose, and to learn which topics the proving copy uses.

## `forge/topics.ts`

```ts
static readonly topic = topic("deliveries")       // "deliveries" running, "proving.3.deliveries" proving
```

A topic named any other way is the same topic on both deployments, which FR-029a forbids. The
guard test refuses a component whose `topic` or `producesTo` does not start with
`FORGE_TOPIC_PREFIX` when one is set.

## `forge/test/guard.test.ts`

Builds the service's registry without starting it, and fails, naming the route or component,
when:

- an endpoint other than the protected `/_forge` one has an ACL that is not `api.acl`, or has a
  route that declares an ACL of its own;
- a route of such an endpoint has a handler that was not made by a builder in `forge/access.ts`;
- an endpoint in `components` claims the prefix `/_forge`;
- a topic name was not made by `topic()`.

The `/_forge` endpoint is the one exception to the first two: its declared ACL admits the core
alone, and it has no person to check. The core's probe does not call its routes.

It runs in every CI run and cannot be changed by the agent, so a commit that fails it has no
image. The core repeats the first two as a probe against the proving copy, because a test proves
what the source says and the probe proves what the deployed service does.

## What the core confirms before deploying a commit

1. The commit's CI run concluded `success`.
2. Every protected path in the commit's tree has the blob the template has (compared by blob
   SHA through the Git tree, one request).
3. Nothing outside the agent's paths differs from `main` other than `PURPOSE.md`.

A commit that fails 2 or 3 cannot have been made by the agent's tools, which refuse those paths;
the check is there so that the guarantee does not rest on the tools alone.
