# Quickstart: seeing a builder under a leave work

## By test

```bash
cd core
sbt "testOnly forge.api.LeaveAccessSuite forge.access.BuilderDirectorySuite forge.api.ChangeStreamSuite"
sbt test    # every suite, after the ankka upgrade and at the end
```

Expected: every scenario of `features/core/leave-access.feature` and the four leave scenarios
of `features/core/change-steps.feature` pass under their own names; the suites of specs 001 to
003 pass unchanged.

```bash
uvx --from "git+https://github.com/thinkmorestupidless/speckit-bdd@v0.2.0#subdirectory=checker" \
  speckit-bdd check --root . --glossary GLOSSARY.md --features features --specs specs --specs-from 003
uv run --project tools/docs docs check
```

Expected: `0 findings`; no documentation problems.

## By hand, on an installation of ankka 0.23

Needs an instance, a second service whose descriptor says `actsForPeople`, and a builder.

1. In Keycloak, on the core's client: turn on service accounts, and give the service account
   `view-users` of `realm-management` ([contracts/configuration.md](contracts/configuration.md)).
2. Set `FORGE_ACTING_SERVICES=<project>/<service>` on the core and deploy it.
3. From the second service, ask for a leave, have the builder give it, and call
   `GET http://<core's service name>/api/instance` under it: `200`, the instance.
4. `POST /api/conversations` under the same leave: `403 the leave is read only`.
5. Follow a change with `GET /api/changes/{id}/steps`; when the stream ends after five minutes,
   follow again with `?after=<n>`.
6. Withdraw the builder role in Keycloak; within a minute step 3 answers
   `403 the person does not have the builder role`.
7. Call the core's public address with the same leave token: `401`.

See [contracts/core-api.md](contracts/core-api.md) for every refusal.
