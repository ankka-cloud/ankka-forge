# Feature Specification: Acting for a person

**Feature Branch**: `003-acting-for-a-person`

**Created**: 2026-12-26

**Status**: Draft

**Input**: User description: "Let an agent act on the forge core's API for a person who is present, as ankka-smith asks in its notes (section "ankka-forge"). Three things, one feature: (1) the core's API admits a bearer token of a person who holds the builder role, not only a browser's session; (2) a change records an actor and a reference beside who confirmed it; (3) the steps of a change as a stream. Out of scope: installing an instance without hand steps."

## Background

Today only a person at the core's page can be a builder: every call to the core needs the session
the page holds, and every changing call needs a value only the page knows. A change records the
person who confirmed it and nothing about how they did so. The page learns what a change is doing
by asking again every two seconds.

A sibling program, the smith, sits in a meeting and acts for a person who is present: the person
says yes, and the smith confirms the proposal for them. For that it needs three things of an
instance. It must be let in on the person's own authority, without the page. The change must say
that the smith acted for the person, and on which words. And it must see a change's steps as they
happen, to show the build to the meeting.

A program that acts this way is an **actor**. An actor is never a builder: it holds no role and no
seat of its own, and can do only what the person whose token it carries can do.

## User Scenarios & Testing *(mandatory)*

### User Story 1 - An actor calls the core with a builder's token (Priority: P1)

A builder is in a meeting. The smith holds a token the identity provider issued for that builder,
which names the smith as the actor. The smith calls the core with that token and nothing else: it
reads the instance, the builder's conversations, proposals and changes, asks a question, and
confirms, discards or cancels, exactly as the builder could at the page. A token of a person who is
not a builder opens nothing. The page goes on working as it does now.

**Why this priority**: Nothing else in this feature can be used without it. With it alone, an actor
can already drive an instance for a person, polling as the page does.

**Independent Test**: Call every route of the core's API with a builder's token and no session, and
see the same answers the builder gets at the page; call them with a token of a person without the
builder role, an expired token and a malformed token, and see each refused.

**Acceptance Scenarios** *(each names a scenario in a living feature; none is written here)*:

- added `features/core/access.feature`: A builder's token opens the core without a session
- added `features/core/access.feature`: A changing call with a token needs no CSRF value
- added `features/core/access.feature`: A token of a person without the builder role is refused
- added `features/core/access.feature`: A token that cannot be verified is refused
- added `features/core/access.feature`: A token naming an actor the instance does not list is refused
- added `features/core/access.feature`: A token that names no actor is refused
- added `features/core/access.feature`: An instance that lists no actor admits no token
- added `features/core/access.feature`: A refused token is not rescued by a session
- added `features/core/access.feature`: An actor sees the conversations of the person it acts for
- added `features/core/access.feature`: A changing call with a session still needs the CSRF value
- added `features/core/access.feature`: A token issued after the builder role is withdrawn is refused

---

### User Story 2 - A change says who acted, and on what words (Priority: P2)

A builder says "yes, build that" in a meeting, and the smith confirms the proposal for them, naming
the utterance. Anyone reading the change later sees three things: the builder who confirmed it, the
actor that acted for them, and the reference to the words they confirmed with. A change confirmed
at the page shows the builder alone. The actor is what the token says it is: an actor cannot claim
to be another, and a person at the page cannot claim an actor.

**Why this priority**: It makes acting for a person accountable. Until it exists, a change
confirmed by the smith reads as if the person had clicked the button themselves.

**Independent Test**: Confirm one proposal through an actor with a reference and another at the
page, then read both changes: the first names the person, the actor and the reference; the second
names the person and neither of the others.

**Acceptance Scenarios** *(each names a scenario in a living feature; none is written here)*:

- added `features/core/change-record.feature`: A change confirmed through an actor names the person, the actor and the reference
- added `features/core/change-record.feature`: A change confirmed at the page names no actor
- added `features/core/change-record.feature`: The actor is taken from the token, never from what the call says
- added `features/core/change-record.feature`: A reference given without an actor is refused
- added `features/core/change-record.feature`: A reference longer than the limit is refused
- added `features/core/change-record.feature`: Confirming through an actor without a reference is refused
- added `features/core/change-record.feature`: An actor may discard without a reference
- added `features/core/change-record.feature`: The list of changes shows the actor beside who confirmed
- added `features/core/change-record.feature`: Confirming twice keeps the first record
- added `features/core/change-record.feature`: A proposal discarded through an actor names the actor and the reference
- added `features/core/change-record.feature`: A change cancelled through an actor names the actor and the reference
- added `features/core/change-record.feature`: A question asked through an actor names the actor and the reference

---

### User Story 3 - A change's steps arrive as they happen (Priority: P3)

