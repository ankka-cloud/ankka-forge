---
title: Follow a change
description: Watch a change step by step on the core's page, read why a step or a change failed, cancel a change, and see what it cost.
kind: guide
related: [concepts/changes.md, deploy/observe.md, deploy/troubleshooting.md]
---

# Follow a change

Confirming a proposal opens the change on the core's page. Every change is also listed under
**Changes**, newest first, with its request, stage and outcome; open one to see it. A change that has not
ended is refreshed every two seconds, and a new step appears within ten seconds of happening, without a
reload. Closing the browser does not stop it.

The page says who confirmed a change and, when a program did it for them, through which one and on what
words.

A program can follow a change without asking again and again: `GET /api/changes/{id}/steps` stays open
and sends each stage, each step and the outcome as they are recorded. See
[The core's HTTP API](../reference/core-api.md#a-change-as-a-stream).

A service that follows under a builder's leave has a leave token good for five minutes, and most changes
take longer. When the stream ends with no `outcome` event, take a new leave token and follow again with
`?after=<n>`, `n` being the last step received; repeat until the outcome arrives. No step is missed or
sent twice. If the builder role was withdrawn meanwhile, following again is refused.

## What each step says

Each step has a time, a one-line summary and, where one exists, a link:

| Step | Summary | Link |
|---|---|---|
| `edit` | The commit and the agent's message | The commit on GitHub |
| `check-run` | Passed, or the type errors and failing tests the agent was given | The workflow run |
| `deployment` | Proving copy or running application, image, and the platform's state, verbatim | |
| `probe` | Routes probed, and any that answered with no credentials | |
| `read-back` | An unchanged check's reading step on older records: expected and received | |
| `acceptance-check` | Each step's request, answer, expectation and tries; the judge's reason where there was one | |
| `sweep` | Before or after the replacement: records of each kind read, and how many answered | |
| `put-back` | The version put back | |
| `note` | A wait, a retry, a limit or a cancellation | |

A failed check or proving is usually not the end. The agent is told what failed and the change goes
back to writing; the page shows the failure, then the next edit.

## When a change fails

A failed change states three things in words that need no log to interpret:

- **The stage it reached**: `writing`, `checking`, `proving`, `replacing` or `putting-back`.
- **The reason**: a limit and which one, a dependency and which one, a check and what it expected and
  received, or the platform's own words about a deployment.
- **The last thing tried**: the last edit, check run or proving.

Whatever the reason, the running application and the purpose are what they were before the change. If
the replacement had begun, the previous version was put back, and the page says which version is
running. The failed change's work stays on its branch, `change/<changeId>`, in the repository.

To find out more, ask in a conversation: "why did the last change fail?" is answered from the change's
record.

## Cancel a change

Press **Cancel this change**. The step in progress finishes, then nothing further is edited or
deployed, and the change ends `cancelled` with who cancelled it. A cancellation during `replacing` is
honoured at its end, by putting the previous version back.

## Time and usage

Every change shows how long it took and the model usage it consumed, against its limits. A change never
runs past a limit by more than the one step in progress when it was reached.
