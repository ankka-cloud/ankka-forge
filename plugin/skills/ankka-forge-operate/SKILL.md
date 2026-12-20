---
name: ankka-forge-operate
description: Install, configure, observe and troubleshoot an ankka-forge instance — the organization, project and deploy token, Keycloak roles, client scope and client, GitHub tokens, the forge-secrets and forge-application Secrets, the core's descriptor and environment variables, deploying and redeploying the core, the proving epoch, the core's log and logger names, and failures at start-up, sign-in, turns and changes. Use when the task names FORGE_ variables, forge-secrets, the identity provider, ankka services, kubectl, the core's log, or an instance that will not start or whose changes fail.
---

# Operating an ankka-forge instance

An instance is one ankka service, `forge`, in a project of its own, configured by environment variables
and two Kubernetes Secrets. It creates the application's repository and services itself once a builder
confirms the first proposal.

## Rules

1. **One organization per instance.** The deploy token can deploy anything in its organization.
2. **Deploy the core before creating Secrets.** The namespace `ankka-<project>` exists only after the
   project's first service is applied; the core reports `Failed` until its Secrets exist, then recovers.
3. **Write credentials without a trailing newline.** The core trims; the application's sidecar may not.
4. **Two model keys.** `forge-secrets`/`model-key` is the core's; `forge-application`/`model-key` is the
   application's, read only by its sidecar.
5. **Deploy only a pushed image.** Otherwise the new pod cannot pull and the old one keeps serving.
6. **Redeploying the core is safe mid-change.** Changes resume; nothing outside happens twice; the
   application keeps answering. A turn in flight ends as not answered.
7. **The client scope is not optional.** The realm has no built-in scopes; without `ankka-forge` as a
   default scope, tokens carry no subject or roles.
8. **Never print or commit a credential.** Secrets are created with `kubectl` from files that are then
   deleted.

## Troubleshooting order

1. The page: a failed change's stage, reason and last attempt; a turn's reason for not answering; the
   instance's reachability list.
2. The core's log, by logger: `forge.platform.Startup$`, `forge.turn`, `forge.conversation`,
   `forge.builder`, `forge.model.<role>`.
3. `ankka services list` and `ankka services get <name>` for the three services, and
   `ankka services history <name>` for what was applied.
4. The repository's branch for the change and its workflow runs.

## Reference files

Open the one a task needs; each is one topic and stands alone.

### Get started

- `references/get-started/install.md` — Install a forge instance on an ankka installation, from an empty organization to a core whose start-up checks pass and whose page says it has no purpose yet.

### Concepts

- `references/concepts/core-and-application.md` — Why an instance is split into a fixed core the operator installs and an application the agent grows, what each holds, and where each runs.
- `references/concepts/changes.md` — The stages a change passes through from a confirmed proposal to a running application, how a version is proven and replaces the running one, what ends a change, and why nothing happens twice.

### Run and operate

- `references/deploy/identity-provider.md` — Create the two roles, the client scope and the confidential client a forge instance needs in the installation's Keycloak realm, and give people their roles.
- `references/deploy/github.md` — Prepare the GitHub account an instance creates its application's repository in, and the two tokens it needs — one to write the repository, one for the installation to pull images.
- `references/deploy/deploy-the-core.md` — Get the core's image and descriptor from a release or from the source, fill the descriptor in, deploy and expose it, and redeploy it safely while a change is in progress.
- `references/deploy/proving-copy.md` — Give an instance a new, empty proving copy by raising its proving epoch, what that costs, and what the next change says about it.
- `references/deploy/observe.md` — Where to see what an instance is doing — the core's page, the platform's view of its three services, the repository, and the core's log with its logger names.
- `references/deploy/troubleshooting.md` — Symptoms an operator or builder meets with a forge instance — a core that will not start, sign-in failures, turns that are not answered, changes that fail — and what each means.

### Reference

- `references/reference/configuration.md` — Every environment variable the core reads, with its default; the two Secrets and their keys; and what the core sets in the descriptors it applies to the application.
- `references/reference/application-repository.md` — What is in the repository an instance creates, which paths are protected and which the agent writes, how branches and commits are used, what the workflow does, and the access check's contract.
- `references/reference/limitations.md` — What a forge instance does not do, and the limits a builder or operator will meet — scope, the agent's toolbox, what proving can and cannot catch, and the platform's own gaps.
