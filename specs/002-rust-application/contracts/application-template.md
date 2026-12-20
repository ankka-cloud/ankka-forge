# Contract: The Application Template

What the core and the application's fixed parts agree on. This replaces feature 001's contract of
the same name. The public statement of it is `docs/reference/application-repository.md`; this file
holds what the core's source refers to.

## Layout

Protected: every file of the template but the agent's. The agent's: `src/**` except `src/main.rs`,
and `tests/**`. The core's: `PURPOSE.md`.

## Environment

Read by the application's process:

| Variable | Value |
|---|---|
| `FORGE_MODE` | `running`, `proving`, or `local` outside a cluster |
| `FORGE_PROJECT`, `FORGE_CORE` | The project, and the core's service name |
| `FORGE_APPLICATION_ROLE` | The role a person's token must carry |
| `FORGE_TOPIC_PREFIX` | Empty when running; `proving.<epoch>.` on the proving copy |

Read by the sidecar: `ANKKA_AUTH_ISSUERS=users` and `ANKKA_AUTH_USERS_{ISSUER,JWKS_URL,AUDIENCE,CA,TYP}`.

## Paths

| Path | Open to | Serves |
|---|---|---|
| `<prefix><route>` | a verified token (`Authenticated`) | the route, to a person |
| `/_forge/call<prefix><route>` | the core's service identity | the same handler, to the core and its stand-in users |
| `/_forge/spec` | the core's service identity | the version's routes, components and topics; `template` is `2` |

A route whose path ends in `/` is served under `/_forge/call` without it.

## Calls the core makes

| As | Path | Headers | Expects |
|---|---|---|---|
| Core | `/_forge/call` + path | none | reading routes only |
| Stand-in | `/_forge/call` + path | `x-forge-stand-in: <name>` | every route, on the proving copy only |
| Probe | the route's own path | none | `401` |

## The decision

As `forge/src/access.rs` `decide`, tested row by row in `forge/tests/access.rs`.
