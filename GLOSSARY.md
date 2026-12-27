# Glossary

The words the forge's features use, each in exactly one sense. A term marked *Proposed.* has still
to be settled by `/speckit-clarify`. The forge's established words are defined
as `docs/reference/glossary.md` defines them for the people who use an instance.

## The instance

### instance
One installation of the forge: a core, the application it has built, its proving copy and its
repository.

### core
The part of an instance the operator installs. It holds the conversations, the proposals and the
changes, and is what a builder talks to. The agent that writes the application cannot change it.

### page
What the core serves to a person's browser: where a builder signs in, talks to the instance,
confirms proposals and reads changes.

Avoid: console, dashboard, UI

## People and access

### person
Someone the instance's identity provider knows, holding the builder role, the application-user
role, both or neither.

### builder
A person holding the builder role, who may talk to the instance, confirm and discard proposals,
and cancel changes. Never the agent that writes the application, and never an actor.

### builder role
The role, granted by the identity provider, that makes a person a builder.

### application user
A person holding the application-user role, who may call the application's operations and nothing
of the core's.

### identity provider
The system outside the instance that knows people, grants them roles and issues tokens.

### session
A person's sign-in at the page, kept by the core from when they sign in until they sign out or it
lapses.

### CSRF value
The value the page holds for a session and gives with every changing call, so that only the page
can make one on a session.

### token
What the identity provider issues for a person: it says who they are, which roles they
hold, which program it was issued to, which instance it is for, and until when it holds.

Avoid: key, credential, password

### actor
A program that calls the core for a person who is present, carrying that person's
token, which names it. An actor is never a builder and holds no role: it can do what the person
can do, for as long as the token holds. An instance admits only the actors it lists.

Avoid: agent, delegate, bot, client

### platform
*Proposed.* What an instance and the services beside it run on. It gives leaves, issues leave
tokens, and knows which service sent a call.

Avoid: cluster, installation, control plane

### leave
*Proposed.* What a person gives one acting service so that it may read as them for a while. The
person can end it at any moment. A leave only reads.

Avoid: grant, consent, delegation, permission

### leave token
*Proposed.* What the platform issues to an acting service under a leave: it names the person and
the acting service, says nothing of roles, and holds for five minutes. Not a token, which the
identity provider issues.

### acting service
*Proposed.* A service on the instance's platform that calls the core under a person's leave,
named by its project and name. Never a builder, and not an actor: it holds no token of the
person's. An instance admits only the acting services it lists.

Avoid: delegate, agent

## What a builder does

### conversation
A builder's exchange with the instance: the turns one builder has asked, in order. It is that
builder's alone.

### turn
One message from a builder and the instance's reply.

### proposal
The instance's answer to a request for change: the whole purpose as it would stand, and what
differs from the current one. Open until a builder confirms or discards it.

### change
One attempt to make the application match a confirmed proposal, from confirmation until it ends.
It has a stage, steps and, once ended, an outcome. An instance has at most one in progress.

### step
One thing that happened in a change, numbered in the order recorded.

### stage
Where a change is: "preparing", "writing", "checking", "proving", "replacing", "putting-back",
"finishing", or one of the three it ends in.

### outcome
How a change ended: "done", "failed" or "cancelled", with the reason.

### reference
Text an actor gives with an act, naming the words the person made the act with: for
an actor in a meeting, the utterance. The core keeps it as given and does not interpret it. An
actor must give one to confirm a proposal, and may give one with any other act.

Avoid: citation, note, source

## Following

### stream
One call to the core that stays open and delivers what happens to one change, as it
happens, until the change ends.

Avoid: feed, subscription

### follower
Whoever holds a stream of a change open: a builder at the page, or an actor.

Avoid: subscriber, watcher, listener

## Everyday words

names, lists, list, reads, answers, refuses, receives, records, recorded,
signed, sign, open, begins, ends, ended, progress,
confirms, confirmed, discards, discarded, cancels, cancelled, cancelling, asks, asked, follows,
hold, holds, issued, expires, expired, malformed, missing, needs, reaches,
who, through, without, longer, claiming, characters,
gave, know, knows, admits, means, minutes, passed, now, outside, caller
