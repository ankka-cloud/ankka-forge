# Contract: configuration, as this feature changes it

Read with [spec 003's contract](../../003-acting-for-a-person/contracts/configuration.md).

## The core's environment

| Name | Default | Meaning |
|---|---|---|
| `FORGE_ACTING_SERVICES` | unset | The acting services this instance admits under a leave: `project/service`, separated by commas. Unset or empty: none, and no leave opens the core |

- Each part of an entry matches `[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?`; spaces around an entry are
  ignored. An entry without exactly one slash is refused.
- `FORGE_ACTORS` is unchanged, and an entry there cannot hold a slash: the two lists never name
  the same thing.
- A bad value stops the core at start, named with every other configuration problem.
- Not a secret. `deploy/service.json` does not set it.
- The core asks about roles where it already reaches the identity provider: under
  `FORGE_OIDC_BACKCHANNEL`, at `/admin/realms/<realm>`, trusting the same authority.
- The core must run on ankka 0.23.0 or later.

## What the identity provider must allow

On the core's own client (`FORGE_OIDC_CLIENT`), by hand, once:

1. Service accounts turned on.
2. Its service account given the role `view-users` of the client `realm-management`.

Without it the core starts, logs that it can serve no leave and why, and refuses every leave
with `403`. The page and actors are unaffected.

## What the platform must hold

- The acting service's descriptor says `actsForPeople`, and the installation and the
  organizations concerned admit acting for people. Both are the platform's, not the core's.
- The acting service calls the core by its service name, not its public address.