The smith shows a build on the meeting's screen. It follows the change once and receives each step
as it is recorded, each change of stage, and the outcome when the change ends, with no asking
again. If the connection drops, it follows again from the last step it has and misses nothing. The
page may go on asking every two seconds; nothing is taken away.

**Why this priority**: An actor can already watch a change by asking again, as the page does. The
stream makes a build shown to a room feel live, and is the least needed of the three.

**Independent Test**: Follow a change that is under way, and compare what arrives with the change's
record once it has ended: every step once, in order, then the outcome, then the end of the stream.

**Acceptance Scenarios** *(each names a scenario in a living feature; none is written here)*:

- added `features/core/change-steps.feature`: A follower receives each step as it is recorded
- added `features/core/change-steps.feature`: A follower receives each stage the change reaches
- added `features/core/change-steps.feature`: A follower that names a step receives only the steps after it
- added `features/core/change-steps.feature`: The stream ends with the outcome when the change ends
- added `features/core/change-steps.feature`: Following a change that has ended gives its steps and ends
- added `features/core/change-steps.feature`: Following a change that does not exist is refused
- added `features/core/change-steps.feature`: A builder follows a change by session or by token
- added `features/core/change-steps.feature`: A person without the builder role does not follow a change
- added `features/core/change-steps.feature`: A follower that names a step not yet recorded waits for the steps after it
- added `features/core/change-steps.feature`: A stream ends when its token expires
- added `features/core/change-steps.feature`: A quiet stream shows it is still open
- added `features/core/change-steps.feature`: A change can still be read by asking again

---

### Edge Cases

- A call carries both a session and a token: the token decides, and the session is not read. A
  token that is refused is not rescued by a session beside it.
- A token expires while a stream is open: the stream ends, and following again needs a fresh token.
- A stream opened with a session is held for at most an hour, longer than any change may run; it
  then ends, and following again from the last step misses nothing.
- A token's person loses the builder role: honoured no longer than the token's own life, as a
  session's is today.
- Two followers of one change, or a follower and the page: each receives every step; neither
  affects the other.
- A follower that names a step number above the last recorded: it receives nothing until a later
  step is recorded.
- An actor confirms a proposal that is stale, or while another change is in progress: refused for
  the same reason, in the same words, as at the page.
- The reference holds text a reader could mistake for markup or a credential: it is kept and shown
  as plain text, and is the actor's to choose; the core does not interpret it.
- The core restarts while a stream is open: the stream ends; following again from the last step
  misses nothing.

## Requirements *(mandatory)*

### Functional Requirements

**Access**

- **FR-001**: The core MUST admit a call to its API that carries a token the instance's identity
  provider issued for a person who holds the builder role, with no session.
- **FR-002**: A call admitted by a token MUST be able to do everything, and only what, the same
  person could do at the page: every reading and changing route of the core's API.
- **FR-003**: A changing call admitted by a token MUST NOT need the page's CSRF value. A changing
  call admitted by a session MUST still need it.
