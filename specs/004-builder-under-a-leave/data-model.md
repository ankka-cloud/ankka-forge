# Data model: A builder under a leave

Nothing is stored. Three values in memory, and two settings.

## `Caller` (existing, `forge.access`)

| Field | Session | Actor's token | Leave |
|---|---|---|---|
| `subject` | the person | the person | `leave.subject` |
| `name` | from the session | from the token | `leave.name`, else the subject |
| `roles` | from the session | from the token | the builder role alone |
| `actor` | none | the token's `azp` | `"<project>/<service>"` from `leave.acting` |
| `expiresAt` | none | the token's | `leave.expiresAt` |

`actor` is never read from the request's body, headers or query.

## `ActingServiceName` (new, `forge.Config`)

`project` and `service`, each `[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?`. Written and compared as
`project/service`.

## `BuilderDirectory` (new, `forge.access`)

| Answer | When | Remembered | The call gets |
|---|---|---|---|
| `Builder` | may sign in, holds the builder role | 60 s | admitted |
| `NotBuilder` | not known, disabled, or without the role | 60 s | 403 |
| `Unreachable` | no answer, 5xx, timeout | never | 503 |
| `NotAllowed` | the core's client is refused | 5 s | 403 |

The core's own token for the identity provider: held in memory until 30 seconds before it
expires; never stored, logged or given to a component.

## `Config` (existing)

| Field | From | Default |
|---|---|---|
| `actingServices: Set[ActingServiceName]` | `FORGE_ACTING_SERVICES` | empty |
| `oidc.adminUrl: String` | `FORGE_IDP_ADMIN_URL` | derived from `FORGE_ISSUER` |
