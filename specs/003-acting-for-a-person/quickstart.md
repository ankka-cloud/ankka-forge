# Quickstart: seeing it work

## By test

```bash
cd core
sbt "testOnly forge.api.ActorAccessSuite forge.api.ActingRecordSuite forge.api.ChangeStreamSuite forge.application.StoredEventsSuite"
sbt test
```

Each test in the first three suites is named for a scenario in `features/core/`. From the
repository root, the features, the glossary and the spec agree when this prints `0 findings`:

```bash
uvx --from "git+https://github.com/thinkmorestupidless/speckit-bdd@v0.2.0#subdirectory=checker" \
  speckit-bdd check --root . --glossary GLOSSARY.md --features features --specs specs --specs-from 003
```

## By hand, against an instance

Prerequisites: an instance with `FORGE_ACTORS=ankka-smith`; in its realm, a client `ankka-smith`
with an audience mapper for the core's client ([contracts/configuration.md](contracts/configuration.md));
a builder, Carol; `TOKEN`, an access token for Carol issued to `ankka-smith`; `CORE`, the core's
address.

1. **The token opens the core.** `curl -H "Authorization: Bearer $TOKEN" $CORE/api/instance`
   answers `200` with the instance. Without the header: `401`. With a token for a person who is
   not a builder: `403`. With `FORGE_ACTORS` unset: `403`, naming the actor.
2. **Ask, and confirm on words.** Start a conversation and post a message asking for a change,
   with `{"text": "…", "reference": "u-1"}`; read the turn until it names a proposal. Confirm it
   with no body: `400 an actor needs a reference to confirm`. Confirm it with
   `{"reference": "u-2"}`: `201 { "id": "c-…" }`.
3. **The record.** `GET /api/changes/c-…` shows `"confirmedBy": "Carol"` and
   `"acting": { "actor": "ankka-smith", "reference": "u-2" }`. The page shows the same on the
   change. A change confirmed at the page shows `"acting": null`.
4. **The stream.** `curl -N -H "Authorization: Bearer $TOKEN" $CORE/api/changes/c-…/steps`
   prints the stage, then each step as it happens, a heartbeat when quiet, and the outcome, and
   ends. Interrupt it and run it again with `?after=<n>`: it resumes after step `n`.
5. **The page is as it was.** Sign in as Carol, confirm a proposal, watch the change: nothing
   differs but the "through" line on changes an actor made.

Expected throughout: [contracts/core-api.md](contracts/core-api.md).
