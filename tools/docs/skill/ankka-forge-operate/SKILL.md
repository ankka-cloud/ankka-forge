---
name: ankka-forge-operate
description: Install, configure, observe and troubleshoot an ankka-forge instance — the organization, project and deploy token, Keycloak roles, client scope and client, GitHub tokens, the forge-secrets and forge-application Secrets, the core's descriptor and environment variables, deploying and redeploying the core, the proving epoch, the core's log and logger names, and failures at start-up, sign-in, turns and changes. Use when the task names FORGE_ variables, forge-secrets, the identity provider, ankka services, kubectl, the core's log, or an instance that will not start or whose changes fail.
pages:
  - get-started/install.md
  - deploy/identity-provider.md
  - deploy/github.md
  - deploy/deploy-the-core.md
  - deploy/proving-copy.md
  - deploy/observe.md
  - deploy/troubleshooting.md
  - reference/configuration.md
  - reference/application-repository.md
  - reference/limitations.md
  - concepts/core-and-application.md
  - concepts/changes.md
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
