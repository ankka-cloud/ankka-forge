---
title: Writing documentation
description: How ankka-forge's documentation is built and checked with ankka's docs tool, where a page goes, the rules every page follows, and how the skills are rendered.
kind: contributing
related: [contributing/development.md, reference/glossary.md]
---

# Writing documentation

ankka-forge's documentation is one tree of plain Markdown under `docs/`, and every way of reading it is a
rendering of that tree: the site, `llms.txt`, `llms-full.txt`, a Markdown copy of each page,
`docs-index.json`, and the agent skills under `plugin/skills/`. The tool that renders and checks it is
ankka's, taken as a dependency, and the rules are ankka's too; the page
[Writing documentation](https://docs.ankka.cloud/contributing/documentation/) in ankka's documentation
states every rule with its reason. This page says what is particular to this repository.

## The build

```bash
uv run --project tools/docs docs check    # every rule; exits 1 on a problem
uv run --project tools/docs docs sync     # refresh the rendered skills
uv run --project tools/docs docs build    # check, build the site, write the machine renderings
uv run --project tools/docs docs serve    # the site with live reload, while writing
```

The site lands in `target/docs-site`. The tool comes from ankka's repository, named in
`tools/docs/pyproject.toml` and pinned to a commit by `tools/docs/uv.lock` (`uv lock --upgrade --project
tools/docs` moves it). What it needs to know about this repository is `extra.docs` in `mkdocs.yml`.

## The documentation is not published

The repository is private and so is the documentation. The docs workflow builds and checks it on every
pull request that touches it and on every push to `main`, and keeps the built site as the run's
`docs-site` artifact. To read it, download that artifact and open `index.html`, or run `docs serve`.
`site_url` in `mkdocs.yml` is where it would be published; publishing is adding a Pages deploy job to the
workflow, as ankka-flow's has.

## Where a page goes

| Kind | Directory | The reader wants to |
|---|---|---|
| `tutorial` | `get-started/` | be walked from nothing to something working |
| `concept` | `concepts/` | understand how something works and why |
| `guide` | `build/` (a builder's tasks), `deploy/` (an operator's) | get one task done |
| `reference` | `reference/` | look one fact up |
| `contributing` | `contributing/` | change ankka-forge itself |

A new page is added to the `nav` in `mkdocs.yml` and to at least one skill's `pages:` list, or the check
fails.

## Frontmatter

Every page starts with `title`, `description` and `kind`. One optional key is this repository's:
`languages`, `scala` or `typescript`, for a page that shows code. `related` lists the pages a reader most
often needs next.

## Rules that bite

- **A page stands alone and tells no history.** A model most often reads one page, retrieved alone.
  Nothing that assumes the reader arrived from another page, and no requirement, task or research
  numbers; `docs check` refuses them outside `contributing/`. `specs/` is the record of how the forge
  came to be, not documentation, and pages do not link into it.
- **Links between pages are relative; anything else is a URL.** A link to a repository file is its
  GitHub URL.
- **Every fence names its language**, `text` for output and diagrams.
- **Facts come from the code.** Defaults, routes, rules and log lines on these pages are the code's;
  when the code changes, the page changes in the same commit.

## The skills

Two skills are curated under `tools/docs/skill/`, one `SKILL.md` each, and rendered by `docs sync` into
`plugin/skills/`, which is committed and checked:

| Skill | For |
|---|---|
| `ankka-forge` | What an instance is and how a builder uses it |
| `ankka-forge-operate` | Installing, configuring, observing and troubleshooting an instance |

Every page outside `contributing/` belongs to at least one skill; contributing pages belong to none,
because a skill is for using ankka-forge, not changing it.

`plugin/` is a Claude Code plugin, `ankka-forge`, that can be installed from a clone of this repository.
It is not published to the ankka marketplace.
