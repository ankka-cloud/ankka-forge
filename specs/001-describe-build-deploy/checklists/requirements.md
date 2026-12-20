# Specification Quality Checklist: An Instance That Builds Itself — the Proof of Concept

**Purpose**: Validate specification completeness and quality before proceeding to planning
**Created**: 2026-10-01
**Feature**: [spec.md](../spec.md)

## Content Quality

- [x] No implementation details (languages, frameworks, APIs)
- [x] Focused on user value and business needs
- [x] Written for non-technical stakeholders
- [x] All mandatory sections completed

## Requirement Completeness

- [x] No [NEEDS CLARIFICATION] markers remain
- [x] Requirements are testable and unambiguous
- [x] Success criteria are measurable
- [x] Success criteria are technology-agnostic (no implementation details)
- [x] All acceptance scenarios are defined
- [x] Edge cases are identified
- [x] Scope is clearly bounded
- [x] Dependencies and assumptions identified

## Feature Readiness

- [x] All functional requirements have clear acceptance criteria
- [x] User scenarios cover primary flows
- [x] Feature meets measurable outcomes defined in Success Criteria
- [x] No implementation details leak into specification

## Notes

- **This specification replaces an earlier one** for a forge that builds many separate apps,
  kept in `superseded/spec-many-apps.md`. The feature directory keeps its name.
- **Named technologies are constraints, not leaked design.** GitHub, TypeScript, the platform's
  project template and the autonomous agent appear in the Context section, FR-017 and the
  Assumptions because they were decided before specification and bound the scope. How the core
  itself is built — its language, its components, how it talks to GitHub, how it checks who is
  signed in, how the access check is kept out of the agent's reach — is left to planning.
- **The audience is the platform's owner.** The feature is a proof of concept for a developer
  platform, so "non-technical stakeholder" is read as "someone who knows what ankka is and has
  not seen the forge's design". Terms such as repository, check run and deployment are the
  domain's own.
- **Decided with the owner**: a fixed core and a grown application, rather than an instance that
  rewrites the code it runs on; asking is read-only; two roles, holdable together, with one
  builder role covering both asking and changing; a permanent proving copy where every version
  is checked before it replaces the running application; the application at its own address
  behind an access check the agent cannot edit; a read-only sweep of stored records around each
  replacement; agents and topics allowed in the application. The last five are recorded in the
  spec's Clarifications section.
- **Decisions made as assumptions rather than questions**, each with a reasonable default and
  each reversible at `/speckit-clarify`: unchanged checks repeated against records earlier
  versions left in the proving copy; sign-in through the installation's identity provider, with
  roles given by the operator there; a model key for the application separate from the core's;
  one change at a time; the content of the reference journey.
- **Changed in planning and confirmed by the owner**: the core deploys through the control
  plane and the repository only checks and builds; the agent cannot add packages. Both are in
  the spec's Clarifications section and in research.md, "Departures from the specification".
- **Dependencies planning settled**: nothing outside the installation needs to reach it; the
  platform checks no identities for the services it runs, so the core and the access check do;
  and the platform provides no broker, so topics need one the operator supplies.
- **The thresholds in SC-001 (three of seven requests) and SC-006 (two of three questions) are
  judgements.** They are the proof of concept's own measurement, so the criteria also require
  every outcome to be recorded.
