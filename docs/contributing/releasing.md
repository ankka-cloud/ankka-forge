---
title: Releasing
description: What pushing a version tag publishes, what each part needs outside the repository, how to prove the release path locally first, and what to check afterwards.
kind: contributing
related: [contributing/documentation.md, contributing/platform-upgrade.md, deploy/deploy-the-core.md]
---

# Releasing

A release is a tag. Pushing `v0.1.0` to the repository publishes everything a version of ankka-forge
consists of, and nothing else ever publishes: not a merge, not a commit to `main`, not a command run by
hand. The workflow is
[`.github/workflows/release.yml`](https://github.com/ankka-cloud/ankka-forge/blob/main/.github/workflows/release.yml).

## What a tag publishes

| Job | Publishes | To |
|---|---|---|
| `release-page` | The release page, with generated notes | GitHub releases |
| `image` | The core's image, tagged with the version and `latest`; then the core's descriptor, naming that image and the ankka version it was built against, attached to the release page | `ghcr.io/ankka-cloud/ankka-forge` |
| `marketplace` | The documentation as a Claude Code plugin, at this version | The repository `ankka-cloud/ankka-marketplace` |

The same tag publishes the documentation site, from `docs.yml`, so the site and the plugin both describe
the newest release. The application template and the Builder's guidance are packed into the image and have
no version of their own.

A tag with a hyphen, such as `v0.2.0-rc.1`, is a pre-release. It gets the release page, marked as a
pre-release, and nothing else is published.

## The version is the tag

The version comes from git and from nowhere else. sbt-dynver reads the nearest tag: on the commit tagged
`v0.1.0` the build's version is `0.1.0`, and a commit past it or a tree with a changed file is a
`-SNAPSHOT`. Two rules follow.

- `version` is never set in `core/build.sbt`. Setting it overrides the tag without saying so.
- No tracked file holds the version. The plugin's manifest says `0.0.0` and `deploy/service.json` says
  `${IMAGE}`; the release writes the version into its own checkout.

The `image` job refuses a version that is not the tag's before it pushes anything.

## What nothing can undo

A published version is never replaced. Never move or re-push a tag that has published, and never publish
by hand; a mistake in a release is fixed by the next version. Re-running a failed job of a tag's workflow
is safe: the release page is found and left, the image is pushed again under the same tag, and the
`marketplace` job finds nothing to commit.

When the cause of a failure is in the workflow or the build, a re-run repeats it, because it runs the
workflow as it was at the tag. Fix it on `main` and release the next version.

## What has to exist outside the repository

| Needed | For | What it is |
|---|---|---|
| `RELEASE_APP_PRIVATE_KEY`, and the variable `RELEASE_APP_CLIENT_ID` | `marketplace` | The `ankka-release` GitHub App, which may write to `ankka-cloud/ankka-marketplace`. The organisation's, given to this repository |
| GitHub Pages, with "GitHub Actions" as its source and tags `v*` allowed to deploy | The site | A setting of the repository, with the domain `forge.ankka.cloud` |
| The package made public | `image` | A package on `ghcr.io` is private when first pushed; set `ankka-forge` to public in the package's settings, once |

The image is pushed with the workflow's own token and needs no secret. The `access` job runs first and
checks the app, so a release that lacks it fails before anything is published. `gh workflow run
release-access` asks the same at any time.

## Prove the path before the tag

The image and the descriptor as the `image` job builds them, without pushing:

```bash
cd core
DOCKER_REPOSITORY=ghcr.io/ankka-cloud sbt Docker/publishLocal deployDescriptor
grep '"image"' target/deploy/service.json
```

```text
    "image": "ghcr.io/ankka-cloud/ankka-forge:<version>",
```

The plugin the `marketplace` job would copy is current when `uv run --project tools/docs docs check`
passes.

## Cut a release

From `main`, with the pull request that leads to it merged:

```bash
git switch main && git pull
git tag v0.1.0
git push origin v0.1.0
```

Then check each thing it published:

- the tag's `release` and `docs` runs, every job green;
- the release page, with `ankka-forge-0.1.0-service.json` attached;
- `docker pull ghcr.io/ankka-cloud/ankka-forge:0.1.0`, from a machine not logged in to `ghcr.io`;
- `https://forge.ankka.cloud/`;
- the `ankka-forge` entry in ankka-marketplace's manifest, at the version.
