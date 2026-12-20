---
title: Install an instance
description: Install a forge instance on an ankka installation, from an empty organization to a core whose start-up checks pass and whose page says it has no purpose yet.
kind: tutorial
related: [deploy/identity-provider.md, deploy/github.md, deploy/deploy-the-core.md, reference/configuration.md]
---

# Install an instance

An instance is one core, deployed as an ankka service, in a project of its own. Installing it takes an
organization and a project on the installation, a GitHub account for the repository, two model keys,
two roles and a client in the identity provider, and two Kubernetes Secrets. The core creates
everything else itself, once a builder confirms the first proposal.

## What you need

- An ankka 0.22 installation, with the `ankka` CLI logged in to it as someone who can create an
  organization. The installation must be able to pull images from `ghcr.io`.
- `kubectl` access to the installation's cluster, to create Secrets: the platform has no command for
  them.
- Administrator access to the installation's identity provider (Keycloak, realm `ankka`).
- A GitHub account or organization the repository will be created in.
- Two Anthropic API keys: one for the core's agents, one for the agents the application may have.
- The core's descriptor, `ankka-forge-<version>-service.json`, from a
  [release](https://github.com/ankka-cloud/ankka-forge/releases). It names the core's image.

## 1. Make an organization and a project

The deploy token the core uses can deploy anything in its organization, so the organization holds
nothing but this instance:

```bash
ankka organizations create forge --name "Forge"
ankka projects create forge --name "Forge" --organization forge
ankka organizations tokens create forge --label forge --expires-in 365d   # prints the token once
```

Keep the token for the Secret in step 5. A deploy token lives 90 days unless told otherwise, and the
core stops being able to deploy when it expires.

## 2. Set up GitHub

Create two tokens for the account the repository will live in: one that can write repositories and
workflows (`repo`, `workflow`), and one that can only read packages (`read:packages`), which the
installation uses to pull the application's images. [Set up GitHub](../deploy/github.md) has the
details. The repository itself must not exist yet: the core creates it.

## 3. Set up the identity provider

In the realm `ankka`, make the roles `forge-builder` and `forge-application-user`, a client scope that
puts the subject, the roles and the audience into tokens, and a confidential client `ankka-forge`.
[Set up the identity provider](../deploy/identity-provider.md) walks through each screen. Give yourself
both roles while you are there.

## 4. Deploy the core once

A project's Kubernetes namespace, `ankka-<project>`, exists only after its first service is applied, so
the core goes first and its Secrets second. Save the
release's descriptor as `service.json`, fill in the placeholders in angle brackets and deploy it:

```bash
ankka services deploy forge ghcr.io/ankka-cloud/ankka-forge:<version> -f service.json --project forge
ankka services expose forge --project forge
```

The core reports `Failed` until its Secrets exist, and recovers by itself once they do.

## 5. Create the Secrets

Write each credential to a file with no trailing newline, then:

```bash
kubectl -n ankka-forge create secret generic forge-secrets \
  --from-file=github-token=github-token --from-file=registry-token=registry-token \
  --from-file=deploy-token=deploy-token --from-file=model-key=model-key \
  --from-file=oidc-client-secret=oidc-client-secret
kubectl -n ankka-forge create secret generic forge-application --from-file=model-key=application-model-key
```

Delete the files afterwards. `forge-application` is read only by the application's sidecar; the core
names it in the descriptors it applies and never reads it.

## 6. Check that it started

```bash
ankka services get forge --project forge
kubectl -n ankka-forge logs deploy/forge -c forge | grep start-up
```

```text
status      Ready
hostname    https://forge-forge.<base domain>
...
INFO  forge.platform.Startup$ - start-up: every dependency answered
```

At start-up the core sets the project's registry credential, reads the identity provider's keys, and
confirms it can reach the control plane, GitHub and the model provider. A dependency it cannot reach
is named on its page and in its log.

Open the core's address and sign in. The page says the instance has no purpose and no application.
[Your first application](first-application.md) gives it one.
