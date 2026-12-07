# Canonical Database Credential Ownership Catalog and Validation Seam

## Context
DentistDSS database credential identities, PostgreSQL grants, MongoDB collection roles, Vault paths, ExternalSecrets, Compose environment variables, and contract tests are maintained independently across multiple files. This duplication makes it easy for grant mismatches, naming drift, or sequence omissions to occur silently.

## Decision
We establish a canonical, build/test-time Credential Ownership catalog in `dentistdss-microservices` that exhaustively declares the desired Data Scope (tables, sequences, collection actions, and explicit absences) for every Runtime Module and the Migration Owner. Existing Helm templates, Compose manifests, SQL migrations, and provisioning scripts remain hand-authored adapters validated against this catalog statically and via live closed-world CI tests. Pre-existing contradictions are tracked as expiring Accepted Deviations rather than silently changing deployed behavior or generating configuration.

## Status
Proposed — not yet implemented. Today only `ServiceRoleContractTest` and
`MongoCredentialContractTest` (in `db-migrations`) check part of this.
Vocabulary: see `CONTEXT.md`.
