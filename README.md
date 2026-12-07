# DentistDSS Microservices

[![Backend CI](https://github.com/zhifeimi/dentistdss-microservices/actions/workflows/ci.yml/badge.svg)](https://github.com/zhifeimi/dentistdss-microservices/actions/workflows/ci.yml)
[![CodeQL](https://github.com/zhifeimi/dentistdss-microservices/actions/workflows/codeql.yml/badge.svg)](https://github.com/zhifeimi/dentistdss-microservices/actions/workflows/codeql.yml)

The backend for DentistDSS, a dental clinic decision-support system. It covers
clinic and staff management, appointments, clinical records, notifications,
audit logging and AI chat assistants. It is a set of Spring Boot and
Spring Cloud services. The web client is
[dentistdss-pwa](https://github.com/zhifeimi/dentistdss-pwa).

## Architecture

```text
PWA -> API Gateway -> Eureka-discovered services -> PostgreSQL / MongoDB / Redis
```

- `auth-service` issues RSA-signed JWTs.
- The API Gateway validates each token and routes `/api/<service>/...` to the
  services.
- Each service validates the token again as an OAuth2 resource server, using
  `security-common`.
- Config Server provides configuration, and Eureka provides service discovery.
- `db-migrations` owns the PostgreSQL schema (Flyway) and the per-service
  database roles.

| Module | Port | Responsibility |
| --- | --- | --- |
| `config-server` | 8888 | Spring Cloud Config |
| `discovery-server` | 8761 | Eureka service registry |
| `api-gateway` | 8080 | JWT validation, routing, rate limiting |
| `auth-service` | 8081 | Sign-up, login, OAuth2, JWT issuing |
| `clinic-service` | 8083 | Clinics, staff, public clinic directory |
| `genai-service` | 8084 | AI chat assistants (OpenAI-compatible provider) |
| `user-profile-service` | 8085 | User and patient profiles |
| `system-service` | 8086 | System settings |
| `audit-service` | 8087 | Tamper-evident audit log (MongoDB) |
| `notification-service` | 8088 | Email and in-app notifications |
| `appointment-service` | 8089 | Appointments and scheduling |
| `clinical-records-service` | 8090 | Clinical notes, treatment plans, dental images |
| `admin-server` | 9090 | Spring Boot Admin monitoring |
| `security-common` | – | Shared JWT resource-server configuration |
| `db-migrations` | – | Flyway migrations and database roles |

### Roles

| Role | Access |
| --- | --- |
| `SYSTEM_ADMIN` | Every clinic |
| `CLINIC_ADMIN`, `RECEPTIONIST`, `DENTIST` | Their own clinic only |
| `PATIENT` | Their own records |

### Public clinic directory

The frontend build prerenders clinic and suburb pages from two read-only,
unauthenticated clinic-service endpoints:

- `GET /api/public/clinics` returns every listed clinic
  (`{ generatedAt, clinics }`).
- `GET /api/public/clinics/{slug}` returns one clinic.
  - A retired slug answers `301` to the current one.
  - An unknown or unlisted clinic answers `404`.

The directory only includes clinics that are approved, active and opted in
(`listedPublicly`). It returns only public fields. Responses are cacheable
for five minutes, and the gateway rate-limits them per client IP
(`PUBLIC_API_RATE_LIMIT_*`).

## Getting started

You need JDK 25 and Docker.

```bash
./start-database-docker.sh   # PostgreSQL and MongoDB in Docker
./start-local.sh             # build (tests skipped) and start every service
./stop-local.sh
```

To run one service, start Config Server, Eureka and the databases it uses
first:

```bash
cd auth-service && ../mvnw spring-boot:run
```

To run the whole stack in Docker, built from source, use `./start-docker.sh`,
`./stop-docker.sh` and `./service-status.sh`.

### AI provider

`genai-service` calls one OpenAI-compatible Chat Completions endpoint:

```bash
OPENAI_BASE_URL=https://genai.example.invalid/v1
OPENAI_API_KEY=your_api_key
OPENAI_MODEL=your_model
```

## Build and test

```bash
./mvnw --batch-mode verify -Pprod                # what CI runs
./mvnw -pl api-gateway -am test                  # one module
./mvnw -pl api-gateway -Dtest=SomeTest test      # one test class
```

Database-backed tests need PostgreSQL and MongoDB. CI provides both.

## Deployment

Production runs on Kubernetes from the Helm chart in
[`deploy/chart`](deploy/chart/README.md), delivered by Argo CD. The release
workflow publishes images to GHCR and signs them. [`deploy/`](deploy/README.md)
also contains a Docker Compose fallback. Environment-specific addresses and
secrets are supplied privately and never committed.

## Security

Report vulnerabilities privately as described in
[SECURITY.md](.github/SECURITY.md). Do not open public issues for them.

## Contributing

See [CONTRIBUTING.md](.github/CONTRIBUTING.md) and the
[Code of Conduct](.github/CODE_OF_CONDUCT.md).

## License

This project is not open-source licensed. No license is granted, so all
rights are reserved. GitHub's Terms of Service allow viewing and forking on
GitHub only.
