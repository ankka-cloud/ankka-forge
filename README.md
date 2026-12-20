# ankka-forge

An ankka service that builds itself. An operator installs a forge instance on an ankka
installation; a builder signs in, tells it what it is for, and the instance writes that as a
TypeScript service, checks it, proves it on a copy of itself and deploys it beside itself. Told
more, the same application grows. Asked, the instance answers questions about itself from what it
can read, and can change nothing while it does.

## Documentation

The documentation is in [`docs/`](docs/), plain Markdown that reads on GitHub. Start with
[`docs/index.md`](docs/index.md), then [Install an instance](docs/get-started/install.md) and
[Your first application](docs/get-started/first-application.md). To read it as a site:

```bash
uv run --project tools/docs docs serve
```

The docs workflow also builds the site on every push to `main` and keeps it as the run's `docs-site`
artifact. The specification, plan and design the forge was built from are in
[`specs/001-describe-build-deploy/`](specs/001-describe-build-deploy/).

## What is here

| Path | What it is |
|---|---|
| `core/` | The core: a Scala ankka service. `sbt test` |
| `application-template/` | The first commit of every application's repository: the platform's TypeScript template plus the fixed parts in `forge/`. `npm ci && npm test` |
| `deploy/` | The core's descriptor, `service.json`, to fill in |
| `tools/` | `render-template.sh` and `fetch-guidance.sh` for a platform upgrade, `check-builder-examples.sh`, and the docs tool's project |
| `docs/`, `mkdocs.yml` | The documentation |
| `plugin/` | A Claude Code plugin with the documentation's skills, rendered from `tools/docs/skill/` |

## Requirements

JDK 21, sbt, Node 24 and Docker to build and test; [uv](https://docs.astral.sh/uv/) for the
documentation. An ankka 0.21 installation, a GitHub account and two Anthropic API keys to run an
instance.
