# Contract: configuration, as this feature changes it

Read with [spec 001's contract](../../001-describe-build-deploy/contracts/configuration.md).

## The core's environment

| Name | Default | Meaning |
|---|---|---|
| `FORGE_ACTORS` | unset | The actors this instance admits: client ids of the identity provider, separated by commas. Unset or empty: none, and no bearer token opens the core |

- Each entry matches `[A-Za-z0-9][A-Za-z0-9._-]{0,63}`; spaces around an entry are ignored.
- An entry equal to `FORGE_OIDC_CLIENT` is refused: the core's own client is the page's.
- A bad value stops the core at start, named with every other configuration problem.
- Not a secret: it goes in the descriptor's plain `env`. `deploy/service.json` does not set it.

## What the identity provider must issue for an actor

For each listed actor, a client in the instance's realm whose access tokens, issued for a person:

| Claim | Must be |
|---|---|
| `iss` | The instance's issuer (`FORGE_ISSUER`) |
| `aud` | Includes the core's client id (`FORGE_OIDC_CLIENT`): an audience mapper on the actor's client |
| `azp` | The actor's client id, as listed in `FORGE_ACTORS` |
| `sub`, `name` | The person |
| `realm_access.roles` | The person's realm roles, the builder role among them |
| `exp` | Short: the core honours a token, and a withdrawn role, until it expires |

How the actor obtains such a token for a person who is present (a sign-in on the actor's own
client) is the actor's and the identity provider's business. The core issues nothing to an actor.
