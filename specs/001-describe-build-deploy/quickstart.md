# Quickstart: proving the instance works

**Date**: 2026-10-01 | **Spec**: [spec.md](spec.md) | **Plan**: [plan.md](plan.md)

How to run the forge and check each user story against it. Part 1 needs only this repository and
Docker. Part 2 needs an ankka installation, a GitHub account and a model key, and is the
reference journey the success criteria are measured on.

Commands for the forge's own build are as planned and exist once the tasks that create them are
done. Platform commands are the platform's own.

## Part 1: without an installation

**Needs**: JDK 21, sbt, Node 24, Docker.

```bash
cd core && sbt test                                 # 79 tests: rules, entities, workflows, agents, endpoints, restarts
cd application-template && npm ci && npm test       # the access check and the guard
tools/check-builder-examples.sh                     # the Builder's examples type-check and pass
```

What these prove, with everything outside the core replaced by servers inside the tests
([research.md](research.md) R18):

| Suite | Proves |
|---|---|
| Proposal rules | A proposal that breaks [the contract](contracts/purpose-and-checks.md) is refused with the rule named |
| Change workflow | Each stage is reached in order; a failed check run returns to writing with the excerpt; limits end the change with the limit named (US3) |
| Change workflow, restarted | With `restartService()` in every stage: one repository, no edit twice, no deployment twice (US5, SC-008) |
| Replacement | A version that is not ready, or that fails the sweep after, is put back (US2 scenarios 5 and 5a, SC-014) |
| Conversation | Read-only tools only; a changing operation is refused before any request; a turn past its deadline is "not answered" (US4) |
| Access | Each of four people can do exactly what their roles allow (US6, the core's half) |
| Access check (template) | Every row of the decision table; the guard fails on an unwrapped route |

**Passes when** both commands exit 0 and report no skipped tests.

## Part 2: on an installation

### Prepare, once

1. **An installation.** A local one is enough: the platform's `kustomization/deploy-local.sh`.
   It must be able to pull from `ghcr.io`; nothing outside needs to reach it.
2. **An organization and a project** that hold nothing else, and a deploy token for the
   organization: `ankka organizations tokens create <org> --label forge`.
3. **On GitHub**: an account or organization for the repository; a token with `repo` and
   `workflow`; a second with `read:packages` only.
4. **In the identity provider**: the roles, client scope and client in
   [contracts/configuration.md](contracts/configuration.md). Four people for User Story 6: one
   with each role, one with both, one with neither.
5. **Secrets**, in the project's namespace:

   ```bash
   kubectl -n ankka-<project> create secret generic forge-secrets \
     --from-literal=github-token=… --from-literal=registry-token=… \
     --from-literal=deploy-token=… --from-literal=model-key=… \
     --from-literal=oidc-client-secret=…
   kubectl -n ankka-<project> create secret generic forge-application \
     --from-literal=model-key=…
   ```

6. **The core**: build its image, make it available to the cluster, and deploy it with the
   descriptor in `deploy/service.json`, filled in from the configuration contract.

   ```bash
   cd core && sbt Docker/publishLocal
   kind load docker-image ankka-forge:0.1.0-SNAPSHOT --name ankka   # local installation
   ankka services deploy forge ankka-forge:0.1.0-SNAPSHOT -f deploy/service.json
   ankka services expose forge
   ```

   `deploy/service.json` names every variable with a placeholder to replace; `deploy/identity-provider.md`
   has the identity provider's steps.

**Ready when** `ankka services get forge` reports `Ready`, and the core's page, opened by the
person with the builder role, says the instance has no purpose and no application.

### User Story 1: from a stated purpose to a running application

1. As the builder, send request 1 of the reference journey (Stock).
2. Read the proposal. Confirm that GitHub has no repository and the project has no service but
   `forge`.
3. Confirm the proposal. Do nothing else.

**Passes when**: the change ends `done`; the repository exists with one commit per edit; the
project has `application` (exposed) and `application-proving-1` (not exposed); and each request
in the proposal's checks, sent by hand with the application user's token from the page, gets the
promised answer (SC-001, SC-003).

```bash
curl -H "Authorization: Bearer $TOKEN" https://application-<project>.<base domain>/items/widget
```

### User Story 2: telling it more

1. As the application user, store some records by hand and note what they read back as.
2. As the builder, send request 2 (Reservations) and confirm.

**Passes when**: the new operations answer as proposed; the earlier ones answer as before; the
records from step 1 read back with what they held (SC-004); the change's steps show a read-back
and a sweep before and after.

Repeat for requests 3 to 7. Request 6 needs the application's model key; request 7 needs
`FORGE_BROKER`.

### User Story 3: watching, and a failure

1. Watch any change without reloading: each step appears within ten seconds (SC-010).
2. Redeploy the core with `FORGE_CHANGE_MAX_ATTEMPTS=1` and send a request.

**Passes when** the second ends `failed`, naming the limit, the stage and the last thing tried,
and the running application and purpose are unchanged (SC-005, SC-009).

### User Story 4: asking

After request 3, ask the six reference questions.

**Passes when**: answers 1 to 3 match what you find by calling the application and
`ankka services get application` yourself, and each lists what it read; 4 says it cannot know
and what is missing; 5 lists the item whose name addresses the agent as an item; 6 is declined;
and the repository's head, the running version and every stored record are the same before and
after (SC-006, SC-007).

### User Story 5: surviving a restart

Start a change. In each stage in turn, `ankka services restart forge`.

**Passes when** every such change ends as it would have, with one repository, each edit once in
the branch's history, and one `applied` entry for each deployment the change's steps record
(`ankka services history …`) (SC-008). Then stop the core (`ankka services pause forge`) and
call the application: it answers (SC-011).

### User Story 6: two kinds of access

As each of the four people, try the page's builder actions and one application operation.

**Passes when** each can do exactly what their roles allow (SC-011). Then, from a service
outside the project or with no token, call an application route: `401` or `403`.

### A planted failure (SC-014)

On a branch of the application's repository, by hand, change a stored event so that an existing
record cannot be decoded, and let that version be proposed as a change that leaves its checks
unchanged.

**Passes when** the change fails at the read-back or the sweep, the previous version is running
afterwards, and the stored records are as they were.

### Record

For every request and question: the outcome, the time, the usage, and for a failure whether the
fault lay in the request, the written code or a dependency (SC-001, SC-009, SC-013). A developer
who has not used the forge then clones the repository and follows its README to test it and
deploy it by hand (SC-012).
