# Contract: the agents and their tools

The core has three agents. Each is a separate component with its own tools, and what an agent
can do is what its tools do: there is no shared tool set narrowed by instruction. That is how
FR-036 ("no means of changing anything") and FR-022 ("unable to alter") hold by construction.

| Agent | Kind | Used for | Can change |
|---|---|---|---|
| `Conversation` | Request agent, one session per conversation | Answering a builder; drafting a proposal | Nothing outside the core. It can store a proposal. |
| `Builder` | Autonomous agent, one task per change | Writing the application | Files under `src/` and `test/` on the change's branch |
| `Judge` | Request agent, no memory, no tools | Deciding whether an answer conveys a statement | Nothing |

Common rules for every tool:

- A tool's result is text with a size limit. What is cut is cut from the middle, and the result
  says so.
- A tool never returns a credential. Check-run output is passed through the same scrubbing as
  everything shown on the page (FR-059).
- A tool that fails returns the failure as its result. It does not throw away the turn.
- Every tool call is recorded with its time, on the turn or the change that made it.

## `Conversation`

One turn per builder message. The turn's answer is what the model writes; the turn's **basis**
(FR-037) is the recorded list of tool calls, not anything the model says about itself.

| Tool | Parameters | Returns |
|---|---|---|
| `read_purpose` | | The current purpose, or that there is none. |
| `list_changes` | `limit` | Recent changes: request, outcome, who confirmed, when. |
| `read_change` | `changeId` | One change: stage, steps, reason, last attempt, usage. |
| `application_status` | | What the platform reports for the running application and the proving copy: lifecycle, instances, detail, generation, and the last history entries. |
| `list_source` | `path` | Files of the running version under a path. |
| `read_source` | `path` | One file of the running version. |
| `call_reading_operation` | `operationId`, `params` (JSON), `query` (JSON) | The running application's answer to an operation whose effect is `reads`. Any other operation is refused by the tool before a request is made, and by the access check if one were. |
| `propose_change` | `request`, `purpose` (JSON) | The id of a stored proposal, or the rules it broke. |

- `propose_change` stores a proposal for a builder to confirm. It starts nothing (FR-014).
- There is no tool for the application's output, because the platform cannot return it. The
  instructions say so, and say to answer that it cannot be known (FR-038).
- Text that comes back from `call_reading_operation` and `read_source` is content (FR-041). The
  agent holds no tool that could act on an instruction found there.
- Limits (FR-042): tool round trips per turn, and a deadline. A turn that reaches either ends as
  "not answered", with the limit named.

## `Builder`

One task per change, with the proposal and the current purpose as its instructions. It ends the
task with `complete_task` or `fail_task`; the core accepts `complete_task` only when the branch's
head is the commit that was last proven and it passed.

| Tool | Parameters | Returns |
|---|---|---|
| `list_files` | `path` | Files on the change's branch under a path, with staged edits applied. |
| `read_file` | `path` | A file's content, staged edit first. |
| `write_file` | `path`, `content` | Stages the file. Refused outside `src/` and `test/`. |
| `delete_file` | `path` | Stages the deletion. Same refusal. |
| `read_guidance` | `page` | A page of the platform's guidance for this platform version. With no page, the index. |
| `check` | `message` | Records the staged edits as one commit with this message, waits for the repository's checks on it, and returns `passed`, or what failed: the type-checker's errors and the failing tests. |
| `prove` | | Deploys the last checked commit to the proving copy and runs everything FR-027, FR-027a and FR-028 require. Returns `passed`, or each failure as the check, what was expected and what was received. |

- `write_file` and `delete_file` change only the core's own record of staged edits. Nothing
  reaches GitHub until `check`.
- `check` and `prove` do no outside work themselves. They ask the change's workflow for it,
  keyed by what is being asked for, and wait. A tool that is run again after a restart asks for
  the same thing and gets the same answer (see [data-model.md](../data-model.md), "What happens
  once").
- `check` is refused, with the reason, when the change's limit on attempts is reached, when its
  limits on usage or time are reached, or when it has been cancelled. `prove` likewise, and when
  the head commit has not passed `check`.
- The platform's guidance for TypeScript services is in the agent's instructions from the start
  (FR-020): the rules of the seven relevant skills. `read_guidance` is for the reference pages
  behind them.

## `Judge`

Called by the check runner for a step with `conveys`.

- Input: the request made, the answer received, and the statement.
- Output, typed: `{ "conveys": true | false, "reason": "…" }`.
- It reads no memory and writes none, so one judgement cannot colour another.
- The answer it judges is text another model wrote. It has no tools, so there is nothing for
  that text to instruct.

## Usage

Every model call the three agents make is counted by the platform against a session. The core
reads those totals to show usage for each change and each question (FR-047) and to enforce the
limits (FR-042, FR-050). The judge's calls during a change count towards that change.
