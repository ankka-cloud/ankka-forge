---
title: Configuration
description: Every environment variable the core reads, with its default; the two Secrets and their keys; and what the core sets in the descriptors it applies to the application.
kind: reference
related: [deploy/deploy-the-core.md, deploy/identity-provider.md, deploy/github.md]
---

# Configuration

The core is configured entirely by environment variables in its service descriptor. Credentials come
from the Secret `forge-secrets` by `secretKeyRef`. The core reads everything at start-up and refuses to
start, listing every problem at once, when a required value is missing or malformed.

## Required

| Variable | Meaning |
|---|---|
| `FORGE_PROJECT` | The ankka project the core, the application and the proving copy run in |
| `FORGE_GITHUB_OWNER` | The GitHub account or organization the repository is created in |
| `FORGE_GITHUB_REPOSITORY` | The repository's name |
| `FORGE_GITHUB_REGISTRY_USER` | The GitHub user the registry token belongs to |
| `FORGE_ISSUER` | The identity provider's public issuer, as browsers and tokens see it: `https://auth.<base domain>/realms/ankka` |
| `FORGE_PUBLIC_URL` | The core's own address, for the sign-in redirect: `https://forge-<project>.<base domain>` |

## Credentials

Each is set from a key of `forge-secrets` in namespace `ankka-<project>`:

| Variable | Secret key | What | Needs |
|---|---|---|---|
| `FORGE_GITHUB_TOKEN` | `github-token` | Writes the repository and reads its workflow runs | `repo`, `workflow` |
| `FORGE_REGISTRY_TOKEN` | `registry-token` | Given to the installation to pull the application's images | `read:packages` only |
| `FORGE_DEPLOY_TOKEN` | `deploy-token` | The control plane, as a member of the organization | An organization holding nothing but this instance |
| `FORGE_MODEL_KEY` | `model-key` | The core's three agents | An Anthropic API key |
| `FORGE_OIDC_CLIENT_SECRET` | `oidc-client-secret` | The identity provider's `ankka-forge` client | |

None begins `ANTHROPIC_`: the core builds its model provider from `FORGE_MODEL_KEY` itself. Values are
trimmed of surrounding whitespace.

A second Secret, `forge-application`, holds the application's own `model-key`, a different key from the
core's. Only the application's sidecar reads it; the core names it in the descriptors it applies and
never reads it.

## Optional

| Variable | Default | Meaning |
|---|---|---|
| `FORGE_APPLICATION` | `application` | The running application's service name; at most 42 characters |
| `FORGE_PROVING_EPOCH` | `1` | The proving copy is `<application>-proving-<epoch>`; raise by one for an empty one |
| `FORGE_CORE_SERVICE` | `forge` | The core's own service name, which the application's access check admits |
| `FORGE_CONTROL_PLANE` | `https://ankka-controlplane.ankka-controlplane.svc:9000` | The control plane, inside the cluster |
| `FORGE_OIDC_BACKCHANNEL` | `https://ankka-keycloak-service.ankka-auth.svc:8443` | Where the core reaches the identity provider |
| `FORGE_OIDC_CLIENT` | `ankka-forge` | The client id, and the audience tokens must carry |
| `FORGE_BUILDER_ROLE` | `forge-builder` | The realm role that makes a person a builder |
| `FORGE_APPLICATION_ROLE` | `forge-application-user` | The realm role that makes a person an application user |
| `FORGE_ACTORS` | unset | The programs that may call the core for a builder with that builder's token: their client ids, separated by commas, each of letters, digits, `.`, `_` and `-`, at most 64. Unset: none. A name that is not a client id, or is the core's own client, stops the core at start |
| `FORGE_ACTING_SERVICES` | unset | The services of the installation that may read the core for a builder, under a leave the builder gave them: `<project>/<service>`, separated by commas, each part of lower-case letters, digits and `-`, at most 63. Unset: none. An entry that is not a project and a service stops the core at start. Needs [a step at the identity provider](../deploy/identity-provider.md#6-an-acting-service-if-there-is-one) |
| `FORGE_BROKER` | unset | Kafka bootstrap servers. Unset: nothing that needs topics is built |
| `FORGE_MODEL_BUILDER` | `claude-opus-5-5` | The Builder agent's model |
| `FORGE_MODEL_CONVERSATION` | `claude-opus-5-5` | The Conversation agent's model |
| `FORGE_MODEL_JUDGE` | `claude-opus-5-5` | The Judge's model |
| `FORGE_APPLICATION_MODEL` | the platform's default | The model the application's agents use |
| `FORGE_APPLICATION_SECRET` | `forge-application` | The Secret holding the application's `model-key`; `none` when the application has no agents |
| `FORGE_CHANGE_MAX_ATTEMPTS` | `12` | Check runs and provings per change |
| `FORGE_CHANGE_MAX_TOKENS` | `15000000` | Model tokens per change, the judge's included |
| `FORGE_CHANGE_MAX_MINUTES` | `45` | Elapsed minutes per change |
| `FORGE_TURN_MAX_TOOL_CALLS` | `30` | Tool calls per turn |
| `FORGE_TURN_MAX_SECONDS` | `600` | Seconds per turn; must be below 870 |
| `FORGE_SWEEP_SAMPLE` | `25` | Records of each kind read before and after a replacement |
| `FORGE_GITHUB_API` | `https://api.github.com` | GitHub's API base, for GitHub Enterprise |
| `FORGE_WAIT_CHECK_RUN_MINUTES` | `15` | How long to wait for a workflow run to start and finish |
| `FORGE_WAIT_ROLLOUT_MINUTES` | `8` | How long to wait for a deployment to become ready |

A change's limits are fixed when it begins; changing them affects the next change. A turn's time limit
must stay below 870 seconds because the agent call inside it is cut off at the core's ask timeout of 15
minutes.

## What the core sets on the application

The core writes the application's descriptors itself, for the running application and the proving copy.
Nothing in them is a secret:

| Variable | Value |
|---|---|
| `FORGE_MODE` | `running` or `proving` |
| `FORGE_PROJECT`, `FORGE_CORE` | The project, and the core's service name |
| `FORGE_APPLICATION_ROLE` | The role a person's token must carry |
| `ANKKA_AUTH_ISSUERS` | `users`: the one issuer whose tokens the platform verifies for the application |
| `ANKKA_AUTH_USERS_ISSUER`, `ANKKA_AUTH_USERS_AUDIENCE` | What a person's token must name: `FORGE_ISSUER` and `FORGE_OIDC_CLIENT` |
| `ANKKA_AUTH_USERS_JWKS_URL` | Where the platform fetches the identity provider's public keys: under `FORGE_OIDC_BACKCHANNEL` |
| `ANKKA_AUTH_USERS_CA` | The installation's service authority, which that address is trusted by |
| `ANKKA_AUTH_USERS_TYP` | `Bearer`: an access token, not an ID token presented in its place |
| `FORGE_TOPIC_PREFIX` | Empty on the running application; `proving.<epoch>.` on the proving copy |

The application's model key (by reference to `forge-application`), its model, and the broker's address
are also in the descriptor. They and the `ANKKA_AUTH_` variables reach the sidecar and not the
application's process.

## Settings in the core's image

`core/src/main/resources/application.conf` sets two of ankka's own settings, which a descriptor should not
lower:

| Setting | Value | Why |
|---|---|---|
| `ankka.ask-timeout` | `15m` | A turn's model call and the agents' waits on a change's workflow run for minutes |
| `pekko.cluster.sharding.passivation.default-idle-strategy.idle-entity.timeout` | `30m` | An agent waiting on a model call receives no messages and would otherwise be passivated mid-turn |
