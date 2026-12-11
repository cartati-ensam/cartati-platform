# ADR-0001 — Four repositories in one GitHub organization

- Status: accepted
- Date: 2026-12-11

## Context

The cahier requires one GitHub repository per team. The starter services, the contracts
and the shared environment belong to all three teams.

## Decision

`cartati-platform` (contracts, starter services, deployment, observability, docs) plus
`cartati-team-a`, `cartati-team-b`, `cartati-team-c`, all in the `cartati-ensam` organization.
Team repos have independent parent POMs and consume contracts by git tag.
The whole-system compose file references published images, never source folders.

## Consequences

- Contract changes are explicit (tag bump in a PR).
- No release coupling between teams through a shared Java library.
- Each team can build and test alone, using WireMock stubs of the others.
