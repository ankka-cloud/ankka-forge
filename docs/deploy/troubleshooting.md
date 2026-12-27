---
title: Troubleshooting
description: Symptoms an operator or builder meets with a forge instance — a core that will not start, sign-in failures, turns that are not answered, changes that fail — and what each means.
kind: guide
related: [deploy/observe.md, build/follow-a-change.md, reference/configuration.md]
---

# Troubleshooting

Start from what the page says: a failed change names its stage, reason and last attempt, and a turn
that was not answered names its limit. Then the core's log, by logger name
([Observe an instance](observe.md#the-cores-log)), then the platform's status for the service.

## The core does not start

| Symptom | Cause |
|---|---|
| `Failed` soon after the first deploy, and the pod waits for a Secret | `forge-secrets` does not exist yet. A project's namespace exists only after its first service is applied, so the Secrets are made after the first deploy; the core recovers by itself once they exist. |
| The log says `the forge cannot start:` with a list | Each line is a missing or malformed variable. Every problem is listed at once. |
| The new pod cannot pull its image; the previous version keeps serving | The image was deployed before its push completed, or the registry's credentials expired mid-push. Push again; the rollout continues by itself. |
| `start-up:` names a dependency it could not reach | The control plane, the identity provider's back channel, GitHub or the model provider. The page names it too. |
| Every service in the project restarted when the core started | Setting the project's registry credential, which the core does at start-up, rolls every service in the project. It is harmless and happens once per start. |

## Signing in

| Symptom | Cause |
|---|---|
| Sign-in returns to the page signed out, or the log shows a token with no subject | The client does not have the `ankka-forge` client scope as a *Default* scope ([Set up the identity provider](identity-provider.md#2-the-client-scope)). |
| `403` from everything after signing in | The person does not hold `forge-builder`, or the role mapper is missing so tokens carry no roles. |
| Redirect URI error at the identity provider | The client's redirect URI is not exactly `<FORGE_PUBLIC_URL>/auth/callback`. |
| A role was withdrawn and still works | It is honoured until the person's current token expires, within five minutes. |
| `403` from `/api` under a leave: `this instance does not admit the acting service` | The service is not in `FORGE_ACTING_SERVICES`, as `<project>/<service>`. |
| `503` from `/api` under a leave: `the identity provider could not be asked` | The identity provider did not answer at `FORGE_OIDC_BACKCHANNEL`; the core's log says how. A leave is refused until it does. |
| `403` from `/api` under a leave: `this instance admits no leave` | The core may not ask the identity provider about roles ([Set up the identity provider](identity-provider.md#6-an-acting-service-if-there-is-one)). |

## A turn is not answered

| Reason on the page | What to do |
|---|---|
| The turn reached its limit on tool calls | The agent looped. The `forge.model.conversation` log shows each call; a run of identical calls whose results report missing parameters means the model's tool arguments are not reaching the tools. |
| The turn reached its time limit | Raise `FORGE_TURN_MAX_SECONDS` (below 870), or use a faster model for `FORGE_MODEL_CONVERSATION`. Writing a whole purpose in one tool call is the slowest thing a turn does. |
| The turn was interrupted by a restart | Send the message again. |

## The page shows a conversation as empty

The conversation list above the messages selects one; the newest is selected on load, and **New
conversation** starts another. A conversation whose content cannot be drawn shows the turn
that failed and the error, and the browser's console has the detail.

## A change fails

| Stage and reason | Meaning |
|---|---|
| `checking`: the check run did not start or end in time | GitHub Actions is queued or down; the wait is `FORGE_WAIT_CHECK_RUN_MINUTES`. |
| `proving`: a route answered a caller with no credentials | A route the agent wrote is outside the access check. The agent is told and usually corrects it. |
| `proving`: the platform's own words about a deployment | The proving copy did not become ready within `FORGE_WAIT_ROLLOUT_MINUTES`, or the platform refused it. The text is the platform's, verbatim. |
| `proving`: an acceptance check, expected and received | The version does not do what the purpose says. The agent tries again within the limits. |
| The limit on attempts, tokens or minutes | The change ran out. Its work is on its branch; a new request can start from what it learned. |
| `replacing`: the sweep after: a kind of record and its reading operation | The new version cannot read records people stored with the old one. The previous version was put back. |
| GitHub, the model provider or the control plane gave up | The dependency named stayed unreachable through the retries. |

## Calls to the application are refused

`401` is no token or an expired one: copy a fresh token from the core's page. `403` is a valid token for
someone without `forge-application-user`. Both are the access check working.

## Credentials

A credential saved with a trailing newline breaks the HTTP header it is sent in. The core trims what it
reads, but the application's sidecar reads `forge-application`'s `model-key` as it is. Write credentials
to files with no newline (`printf %s "$KEY" > model-key`) before creating the Secrets.
