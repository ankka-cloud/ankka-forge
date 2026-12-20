# application

An [ankka](https://docs.ankka.cloud/) service in TypeScript, run by Node with no build step. It was
written by an ankka-forge instance for the purpose in [`PURPOSE.md`](PURPOSE.md), which also lists the
acceptance checks every version had to pass before it ran.

Needs Node.js 22.22 or later (24 recommended), and Docker for the integration tests and to run it
locally.

## What is here

| Path | What it is |
|---|---|
| `src/` | The application: its components, and `src/components.ts`, the list of every one of them |
| `test/` | The application's own tests |
| `forge/` | The forge's fixed parts: the entry point, the access check every route goes through, topic names, and the tests that hold them. The forge does not let its agent change anything here |
| `PURPOSE.md` | What this version was built to do |
| `.github/workflows/ci.yml` | On every push: type-check, test, then build and push the image `ghcr.io/<owner>/<repository>:<commit>` |

There is no deploy workflow and no credential for an installation in this repository: the forge
instance deploys the images this repository builds.

## Test

```bash
npm ci
npm run typecheck
npm test
```

`npm test` runs `forge/test/` (the access check, and the guard that fails the build if any route is
outside it) and `test/`. Integration tests start Postgres and the ankka sidecar in Docker.

## Who may call it

Every route is built with `api.get`, `api.post` and the rest from `forge/access.ts`, and every endpoint
declares `api.acl`. A request from outside must carry a token from the installation's identity
provider, for a person holding the application-user role:

```bash
curl -H "Authorization: Bearer $TOKEN" https://application-<project>.<base domain>/items/widget
```

The forge's page shows a signed-in person their token. Inside a route, `who()` from `forge/access.ts`
says who is calling.

## Run locally

```bash
docker compose up -d                    # Postgres and the sidecar
npm start                               # this process, on port 9010, where the sidecar finds it
curl -H 'x-forge-stand-in: alice' localhost:9000/items/widget
```

Locally (`FORGE_MODE` unset, outside a cluster) there is no identity provider: the header
`x-forge-stand-in` names the caller instead.

## Deploy by hand

With the [ankka CLI](https://docs.ankka.cloud/get-started/install/) logged in to an installation:

```bash
image=ghcr.io/<owner>/<repository>:<commit>    # pushed by ci.yml
ankka services deploy application "$image" -f service.json
ankka services expose application
```

Set the access check's environment in `service.json`'s `env` first: `FORGE_MODE=running`,
`FORGE_PROJECT`, `FORGE_CORE`, `FORGE_ISSUER`, `FORGE_AUDIENCE`, `FORGE_APPLICATION_ROLE` and
`FORGE_JWKS` (the identity provider's public keys, as JSON). The installation must be able to pull the
image: `ankka projects registry set` with a token that can read packages, or make the package public.
