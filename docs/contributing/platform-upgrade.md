---
title: Upgrade the platform
description: Move the core and the application template to a new ankka release — the SDK and runtime versions, the rendered template, the Builder agent's guidance, and the model provider copy.
kind: contributing
related: [contributing/development.md, reference/application-repository.md]
---

# Upgrade the platform

The forge depends on one ankka release in four places: the core's SDK and runtime, the application
template rendered from the platform's TypeScript project template, the platform guidance the Builder
agent reads, and the core's own copy of the Anthropic model provider. An upgrade moves all four
together, so the agent is taught the SDK the template installs.

## 1. The core

Raise the ankka version in `core/build.sbt` and the `runtime` in `deploy/service.json`, then run the
core's tests. `core/src/main/resources/application.conf` overrides two platform settings, the ask timeout
and the idle passivation timeout; check that both still exist under the same names.

## 2. The template

```bash
tools/render-template.sh <ankka-repo> <version>
```

This renders the platform's TypeScript template at that release, the way `ankka init application
--language typescript` does, into `target/template-base/`, removes what the forge does not use (the
deploy workflow and the sample component), and prints how `application-template/` differs from it.
Review the difference and carry the platform's changes into `application-template/` by hand, keeping
the forge's own files: everything under `forge/`, and its edits to `package.json`, `tsconfig.json`,
`Dockerfile`, `.github/workflows/ci.yml` and `README.md`. Then:

```bash
cd application-template && npm install && npm test   # regenerates package-lock.json
tools/check-builder-examples.sh
```

`--init` writes `application-template/` from scratch instead, and adds the lockfile the platform's
template lacks and the repository's workflow requires.

The template's protected files are packed into the core at build time with their git blob SHAs, which
the core compares against every commit before deploying it. Nothing brings an existing application's
protected files up to date: an instance whose core carries a changed template fails every later
change's protected-path check, because the agent cannot write `forge/`. Upgrading the template of an
instance that already has an application means committing the new protected files to its `main` by
hand first.

## 3. The guidance

```bash
tools/fetch-guidance.sh <version>
```

This fetches the platform's guidance for writing TypeScript services at the tag `ankka-v<version>` of
the marketplace repository, from a clone beside this one when it has the tag, or from the tag's archive.
It writes the seven skills that apply to a TypeScript service under
`core/src/main/resources/guidance/skills/`, the reference pages behind them under `pages/`, and an
`index.json` of the pages.

The Builder agent's own instructions, `core/src/main/resources/instructions/builder.md`, teach by
example. `tools/check-builder-examples.sh` writes every example into a copy of the template and
type-checks and tests it, so an SDK change that breaks an example fails CI.

## 4. The model provider

`core/src/main/scala/forge/agents/AnthropicModel.scala` is a copy of the platform's Anthropic provider
with one correction: a tool call's input is rendered with the Anthropic SDK's JSON mapper, because the
platform's 0.9.1 provider renders it in a form that is not JSON and every real tool call reaches its tool
with no arguments. When a release fixes that, delete the copy and use the platform's provider in
`Forge.scala`; `AnthropicModelSuite` shows whether a release's provider keeps tool arguments.
