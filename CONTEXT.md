# DentistDSS Data Access

This context names how independently deployed DentistDSS modules receive database identities and narrowly scoped access to shared persistence.

## Language

**Runtime Module**:
An independently deployed DentistDSS capability that accesses persistence under its own database identity.
_Avoid_: Application service, workload

**Database Credential**:
A named PostgreSQL role or MongoDB user through which exactly one Runtime Module authenticates. Secret values and storage records are representations of the credential, not the credential itself.
_Avoid_: Database secret, connection string

**Data Scope**:
The explicitly permitted PostgreSQL table and sequence operations, or MongoDB collection actions, assigned to one Database Credential. Explicit absence of access is also part of the scope.
_Avoid_: Schema

**Credential Ownership**:
The exclusive association between a Runtime Module, its Database Credential, and that credential's Data Scope. Secret storage and deployment projection represent this ownership but do not define it.
_Avoid_: Secret ownership, credential mapping

**Migration Owner**:
The privileged database identity that applies forward schema changes and assigns runtime grants. It is not owned by any Runtime Module and is never a runtime credential.
_Avoid_: Root credential, application owner
