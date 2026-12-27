---
title: Glossary
description: The terms ankka-forge's documentation uses with a specific meaning — instance, core, application, purpose, proposal, change, proving copy, sweep and the rest.
kind: reference
related: [index.md, concepts/core-and-application.md]
---

# Glossary

**Acceptance check**: A sequence of requests to the application, each made as a stand-in user, with the
answer each must get. Written with the proposal, run by the core against the proving copy, and not
alterable by the agent. Decides whether a version can run.

**Access check**: The fixed part of the application, in the protected `forge` crate, that decides who may call it
and tells the rest of it who is calling. Supplied with the template; the agent cannot change it.

**Acting service**: A service of the installation that reads the core for a builder under a leave the
builder gave it, named by its project and its name. Not an actor: it never holds the builder's own token.
An instance admits only the acting services its operator lists.

**Actor**: A program that calls the core for a builder who is present, with that builder's token, which
names it. Never a builder and holds no role. An instance admits only the actors its operator lists.

**Application**: What the instance has built for its purpose: one Rust ankka service, in one
repository, at its own address. Its state is `none`, `changing`, `running` or `failed`.

**Application user**: A person holding the `forge-application-user` role, who may call the
application's operations.

**Attempt**: One `check` or `prove` the agent asks for. A change has a limit on attempts.

**Basis**: What an answer rests on: the recorded list of tool calls its turn made, with times.

**Builder**: A person holding the `forge-builder` role, who may talk to the instance, confirm proposals
and cancel changes. Also the name of the agent that writes the application; the documentation says "the
Builder agent" when it means the agent.

**Change**: One attempt to make the application match a confirmed proposal, from confirmation to `done`,
`failed` or `cancelled`. Has a stage, steps, limits, usage and an outcome.

**Core**: The part of an instance the operator installs: a Scala ankka service named `forge` by default.
The agent cannot change it.

**Epoch**: The number in the proving copy's name, `FORGE_PROVING_EPOCH`. A new epoch is a new, empty
proving copy.

**Follower**: Whoever holds a change's stream open: a builder, an actor, or an acting service.

**Instance**: One installation of the forge: a core, the application it has built, its proving copy and
its repository.

**Leave**: What a person gives one acting service, at the platform, so that it may read as them for a
while. It opens nothing that changes anything, and the person can end it.

**Leave token**: What the platform issues to an acting service under a leave. Names the person and the
service, carries no roles, and lasts five minutes. Good only when sent by the service it names.

**Operation**: One thing the application offers, as an HTTP route, with whether it reads or changes and
whether code or an agent answers it.

**Probe**: The core's calls to every route of a version on the proving copy, with no credentials. Each
must be refused.

**Proposal**: The instance's answer to a request for change: the whole purpose as it would stand, and
what differs from the current one. Immutable; confirmed by a builder before anything is built.

**Proving copy**: The application deployed a second time, as `application-proving-<epoch>`, not exposed,
with its own store kept between changes. Every version is checked there first.

**Purpose**: The instance's statement of what its application does: summary, operations, record kinds,
topics, what was left out, and the acceptance checks. Has a revision.

**Read-back**: Repeating the reading steps of every unchanged check against the records the last
successful change left in the proving copy, before running the checks afresh.

**Record kind**: A kind of record the application keeps, with an operation that finds them and one that
reads one back.

**Running application**: The version people use, as the service `application` by default. `main` in the
repository is always its source.

**Platform**: The ankka installation an instance and the services beside it run on. It gives leaves and
issues leave tokens.

**Reference**: The text an actor gives with an act, naming the words the person acted with, such as an
utterance in a meeting. Kept beside the person and the actor, and not interpreted.

**Run token**: The value that replaces `${run}` in a check, unique to each run, so every run works on
records of its own.

**Stand-in user**: A named caller that exists only for acceptance checks. Honoured by the proving copy,
refused by the running application.

**Step**: One thing that happened in a change: an edit, a check run, a deployment, a probe, a read-back,
an acceptance check, a sweep, a put-back or a note.

**Sweep**: Reading a sample of the records of each kind on the running application just before a
replacement and the same records just after. A record that answered before and fails after puts the
previous version back.

**Turn**: One message from a builder and the instance's reply, with its basis, time and usage. Ends
`answered` or `not-answered`.

**Version**: A commit of the application that was deployed, with its image and the descriptor it was
applied with.
