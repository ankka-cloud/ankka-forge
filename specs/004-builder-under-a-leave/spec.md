# Feature Specification: A builder under a leave

**Feature Branch**: `004-builder-under-a-leave`

**Created**: 2026-12-27

**Status**: Draft

**Input**: User description: "Admit a builder's read-only leave on the forge core's API, as ankka-smith asks in its notes (ankka-forge-requests/a-builder-under-a-leave.md). The read-only half only: (1) admit a token under a leave beside the two ways the core admits now; (2) find out who is a builder by asking the identity provider; (3) a read-only leave opens what only reads, and everything else refuses it; (4) the acting service is named from the token, and the stream ends with the token that opened it. Out of scope: a leave that allows changes."

## Background

Since spec 003 the core admits two kinds of caller: a builder at the page, with a session, and an
actor the instance lists, carrying a token the identity provider issued for a builder. The second
asks a program to hold a person's own sign-in for as long as it acts for them. The smith has
decided not to: a sign-in is everything that person may do, everywhere.

The platform an instance runs on offers something narrower. A person gives one service a
**leave**: that service may read as them, for a while, and the person can end it at any moment.
Under a leave the service takes short-lived **leave tokens** from the platform. A leave token
names the person and the service, is admitted only from that service, and says nothing of the
person's roles.

The core admits neither today. A leave token is signed by the platform, not by the identity
provider; it names a service, not a listed actor; and it carries no builder role. This feature
admits a read-only leave: a listed **acting service** reads what the builder who gave the leave
may read, and follows a change. It opens nothing that changes anything. Because the leave token
does not say who is a builder, the core asks the identity provider.

## User Scenarios & Testing *(mandatory)*

### User Story 1 - A listed service reads the core under a builder's leave (Priority: P1)

A builder in a meeting gives the smith a leave. The smith, a service on the same platform as the
instance and listed by the instance's operator, calls the core with a leave token and nothing
else. It reads the instance, the builder's conversations and turns, proposals and changes, as the
builder could at the page. It cannot confirm, discard, cancel, start a conversation or ask: every
call that changes anything is refused. A service the operator has not listed is refused, and so
is a leave token that reaches the core from anywhere but the service it names.

**Why this priority**: It is the feature. With it alone the smith can read an instance for a
person without holding their sign-in, asking again as the page does.

**Independent Test**: Call every reading route of the core's API with a builder's leave token
from a listed service and see the answers the builder gets at the page; call every changing route
and see each refused; repeat the reads from a service that is not listed, from another service
with the same leave token, and from outside the platform, and see each refused.

**Acceptance Scenarios** *(each names a scenario in a living feature; none is written here)*:

- added `features/core/leave-access.feature`: A listed acting service reads the core under a builder's leave
- added `features/core/leave-access.feature`: An acting service sees the conversations of the person who gave the leave
- added `features/core/leave-access.feature`: A leave opens no call that changes anything
- added `features/core/leave-access.feature`: An acting service the instance does not list is refused
- added `features/core/leave-access.feature`: An instance that lists no acting service admits no leave
- added `features/core/leave-access.feature`: A listed acting service is never taken for an actor
- added `features/core/leave-access.feature`: A leave token sent by another service is refused
- added `features/core/leave-access.feature`: A leave token that arrives from outside the platform is refused
- added `features/core/leave-access.feature`: A leave token that cannot be verified is refused
- added `features/core/leave-access.feature`: A leave given by a person the identity provider does not know is refused
- `features/core/access.feature`: A builder's token opens the core without a session
- `features/core/access.feature`: A changing call with a session still needs the CSRF value

---

### User Story 2 - The identity provider says who is a builder (Priority: P2)

A leave token does not say whether the person holds the builder role. When one arrives, the core
asks the identity provider, by the person, and admits the call only if they are a builder. It
remembers the answer for a short while, so it does not ask on every call. When the builder role
is withdrawn, a new call is refused within a minute, even though the leave still stands; a
stream already open ends with its leave token. If the core cannot find out, it refuses.

**Why this priority**: Without it no leave can be admitted safely, since a leave given by anyone
the identity provider knows would open the core. It is second only because the first story cannot
be shown without some answer to "who is a builder"; this story makes that answer right over time.

**Independent Test**: Give a listed service a leave from a builder and one from an application
user: the first reads, the second is refused. Withdraw the builder role and read again after a
minute: refused, with the leave still standing. Make the identity provider unreachable and read
with a person the core has not asked about: refused, saying it could not find out.

**Acceptance Scenarios** *(each names a scenario in a living feature; none is written here)*:

