---
title: Set up GitHub
description: Prepare the GitHub account an instance creates its application's repository in, and the two tokens it needs — one to write the repository, one for the installation to pull images.
kind: guide
related: [reference/application-repository.md, reference/configuration.md, get-started/install.md]
---

# Set up GitHub

An instance keeps its application in one private GitHub repository, which the core creates on the first
confirmed change in the account or organization `FORGE_GITHUB_OWNER`, named `FORGE_GITHUB_REPOSITORY`.
The core needs two tokens: one that writes the repository and reads its workflow runs, and one that only
reads packages, which the installation uses to pull the application's images.

## The account

Any GitHub account or organization in which the first token's owner can create private repositories and
run Actions. Leave the repository for the core to create: it creates it private with an initial commit
and writes its template on top. A repository of that name that already exists is used as it is, with
the template written on top of `main` if `main` does not have it, so its history would not be the
instance's alone.

## The tokens

| Secret key | Scopes | Used for |
|---|---|---|
| `github-token` | `repo`, `workflow` | Creating the repository; writing commits and refs; reading workflow runs and their logs |
| `registry-token` | `read:packages` only | Given to the installation, as the project's registry credential, to pull `ghcr.io/<owner>/<repository>:<commit>` |

`FORGE_GITHUB_REGISTRY_USER` is the GitHub user the registry token belongs to. Keep the two tokens
separate: the registry token is handed to the platform and stored in the cluster as a pull secret, and
should be able to do nothing but read packages.

A token with an expiry stops the instance working when it expires: changes fail at their first GitHub
call, naming GitHub, and the installation cannot pull a new image.

## What the repository's workflow does

Every push to any branch runs `.github/workflows/ci.yml`: type-check and test, then build the image and
push it to `ghcr.io/<owner>/<repository>:<commit sha>` with the job's own `GITHUB_TOKEN`. The repository
holds no other secret and no credential for the installation. The image is a private package linked to
the repository. The core identifies a commit's run by its SHA and deploys the image tagged with it.

The workflow runs on GitHub's hosted runners and uses Actions minutes. Each attempt the agent checks is
one run; a change has at most 12 by default (`FORGE_CHANGE_MAX_ATTEMPTS`).

## GitHub Enterprise

Set `FORGE_GITHUB_API` to the Enterprise server's API base. Images are still named `ghcr.io/…`; an
Enterprise installation that publishes elsewhere is not supported.
