# Tasks: The Application Is Written in Rust

**Input**: [spec.md](spec.md), [plan.md](plan.md), [research.md](research.md)

## Phase 1: The platform release

- [X] T001 Move the core, the descriptor, the docs tool and the tools' defaults to ankka 0.22.0

## Phase 2: The template (stories 1 and 3)

- [X] T002 Render the platform's Rust template with `tools/render-template.sh --init`
- [X] T003 The `forge` crate: `access`, `api`, `guard`, `spec`, `topics`, `testing`
- [X] T004 `src/main.rs` with the guard test, `src/lib.rs`, the fixed `Cargo.toml` and lock, the pinned compiler
- [X] T005 `forge`'s tests: the decision table, the guard's refusals, and one beside the real sidecar
- [X] T006 `Dockerfile` with the dependencies in a layer of their own
- [X] T007 The repository's workflow: lint, test, image, caches; no formatting check
- [X] T008 The template's `README.md` and `docker-compose.yml`

## Phase 3: The Builder (stories 1 and 2)

- [X] T009 `tools/fetch-guidance.sh` for the Rust skills and pages; fetch at 0.22.0
- [X] T010 `instructions/builder.md` in Rust, by example
- [X] T011 `tools/check-builder-examples.sh` compiles, lints and tests every example
- [X] T012 The Conversation agent's scope: Rust, and what the fixed crates rule out
- [X] T013 Tool descriptions and the workspace's refusals name the Rust paths

## Phase 4: The core

- [X] T014 The agent's paths: `src/**` but `src/main.rs`, and `tests/**`; the pack excludes `target`
- [X] T015 The descriptor names the issuer; `KeysRefresh` and its state removed
- [X] T016 Calls go to `/_forge/call`; the probe goes to a route's own path and expects `401`
- [X] T017 `CheckOutput` for compiler diagnostics and the test harness
- [X] T018 The core's tests and fakes

## Phase 5: This repository

- [X] T019 CI's template job: lint, test, examples, image
- [X] T020 Every page, the skills and the README describe a Rust application
- [X] T021 The limitations page: what a Rust application cannot do

## Phase 6: On an installation

- [ ] T022 The application's workflow runs green on GitHub, and a second run is timed (SC-004)
- [ ] T023 A person's token is verified by the sidecar at the address the descriptor names (R4)
- [ ] T024 The stock room request reaches a running application in one change (SC-001)
- [ ] T025 A second change adds to it, and an earlier record still answers (SC-002, SC-003)
- [ ] T026 The three broken commits of story 3 produce no image (SC-005)
- [ ] T027 Measure the limits with a Rust application and state them (SC-007)
