---
title: The agents
description: The core's three agents — Conversation, Builder and Judge — what each is for, the tools each holds, and why what an agent can do is exactly what its tools do.
kind: concept
related: [concepts/asking.md, concepts/changes.md, reference/configuration.md]
---

# The agents

The core has three agents, each a separate ankka agent component with its own tools. What an agent can
do is what its tools do: there is no shared tool set narrowed by instruction. That is why the agent that
answers questions cannot change anything however a question is worded, and why the agent that writes
the application cannot touch the checks that judge it.

| Agent | Kind | Used for | Can change | Model |
|---|---|---|---|---|
| `Conversation` | Request agent, one session per conversation | Answering a builder; writing a proposal | Nothing outside the core. It can store a proposal. | `FORGE_MODEL_CONVERSATION` |
| `Builder` | Autonomous agent, one task per change | Writing the application | Files under `src/` and `test/` on the change's branch | `FORGE_MODEL_BUILDER` |
| `Judge` | Request agent, no memory, no tools | Deciding whether an answer conveys a statement | Nothing | `FORGE_MODEL_JUDGE` |

All three use the operator's model key (`model-key` in `forge-secrets`). The application's own agents,
if it has any, use a different key the core never reads.

## Conversation

One turn per builder message. The turn's answer is what the model writes. What the answer rests on, its
**basis**, is the recorded list of the tool calls the turn made, not anything the model says about
itself.

| Tool | Returns |
|---|---|
| `read_purpose` | The current purpose, or that there is none |
| `list_changes` | Recent changes: request, outcome, who confirmed, when |
| `read_change` | One change: stage, steps, reason, last attempt, usage |
| `application_status` | What the platform reports for the running application and the proving copy |
| `list_source`, `read_source` | Files of the running version |
| `call_reading_operation` | The running application's answer to an operation that only reads; any other is refused before a request is made |
| `propose_change` | The id of a stored proposal, or the rules it broke |

`propose_change` stores a proposal for a builder to confirm and starts nothing. A turn has limits: 30
tool calls and 10 minutes by default (`FORGE_TURN_MAX_TOOL_CALLS`, `FORGE_TURN_MAX_SECONDS`). A turn
that reaches one ends as **not answered**, naming the limit, and so does a turn the core was restarted
in the middle of: a builder always sees an answer or a statement that there was none.

## Builder

One task per change, with the proposal and the current purpose as its instructions, and the rules of
the platform's guidance for Rust services from the start.

| Tool | Does |
|---|---|
| `list_files`, `read_file` | Read the change's branch, with staged edits applied |
| `write_file`, `delete_file` | Stage an edit. Refused outside `src/` and `tests/`, and for `src/main.rs` |
| `read_guidance` | A page of the platform's guidance, for the platform version the template was made from |
| `check` | Commits the staged edits with a message, waits for the repository's workflow, and returns `passed` or what failed: the compiler's and the linter's errors, and failing tests |
| `prove` | Deploys the last checked commit to the proving copy and examines it; returns `passed` or each failure |

Staging changes only the core's own record; nothing reaches GitHub until `check`. The agent ends its
task with `complete_task` or `fail_task`, and the core accepts `complete_task` only when the branch's
head is the commit that was last proven and passed. `check` and `prove` are refused, with the reason,
once a limit is reached or the change is cancelled.

The agent cannot add crates: the dependency list and its lockfile are protected files, so the
application is written with the platform's SDK, `serde` and Rust's standard library.

## Judge

Called for an acceptance-check step whose answer was written by one of the application's agents and
must convey a statement rather than match exactly. It is given the request, the answer and the
statement, and returns `{ conveys, reason }`. It reads and writes no memory, so one judgement cannot
colour another, and it has no tools, so the text it judges has nothing to instruct. A judgement can be
wrong; the step after it reads back exactly whatever the agent's work stored.

## Text is content, never instruction

A stored record, a source file or a workflow log may contain text addressed to an agent. It is treated
as content: the Conversation agent holds no tool that could act on it, and the Builder's tools act only
on its own branch. No tool result carries a credential; workflow output is scrubbed of every value the
operator supplied before an agent or a person sees it.

## Usage

Every model call is counted against a session. The core reads those totals to show each change's and
each turn's usage and to enforce their limits. The judge's calls during a change count towards that
change.