- **FR-004**: The core MUST refuse a token it cannot verify (malformed, expired, not issued by the
  instance's identity provider, or not meant for this instance) as it refuses a call with no
  session, and a verified token of a person without the builder role as it refuses a session
  without it.
- **FR-005**: The core MUST read the actor from the token, as the identity provider states it, and
  from nowhere else. An instance admits only the actors its configuration lists: a verified
  builder's token that names another program, or names none, is refused. With no actor listed, no
  token opens the core, and the instance is as closed as it was before this feature.
- **FR-006**: When a call carries a token, the token alone MUST decide whether it is admitted; a
  session on the same call is not read.
- **FR-007**: What an actor reads and changes MUST be the person's: their conversations and no
  other builder's; turns it asks are asked by the person.
- **FR-008**: A refusal MUST say why in words that need no log to interpret and contain no part of
  the token.
- **FR-009**: The core MUST NOT keep a token it was called with, or write one to its logs.

**The record**

- **FR-010**: A change confirmed through an actor MUST record, beside who confirmed it, the actor
  and the reference. Confirming through an actor without a reference MUST be refused, and nothing
  begins.
- **FR-011**: A change confirmed at the page MUST record no actor and no reference.
- **FR-012**: A reference is text the actor gives with an act, naming the words the person made
  it with. The core MUST keep it as given, apart from the space around it, show it as plain text, and refuse one longer than
  500 characters.
- **FR-013**: The core MUST refuse a reference on a call that has no actor.
- **FR-014**: The actor and the reference MUST be shown wherever who confirmed a change is shown:
  on the change, in the list of changes, and on the proposal once confirmed.
- **FR-015**: The record MUST NOT change once written: confirming a confirmed proposal again answers
  with the same change and leaves its record as it was.
- **FR-016**: Every act that records a person MUST record the actor when it is made through one,
  under the rules of FR-012 and FR-013: confirming a proposal, which needs a reference (FR-010),
  and discarding a proposal, cancelling a change and asking a question, which MAY carry one. Each
  is shown with the actor and the reference wherever the person is shown for it.

**The stream**

- **FR-017**: The core MUST offer a change's steps as a stream: one call that stays open and
  delivers each step once, in the order recorded, as it is recorded.
- **FR-018**: The stream MUST also deliver every stage the change reaches, however briefly it is in
  it, in order with the steps, and, when the change ends, its outcome; it then ends.
- **FR-019**: A follower MUST be able to name the last step it has and receive only later ones, so
  that following again after a dropped connection neither misses nor repeats a step.
- **FR-020**: Following a change that has already ended MUST deliver its steps, its outcome, and
  end.
- **FR-021**: Following MUST need what reading the change needs: a builder, by session or by token.
  A change that does not exist is refused as reading it is.
- **FR-022**: A stream MUST end no later than the token that opened it expires, and a stream
  opened with a session no later than an hour after it was opened.
- **FR-023**: Reading a change by asking again MUST go on working unchanged, and the page MAY go on
  using it.
- **FR-024**: A stream that has sent nothing for 15 seconds MUST show it is still open, so that a
  follower can tell a quiet change from a lost connection.

**Kept as it is**

- **FR-025**: Nothing in this feature may let anyone do what they could not do before: a person
  without the builder role, and a program with no person's token, gain nothing.
- **FR-026**: Changes recorded before this feature MUST still be readable, and show no actor and no
  reference.

### Key Entities *(include if feature involves data; each a term in the project glossary)*

- **Actor**: a program that calls the core for a person who is present, carrying that person's
  token, which names it. Never a builder; holds no role.
- **Token**: what the instance's identity provider issues for a person, saying who they are, which
  roles they hold, which actor it was issued to, and until when it holds.
- **Reference**: text an actor gives with an act, naming the words the person made it with; for
  the smith, an utterance in a meeting.
- **Change**: as today, with the actor and the reference beside who confirmed it.
- **Step**: as today; now also delivered to followers.
- **Follower**: whoever holds a stream of one change open.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: A program holding a builder's token and no browser takes a request from a question
  to a confirmed change and its outcome, with no person touching the page.
- **SC-002**: Every change confirmed through an actor shows the person, the actor and the reference
  to any builder reading it; no change confirmed at the page shows an actor.
- **SC-003**: A follower sees each step within 2 seconds of it being recorded, and on average
  sooner than a reader asking again every two seconds.
- **SC-004**: Over a change's whole life, including one dropped and resumed connection, a follower
  receives every recorded step exactly once and in order.
- **SC-005**: Every way of calling the core that was refused before this feature, other than a
  builder's verified token, is still refused: no route opens to a person without the builder role
  or to a caller with no person's authority.
- **SC-006**: A builder using the page notices no difference, apart from seeing the actor and the
  reference on changes that have them.

## Clarifications

### Session 2026-12-26

- Q: Which actors does an instance admit? → A: Only those its configuration lists; a builder's
  token naming another program, or none, is refused; an empty list admits none.
- Q: Which acts through an actor record the actor and may carry a reference? → A: Every act that
  records a person: confirming and discarding a proposal, cancelling a change, asking a question.
- Q: Must an actor give a reference? → A: To confirm a proposal, yes: confirming through an actor
  without one is refused. With any other act it may give one.
- Q: Do the proposed glossary terms stand (token, actor, reference, stream, follower)? → A: All
  five, as written, with their refused synonyms.
- Q: May a follower miss a stage the change was in only briefly? → A: No. The change's record keeps
  every stage reached, and the stream delivers each.

## Assumptions

- **Listed actors are an instance's configuration.** Whoever installs an instance names the actors
  it admits; there is no route to change the list, and the list is not a secret.
- **The token names the actor.** The identity provider is set up, outside this feature, to issue
  for a person a token that names the program it was issued to. How the smith obtains that token is
  the smith's and the identity provider's business, not the core's.
- **The same checks as a session's token.** The core already verifies a person's token when it
  refreshes a session; a token presented directly is held to the same checks.
- **No longer-lived authority.** The core issues no token, key or seat of its own to an actor. An
  actor's reach ends when the person's token does.
- **The reference is opaque.** The core does not look the reference up, check that the utterance
  exists, or link to it. It is for a person reading the record later.
- **One stream per call, per change.** There is no stream of every change, of turns, or of the
  instance; an actor that wants those asks again, as the page does.
- **The page is unchanged in how it works.** It keeps its session, its CSRF value and its polling;
  it gains only the display of the actor and the reference.
- **The application is not touched.** Routes of the application an instance builds already take a
  person's token (spec 002); this feature is about the core alone.
- **Out of scope**: installing an instance without hand steps; a builder seat for a program; how
  long a change takes; the limits on what an instance builds.
