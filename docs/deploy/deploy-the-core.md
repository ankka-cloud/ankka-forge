---
title: Deploy the core
description: Get the core's image and descriptor from a release or from the source, fill the descriptor in, deploy and expose it, and redeploy it safely while a change is in progress.
kind: guide
languages: [scala]
related: [reference/configuration.md, get-started/install.md, deploy/observe.md]
---

# Deploy the core

The core is an ordinary ankka service named `forge`, deployed with the `ankka` CLI from a descriptor that
sets its configuration and names its Secrets. Redeploying it is safe at any time: a change in progress
resumes where it was, and the application keeps answering throughout.

## The image and the descriptor

A [release](https://github.com/ankka-cloud/ankka-forge/releases) has both: the image is
`ghcr.io/ankka-cloud/ankka-forge:<version>`, for `linux/amd64`, and the descriptor that names it is
attached to the release page as `ankka-forge-<version>-service.json`.

To run a core built from the source instead, build both from `core/`. The version comes from git: the
nearest tag, with `-SNAPSHOT` for anything past it.

```bash
cd core
DOCKER_REPOSITORY=<registry> sbt -batch Docker/stage deployDescriptor
grep '"image"' target/deploy/service.json          # the name to push it under
docker buildx build --platform linux/amd64 -t <image> --push target/docker/stage
```

For a local installation on kind, `sbt Docker/publishLocal deployDescriptor` without `DOCKER_REPOSITORY`
and `kind load docker-image <image> --name ankka` are enough.

## Fill in the descriptor

The descriptor, `service.json` from here on, names every required variable, with a placeholder to
replace, and takes every credential by `secretKeyRef` from `forge-secrets`:

```json
{ "name": "FORGE_PUBLIC_URL", "value": "https://forge-<project>.<base domain>" },
{ "name": "FORGE_MODEL_KEY", "secretKeyRef": { "name": "forge-secrets", "key": "model-key" } }
```

Add any optional variable from [Configuration](../reference/configuration.md) to `env` in the same way.

## Deploy and expose

```bash
ankka services deploy forge <image> -f service.json --project <project>
ankka services expose forge --project <project>
```

`expose` is needed once; the core is then at `https://forge-<project>.<base domain>`, which must be
`FORGE_PUBLIC_URL`. Deploy only an image that has been pushed: the platform reports the new pod as unable
to pull its image, and keeps the previous version serving, until it can.

## Redeploy during a change

Every change and every turn is a durable workflow, kept awake by a durable timer. When the core comes
back, each picks up from its last completed step: a check run already requested is re-attached to, not
requested again, and a deployment already applied is recognised and not applied twice. A turn that was
mid-answer ends as not answered: "the turn was interrupted by a restart".

The application is not affected by the core's absence; only a change, which the core drives, replaces
it.

## Platform settings the core relies on

`core/src/main/resources/application.conf` raises two of ankka's defaults, and the core does not work
without them:

```hocon
ankka.ask-timeout = 15m
pekko.cluster.sharding.passivation.default-idle-strategy.idle-entity.timeout = 30m
```

A turn calls a model from a workflow step and may run for minutes, and the agents' tools wait on the
change's workflow; both are cut off at the ask timeout. An entity waiting on a model call receives no
messages and counts as idle, so at the default idle timeout a long turn would be stopped part-way.

## Resources

The descriptor asks for `instanceType: medium`. The core holds no generated code and no files; its work
is calls to GitHub, the model provider and the control plane, and its memory use is dominated by the
agents' conversations.
