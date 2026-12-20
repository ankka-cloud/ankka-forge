---
title: Observe an instance
description: Where to see what an instance is doing — the core's page, the platform's view of its three services, the repository, and the core's log with its logger names.
kind: guide
related: [build/follow-a-change.md, deploy/troubleshooting.md, deploy/deploy-the-core.md]
---

# Observe an instance

An instance is visible in four places: the core's page, which shows everything a builder needs; the
platform, which reports the three services; the repository, which holds every edit and workflow run;
and the core's log, which records each model call and each step for an operator.

## The page

The **Instance** panel shows the purpose, the application's state (`none`, `changing`, `running` or
`failed`), the version running and since when, and links to the repository and the application.
**Changes** lists every change with its stage and outcome, and each change shows every step, its time and
usage. Each answer in a conversation shows what it rested on, its time and its usage.

## The platform

```bash
ankka services list --project <project>
```

```text
NAME                   STATUS  INSTANCES  GEN  IMAGE                                          HOSTNAME
application            Ready   1/1        1    ghcr.io/<owner>/<repository>:1b2b883…          https://application-<project>.<base domain>
application-proving-1  Ready   1/1        4    ghcr.io/<owner>/<repository>:1b2b883…          -
forge                  Ready   1/1        7    <registry>/ankka-forge:0.1.0-202610011851      https://forge-<project>.<base domain>
```

`ankka services history <name>` lists each apply. A change applies a version once to the proving copy,
and once each time it becomes, or is put back as, the running application. All three run in the
Kubernetes namespace `ankka-<project>`, beside the project's database.

## The repository

`main` is the running version. Each change has a branch, `change/<changeId>`, whose first commit records
the proposed purpose and whose every later commit is one checked attempt by the agent, with the trailer
`Forge-Edit: <changeId>.<n>`. Every commit has a workflow run.

## The core's log

```bash
kubectl -n ankka-<project> logs deploy/forge -c forge
```

| Logger | Records |
|---|---|
| `forge.platform.Startup$` | The start-up checks: `start-up: every dependency answered`, or which did not |
| `forge.turn` | Each turn: started, answered with time and tokens, or not answered with the reason |
| `forge.conversation` | Each tool the Conversation agent called, and what it did |
| `forge.builder` | Each `check` and `prove` the Builder asked for, and its answer |
| `forge.model.conversation`, `forge.model.builder`, `forge.model.judge` | Each model call: model, time, stop reason, tokens in and out, the tools it called with the kind and size of each argument; and each tool result sent back |

A turn that wrote a proposal reads like this:

```text
INFO  forge.turn - t-b3rqfzxk: asking the conversation agent
INFO  forge.model.conversation - claude-sonnet-5-5 answered in 3217ms, stop ToolUse, 3754 in / 93 out, text 0 chars, tools: read_purpose()
INFO  forge.model.conversation - claude-sonnet-5-5 answered in 19679ms, stop ToolUse, 3798 in / 3200 out, text 0 chars, tools: propose_change(request:string(127),purpose:object(7))
INFO  forge.conversation - t-b3rqfzxk: propose_change (stored a proposal)
INFO  forge.turn - t-b3rqfzxk: answered in 27s, 52371 tokens
```

The log records argument kinds and sizes, never their content, and never a credential.

## The application's output

The platform does not return the output of a TypeScript service, so neither the instance nor the agent
sees the application's log. With cluster access, an operator can read it directly:

```bash
kubectl -n ankka-<project> logs deploy/application -c application-app
```
