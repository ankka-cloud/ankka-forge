# Contract: what the operator supplies

Everything the core is told from outside. Values come in the core's own service descriptor as
`env`. Credentials come by reference to a Kubernetes Secret in the project's namespace, which
the operator creates with cluster access: the platform has no command for it.

## Secret

One Secret, `forge-secrets`, in namespace `ankka-<project>`, read by the core:

| Key | Read as | What | Needs |
|---|---|---|---|
| `github-token` | `FORGE_GITHUB_TOKEN` | Writes the repository and reads its check runs | `repo`, `workflow` |
| `registry-token` | `FORGE_REGISTRY_TOKEN` | Given to the cluster to pull the application's images | `read:packages` only |
| `deploy-token` | `FORGE_DEPLOY_TOKEN` | The control plane, as a member of the organization | An organization that holds nothing but this instance |
| `model-key` | `FORGE_MODEL_KEY` | The core's three agents | |
| `oidc-client-secret` | `FORGE_OIDC_CLIENT_SECRET` | The `ankka-forge` client | |

"Read as" is the environment variable the core's descriptor sets from the key with a
`secretKeyRef`. None of them begins `ANTHROPIC_`: the core builds its model provider from
`FORGE_MODEL_KEY` in code.

A second Secret, `forge-application`, read only by the application's sidecar:

| Key | What |
|---|---|
| `model-key` | The application's agents. A different key from the core's (FR-058a) |

The core names `forge-application` in the descriptors it applies and never reads it.

## Environment

| Variable | Default | Meaning |
|---|---|---|
| `FORGE_PROJECT` | required | The project the core and the application run in |
| `FORGE_APPLICATION` | `application` | The running application's service name |
| `FORGE_PROVING_EPOCH` | `1` | Raise by one to give the proving copy an empty store |
| `FORGE_GITHUB_OWNER`, `FORGE_GITHUB_REPOSITORY` | required | Where the repository is created |
| `FORGE_GITHUB_REGISTRY_USER` | required | The user `registry-token` belongs to |
| `FORGE_CONTROL_PLANE` | `https://ankka-controlplane.ankka-controlplane.svc:9000` | |
| `FORGE_ISSUER` | required | The public issuer, as browsers and tokens see it |
| `FORGE_OIDC_BACKCHANNEL` | `https://ankka-keycloak-service.ankka-auth.svc:8443` | Where the core reaches the identity provider |
| `FORGE_OIDC_CLIENT` | `ankka-forge` | Also the audience tokens must carry |
| `FORGE_BUILDER_ROLE` | `forge-builder` | |
| `FORGE_APPLICATION_ROLE` | `forge-application-user` | |
| `FORGE_PUBLIC_URL` | required | The core's own address, for the sign-in redirect |
| `FORGE_BROKER` | unset | Kafka bootstrap servers. Unset: nothing that needs topics is built |
| `FORGE_MODEL_BUILDER`, `FORGE_MODEL_CONVERSATION`, `FORGE_MODEL_JUDGE` | `claude-opus-5-5` | |
| `FORGE_APPLICATION_MODEL` | the platform's default | `ANKKA_MODEL_NAME` for the application |
| `FORGE_CHANGE_MAX_ATTEMPTS` | `12` | Check runs and provings per change |
| `FORGE_CHANGE_MAX_TOKENS` | `15000000` | |
| `FORGE_CHANGE_MAX_MINUTES` | `45` | |
| `FORGE_TURN_MAX_TOOL_CALLS` | `30` | |
| `FORGE_TURN_MAX_SECONDS` | `180` | |
| `FORGE_SWEEP_SAMPLE` | `25` | Records of each kind read around a replacement |
| `FORGE_APPLICATION_SECRET` | `forge-application` | The Secret holding the application's `model-key`; `none` when the application has no agents |
| `FORGE_CORE_SERVICE` | `forge` | The core's own service name, which the application's access check admits |
| `FORGE_GITHUB_API` | `https://api.github.com` | For tests and GitHub Enterprise |
| `FORGE_WAIT_CHECK_RUN_MINUTES` | `15` | |
| `FORGE_WAIT_ROLLOUT_MINUTES` | `8` | |

The defaults for limits are starting points, to be set from what the reference journey shows.

## In the identity provider

Done once, in its console, in the realm `ankka`:

1. Realm roles `forge-builder` and `forge-application-user`.
2. A client scope `ankka-forge` with three mappers: subject (`sub`), realm roles
   (`realm_access.roles`, in the access token), and audience `ankka-forge`.
3. A client `ankka-forge`: confidential, standard flow with PKCE (S256), redirect URI
   `<FORGE_PUBLIC_URL>/auth/callback`, default scope `ankka-forge`.
4. The roles granted to people, under each user's role mapping.

The realm has none of the provider's usual built-in scopes, which is why step 2 is needed: a
client without that scope gets tokens with no subject and no roles.

## What the core does with these at start-up

1. Sets the project's registry credential from `registry-token`.
2. Reads the identity provider's keys.
3. Confirms it can reach the control plane, GitHub and the model provider, and says which it
   cannot on the page and in its log.

It creates nothing else until a builder confirms a proposal.