- added `features/core/leave-access.feature`: A leave given by a person without the builder role is refused
- added `features/core/leave-access.feature`: A withdrawn builder role is refused within a minute under a leave that still stands
- added `features/core/leave-access.feature`: A person made a builder is admitted within a minute
- added `features/core/leave-access.feature`: The core refuses a leave when it cannot ask the identity provider
- added `features/core/leave-access.feature`: An instance that cannot ask about roles admits no leave

---

### User Story 3 - An acting service follows a change over several leave tokens (Priority: P3)

A change is under way and the smith shows it to the meeting. It follows the change under the
leave. A leave token lives five minutes and a change may run for much longer, so the stream ends
when the leave token that opened it expires; the smith takes a new one and follows again from the
last step it has. Over the whole change it receives every step once, in order, and the outcome.

**Why this priority**: The first story already lets the smith read a change by asking again. The
stream makes it live, and needs only that the rules spec 003 set for a token hold for a leave
token too.

**Independent Test**: Follow a change that outlasts one leave token, following again with a new
leave token each time the stream ends, and compare what arrived with the change's record: every
step once, in order, then the outcome.

**Acceptance Scenarios** *(each names a scenario in a living feature; none is written here)*:

- added `features/core/change-steps.feature`: An acting service follows a change under a leave
- added `features/core/change-steps.feature`: A stream opened under a leave ends when its leave token expires
- added `features/core/change-steps.feature`: An acting service follows a change to its outcome over several leave tokens
- added `features/core/change-steps.feature`: An acting service that is not listed does not follow a change

---

### Edge Cases

- The person ends the leave: the platform gives no new leave token. One already taken is admitted
  until it expires, a few minutes at most, as on every service of the platform. The core does not
  ask the platform about a leave.
- The builder role is withdrawn while a stream is open under a leave: the stream ends when its
  leave token expires, five minutes at most after it was opened, and following again is refused.
  Nothing is honoured past about six minutes after the withdrawal.
- The identity provider cannot be reached: an answer the core already holds is used until it is
  a minute old, and no longer. After that, and for a person never asked about, the call is
  refused, saying the core could not find out.
- A call carries a leave token and a session: the leave token alone decides, as a token does.
- A leave that allows more than reading, should the platform come to give one: it opens no more
  than a read-only leave until a later feature says otherwise.
- The operator lists the same name as an actor and as an acting service: they are two entries,
  and neither opens the other's way in.
- The instance's own application, or the core itself, sends a leave token: refused unless listed,
  as any service is.
- The person the leave token names was removed from the identity provider, or may no longer
  sign in there: refused, as a person who is not a builder, even if they still hold the role.

## Requirements *(mandatory)*

### Functional Requirements

**Admitting a leave**

- **FR-001**: The core MUST admit a call to its API that carries a leave token, with no session
  and no token of the identity provider, when every condition of FR-002 to FR-006 holds.
- **FR-002**: The leave token MUST be one the platform issued and has not expired; one that is
  malformed, expired or not the platform's is refused as a call with no session is.
- **FR-003**: The leave MUST have been given by a person who signed in with the instance's
  identity provider. A leave from a person another identity provider knows is refused.
- **FR-004**: The acting service MUST be one the instance's configuration lists, by its project
  and name. With no acting service listed, no leave opens the core, and the instance is as closed
  as it was before this feature.
- **FR-005**: The list MUST keep acting services and actors apart: an entry for one never admits
  the other, whatever their names.
- **FR-006**: The leave token MUST come from the service it names. The same leave token sent by
  another service, or arriving from outside the platform, is refused.
- **FR-007**: The two ways the core admits a caller today, a session at the page and a listed
  actor with a builder's token, MUST go on working unchanged.

**Who is a builder**

- **FR-008**: The core MUST decide whether the person a leave token names is a builder by asking
  the identity provider, and admit the call only when they may still sign in there and hold the
  builder role.
- **FR-009**: The core MAY remember an answer, and MUST NOT use one older than one minute: on a
  new call a withdrawn builder role is refused, and a granted one admitted, within a minute. A
  stream already open is not ended early; it ends with its leave token (FR-018).
- **FR-010**: When the core cannot find out, and holds no answer young enough, it MUST refuse
  until the identity provider answers, and say that it could not find out, in words distinct
  from "is not a builder". It MUST NOT fall back on an older answer.
- **FR-011**: An instance that has not been given the means to ask the identity provider about
  roles MUST admit no leave, and MUST say so to its operator when it starts; everything else
  works as before.
- **FR-012**: What the core holds to ask the identity provider MUST be given the narrowest
  standing the identity provider offers for reading a person's roles, and MUST be kept as the
  instance's other credentials are. The core MUST use it to read a person's roles and whether
  they may still sign in, and nothing else.

**What a leave opens**

- **FR-013**: A leave MUST open every route of the core's API that only reads: the instance,
  conversations and their turns, proposals, changes, and the stream of a change's steps.
- **FR-014**: A leave MUST open no route that changes anything: confirming and discarding a
  proposal, cancelling a change, starting a conversation, and asking in one are refused, saying
  that a leave only reads.
- **FR-015**: What an acting service reads MUST be the person's: their conversations and no other
  builder's.
- **FR-016**: A leave of any kind other than read-only MUST open no more than a read-only leave.

**Naming and the stream**

- **FR-017**: Wherever the core names the acting service, in a refusal, a log or a record, it
  MUST take the name from the leave token and never from what the call says.
- **FR-018**: A stream opened under a leave MUST end no later than its leave token expires, and
  following again with a new leave token from the last step received MUST neither miss nor repeat
  a step.
- **FR-019**: A refusal MUST say why in words that need no log to interpret and contain no part
  of the leave token. The core MUST NOT keep a leave token or write one to its logs.

### Key Entities *(include if feature involves data; each a term in the project glossary)*

- **Platform**: what an instance and its neighbours run on; it gives leaves and issues leave
  tokens.
- **Leave**: what a person gives one service so that it may read as them for a while; the person
  can end it at any moment.
- **Leave token**: what the platform issues to a service under a leave; names the person and the
  service, carries no roles, lives five minutes.
- **Acting service**: a service on the instance's platform that calls the core under a person's
  leave, named by its project and name. Never a builder, and not an actor.
- **Builder**: as today; for a leave, decided by the identity provider's answer and not by the
  token.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: A service holding only a builder's leave, and never the builder's sign-in, reads an
  instance and follows a change from confirmation to its outcome.
- **SC-002**: Under a leave, no call that changes anything succeeds: every one is refused.
- **SC-003**: A person whose builder role is withdrawn is refused on every new call under a
  standing leave within one minute of the withdrawal, and receives nothing from an open stream
  later than six minutes after it.
- **SC-004**: Over a change that outlasts three leave tokens, a follower that follows again each
  time receives every recorded step exactly once and in order.
- **SC-005**: Every way of calling the core that was refused before this feature, other than a
  builder's leave from a listed service, is still refused; an actor and a builder at the page
  notice no difference.
- **SC-006**: An operator who lists no acting service, or gives the instance no means to ask
  about roles, has an instance exactly as closed as before.

## Clarifications

### Session 2026-12-27

- Q: Do the proposed glossary terms stand (platform, leave, leave token, acting service)? → A: All
  four, as written, with their refused synonyms.
- Q: Does a leave open the instance and the lists of conversations and changes, beyond the five
  things the smith's note names? → A: Yes: every route that only reads.
- Q: How long may a withdrawn builder role still be honoured under a leave? → A: A new call is
  refused within one minute; a stream already open ends with its leave token, so nothing past
  about six minutes.
- Q: What does a call under a leave get when the identity provider cannot be reached and the
  remembered answer has run out? → A: Refused until the identity provider answers; no older
  answer is used.
- Q: Which client holds the standing to read a person's roles? → A: The core's own client, the
  one it signs people in with; no new secret. The identity provider's narrowest standing for it
  also reads people's profiles, so FR-012 asks for the narrowest offered.

## Assumptions

- **Decided before the design**: this feature is the read-only half of the smith's request; the
  core asks the identity provider who is a builder, and keeps no list of its own.
- **Listed acting services are an instance's configuration**, as listed actors are: named by
  whoever installs it, with no route to change the list.
- **The platform proves the sender.** The check that a leave token comes from the service it
  names is the platform's, made before the core's own code runs; the core relies on it and does
  not repeat it. The acting service calls the core as one service calls another.
- **The platform's rules for a leave hold.** How a leave is asked for, shown to the person, ended
  and counted is the platform's. The core never asks the platform whether a leave still stands;
  it is bound by the leave token's five minutes.
- **One more hand step at install.** Giving the core the means to ask about roles is done by
  whoever installs the instance, in the identity provider. Installing without hand steps is a
  later feature.
- **Nothing is recorded by a read.** This feature adds no record of who read what; the platform
  keeps its own.
- **Out of scope**: a leave that allows changes at this instance (confirm, discard, cancel, start
  a conversation, ask), which waits on the platform; the application an instance builds admitting
  a leave; removing the way an actor is admitted; installing an instance without hand steps.
