# DentistDSS Helm chart

This is the primary deployment contract for the existing RKE2/Argo CD homelab
platform. GitHub Actions builds images; Argo CD renders this chart from the
`gitops-dev` or `gitops-prod` branch. Docker Compose remains the recovery and
single-host fallback.

## Platform contract

- dev namespace: `dev-dentistdss`; prod namespace: `prod-dentistdss`
- gateway address (`gateway.loadBalancerIP`), MetalLB pool
  (`gateway.addressPool`) and Vault URL (`externalSecrets.vaultServer`) are
  private per-environment values in the Argo CD Application's `valuesObject`;
  the chart refuses to render without them
- storage class: `local-path`
- secret store: namespace `SecretStore/homelab-vault-dentistdss`
- registry: `ghcr.io/zhifeimi`
- production ingress: Cloudflare Tunnel to the gateway address on port 8080
- backend pods are spread across RKE2 nodes by hostname
- dev uses non-surging rollouts, a 768 MiB Java container limit, and a 50% heap cap
- application logs go to stdout; `/tmp` remains RAM-backed for temporary files

The `bootstrap` image tag is intentionally non-runnable. The release workflow
creates the GitOps branches only after all commit-SHA images exist and replaces
that tag before Argo CD can reconcile the application.

Availability creation works during upgrades and rollbacks to clinic versions
that have `/holidays/closure` but not `/holidays/closures`. The new caller falls
back to validated per-date responses only when the range route is unsupported,
so clinic-service, appointment-service and notification-service do not need
special Argo CD sync waves.

## Vault records

Create these KV v2 records:

- `kv/apps/dentistdss/dev/runtime`
- `kv/apps/dentistdss/dev/genai-service-auth`
- `kv/apps/dentistdss/dev/service-auth/auth`
- `kv/apps/dentistdss/dev/service-auth/appointment`
- `kv/apps/dentistdss/dev/service-auth/clinical-records`
- `kv/apps/dentistdss/dev/service-auth/notification`
- `kv/apps/dentistdss/dev/db-credentials/{auth,clinic,user-profile,appointment,clinical-records,notification,system,audit,genai}`
- `kv/apps/dentistdss/dev/vercel-deploy-hook` (optional)
- `kv/apps/dentistdss/prod/runtime`
- `kv/apps/dentistdss/prod/genai-service-auth`
- `kv/apps/dentistdss/prod/service-auth/auth`
- `kv/apps/dentistdss/prod/service-auth/appointment`
- `kv/apps/dentistdss/prod/service-auth/clinical-records`
- `kv/apps/dentistdss/prod/service-auth/notification`
- `kv/apps/dentistdss/prod/db-credentials/{auth,clinic,user-profile,appointment,clinical-records,notification,system,audit,genai}`
- `kv/apps/dentistdss/prod/vercel-deploy-hook` (optional)

Each environment requires a `vault-dentistdss-token` Secret in its application
namespace. The token must have read access only to that environment's runtime
record. The chart creates the namespace-scoped SecretStore that consumes the
token; never restore the former cluster-wide Vault store.

Runtime records require:

```text
POSTGRES_PASSWORD
MONGO_INITDB_ROOT_PASSWORD
SPRING_CONFIG_USER
SPRING_CONFIG_PASS
REDIS_PASSWORD
ANONYMOUS_SESSION_FINGERPRINT_KEY
EMAIL_VERIFICATION_CODE_PEPPER
JWT_RSA_PRIVATE_KEY
JWT_RSA_PUBLIC_KEY
JWT_RSA_KEY_ID
GOOGLE_CLIENT_ID
GOOGLE_CLIENT_SECRET
MAIL_HOST
MAIL_PORT
MAIL_USERNAME
MAIL_PASSWORD
OPENAI_BASE_URL
OPENAI_API_KEY
OPENAI_MODEL
```

`MAIL_USERNAME` is also the outbound sender (`From`) address. Use a bare ASCII
email address: SMTPUTF8 is not enabled, and `notification-service` rejects an
invalid sender at startup.

(DATA-02: the runtime record no longer carries `SPRING_DATA_MONGODB_URI` /
`MONGODB_URI` — root-user URIs are retired; per-service Mongo URIs live in the
`db-credentials/*` records below.)

The chart never mounts the runtime record wholesale. `externalSecrets.records`
in `values.yaml` maps each Kubernetes Secret name to the record properties it
may contain, and one ExternalSecret is rendered per entry. Each service then
lists exactly the Secrets it needs under `services.<name>.secrets`, so a
compromised pod only reads the credentials for its own databases and keys.
Keep the record schema above and the `records` map in sync when adding keys.

The `dentistdss-genai` slice exposes only `OPENAI_BASE_URL`, `OPENAI_API_KEY`,
and `OPENAI_MODEL` to `genai-service` for its single self-hosted
OpenAI-compatible Chat Completions provider. Seed all three keys in each
environment's runtime record before applying the chart, even while the GenAI
Deployment is disabled, because its ExternalSecret still renders.

Each `genai-service-auth` record requires a dedicated gateway-to-GenAI key pair:

```text
GENAI_SERVICE_AUTH_PRIVATE_KEY
GENAI_SERVICE_AUTH_PUBLIC_KEY
GENAI_SERVICE_AUTH_KEY_ID
```

Use a single-line PKCS#8 private key and X.509 public key. The chart references
all three values only from `api-gateway`; `genai-service` receives only the
public key and key ID. Do not add these values to the broad runtime record.

Each `service-auth/<issuer>` record holds one dedicated RSA key pair per
issuing service:

```text
SERVICE_AUTH_PRIVATE_KEY
SERVICE_AUTH_PUBLIC_KEY
SERVICE_AUTH_KEY_ID
```

Issuers sign short-lived (30-second) audience-scoped RS256 credentials for
authenticated backend-to-backend calls. The chart wires the records as follows
(every reference is `optional: true` — until the records are seeded, issuers
stay dormant and target endpoints reject uncredentialed calls, as before):

- each issuer (`auth-service`, `appointment-service`,
  `clinical-records-service`, `notification-service`) receives its own private
  key and key ID from its own record;
- `notification-service` additionally trusts the public keys of `auth-service`
  (scope `notification:email`) and of `appointment-service` and
  `clinical-records-service` (scope `notification:send`);
- `audit-service` trusts `auth-service` (scope `audit:ingest`);
- `user-profile-service` trusts `notification-service` (scope
  `user:contact:read`).

Use a single-line PKCS#8 private key and X.509 public key per pair, and a
unique `SERVICE_AUTH_KEY_ID` per issuer. Do not reuse the JWT keys or the
gateway-to-GenAI keys, and never add these values to the broad runtime record.

Each optional `vercel-deploy-hook` record holds the Deploy Hook of the
`dentistdss` Vercel project (Vercel: Project Settings, Git, Deploy Hooks):

```text
VERCEL_DEPLOY_HOOK_URL   # https://api.vercel.com/v1/integrations/deploy/prj_.../...
```

Only `clinic-service` reads it (secret `dentistdss-vercel-deploy-hook`,
`optional: true`). When the public clinic directory changes (a clinic is
approved, edits its public details, opts in or out, or is removed),
clinic-service calls the hook at most once an hour so Vercel re-prerenders the
clinic and suburb pages. If the record is absent at pod startup, the trigger stays
dormant and the ExternalSecret reports a sync error; the API itself is unaffected. The
URL is a credential — anyone holding it can start deployments — so keep it out
of the runtime record and seed it on its own (a KV write replaces the whole
record):

```bash
vault kv put kv/apps/dentistdss/prod/vercel-deploy-hook \
  VERCEL_DEPLOY_HOOK_URL='https://api.vercel.com/v1/integrations/deploy/...'
```

After late seeding or rotation, wait for the ExternalSecret to synchronize the
new value: its `Ready` condition must be true and its `status.refreshTime` must
advance past the Vault write. Then roll clinic-service so it reads the new Secret;
running containers do not reload Secret-backed environment variables:

```bash
kubectl -n prod-dentistdss get externalsecret dentistdss-vercel-deploy-hook
kubectl -n prod-dentistdss rollout restart deployment/clinic-service
kubectl -n prod-dentistdss rollout status deployment/clinic-service --timeout=180s
```

Leave the dev record unseeded, or point it at a preview-branch hook, so a dev
cluster never rebuilds the production site. The SecretStore's Vault role must
be able to read this path, like the other records. `clinic-service` carries
`externalEgress: true` for this call.

Each `db-credentials/<service>` record holds that service's database
credentials (DATA-02). JDBC services hold their PostgreSQL role name and
password; the Mongo services hold their full per-service URI:

```text
db-credentials/auth|clinic|user-profile|appointment|notification|system:
  DB_USERNAME        # svc_<name with underscores>
  DB_PASSWORD
db-credentials/clinical-records:
  DB_USERNAME        # svc_clinical_records
  DB_PASSWORD
  MONGODB_URI        # mongodb://svc_clinical_records:<pw>@mongo:27017/dentistdss_files?authSource=admin
db-credentials/audit:
  SPRING_DATA_MONGODB_URI   # mongodb://svc_audit:<pw>@mongo:27017/dentistdss?authSource=admin
db-credentials/genai:
  SPRING_DATA_MONGODB_URI   # mongodb://svc_genai:<pw>@mongo:27017/dentistdss?authSource=admin
```

The chart renders one ExternalSecret per service from these records
(`dentistdss-db-<svc>` ×7, `dentistdss-mongo-<svc>` ×3), consumed via
`envFrom`. Application pods never see the PostgreSQL superuser or Mongo root
credentials: the owner password exists only on the postgres StatefulSet,
the `dentistdss-db-migrator` hook Job (below), and the operator's backup,
and `dentistdss-mongo` is root-bootstrap-only for the Mongo StatefulSet.
The Mongo URIs are themselves credentials — treat the `db-credentials/*`
records with the same care as the runtime record.

Schema migrations run in the `dentistdss-db-migrator` **pre-install /
pre-upgrade hook Job** (batch/v1, `helm.sh/hook-weight: -5`): it applies
the Flyway migrations as the migration owner BEFORE any application pod
rolls, reusing the auth-service image via Boot's PropertiesLauncher, and a
migration failure fails the hook and the rollout — services never boot
against an unmigrated schema. Application services run
`spring.flyway.enabled: false` (Hibernate `ddl-auto: validate` remains the
drift detector). On a fresh install Helm creates the StatefulSets first and
the hook waits; on upgrade the database is already running.

Rollout (per environment, in this order — pods fail fast until step 2 is
done, by design):

```bash
# 1. Generate per-service passwords and write the db-credentials/* records.
#    Deliberately separate from the runtime seeder: JWT keys and root
#    passwords are NOT rotated by adopting per-service credentials.
#    VAULT_ADDR and VAULT_CA_MANIFEST (the vault-ca ConfigMap manifest) come
#    from the private homelab configuration.
./deploy/scripts/seed-vault-db-credentials.sh dev   # or prod

# 2. Apply the same passwords to the databases (idempotent; reads passwords
#    from the environment, never from files — export them from Vault):
#    PGPASSWORD=<superuser> AUTH_SERVICE_DB_PASSWORD=... (seven vars) \
#      deploy/scripts/provision-db-roles.sh            # PostgreSQL roles
#    MONGO_ADMIN_URI=mongodb://dentistdss:<root>@mongo:27017/admin \
#      AUDIT_SERVICE_MONGO_PASSWORD=... GENAI_SERVICE_MONGO_PASSWORD=... \
#      CLINICAL_RECORDS_SERVICE_MONGO_PASSWORD=... \
#      deploy/scripts/provision-db-roles.sh            # MongoDB users
#    (kubectl exec into the postgres/mongo pods works too — see the script
#    header for both invocation styles.)

# 3. Upgrade the chart. The pre-upgrade hook Job applies/reconciles the
#    migrations (including V3's role/grant matrix) as the migration owner;
#    pods then start with only their per-service credentials — application
#    pods never hold the owner password.
```

## Database engine upgrades

PostgreSQL 18.4, MongoDB 8.0.28 (LTS), and Redis 8.10 are pinned in the
chart. **Do the engine upgrade BEFORE the DATA-02 rollout** so roles and
grants are provisioned once, on the final engines.

- **PostgreSQL 17 → 18**: a major upgrade CANNOT boot against an existing
  PG17 data directory (PG_VERSION mismatch). The supported homelab path is
  dump/restore:
  1. `kubectl exec statefulset/postgres -- pg_dump -U dentistdss dentistdss > pg17-dump.sql`
     (copy it off-node).
  2. Upgrade the chart with the new image, replacing the postgres PVC with
     a fresh volume (delete the PVC after confirming the dump is valid —
     the StatefulSet recreates it).
  3. `kubectl exec -i statefulset/postgres -- psql -U dentistdss dentistdss < pg17-dump.sql`.
  4. The migrator hook Job then reconciles V1–V3 (no-op on a restored
     schema) — proceed to the DATA-02 rollout.
  Verify the dump before deleting anything: `pg_restore --list`-equivalent
  sanity for plain SQL is a row count on `users`/`appointments`.
- **MongoDB 7.0 → 8.0**: set the featureCompatibilityVersion before and
  after the binary swap:
  1. `db.adminCommand({ setFeatureCompatibilityVersion: "7.0", confirm: true })`
  2. Upgrade the StatefulSet image to 8.0.28 and let it restart.
  3. `db.adminCommand({ setFeatureCompatibilityVersion: "8.0", confirm: true })`
- **Redis 7.4 → 8.10**: drop-in; the AOF volume carries over.

Seed each runtime record interactively without printing credentials:

```bash
# VAULT_ADDR and VAULT_CA_MANIFEST (the vault-ca ConfigMap manifest) come
# from the private homelab configuration.
./deploy/scripts/seed-vault-runtime.sh dev
./deploy/scripts/seed-vault-runtime.sh prod
```

This helper replaces the entire Vault runtime record and generates new
credentials. Use it only for a fresh install or a planned full rotation; do not
run it to add GenAI settings to an existing environment. Merge the three
`OPENAI_*` properties into an existing Vault record with a reviewed CAS update.

The helper generates independent database, Config Server, Redis, fingerprint,
verification-code pepper, and 3072-bit RSA JWT values. It prompts locally for
the Vault token, Google OAuth, SMTP, and OpenAI-compatible endpoint values.

## Workloads and network policy

The chart renders `postgres`, `mongo`, and `redis` StatefulSets alongside the
service Deployments. Redis is authenticated: it starts with
`--requirepass "$REDIS_PASSWORD"` from the `dentistdss-redis` Secret, and every
consumer in `values.yaml` receives `REDIS_HOST`/`REDIS_PORT` plus the password.
Production service configuration requires the Redis password with no default,
so a missing Secret fails startup instead of silently opening an
unauthenticated connection.

For a private self-hosted GenAI endpoint, set `genaiProviderEgress.cidrs` and
`genaiProviderEgress.port` in private environment values. The default empty
CIDR list adds no policy. A configured rule selects only this release's
`genai-service` pods and allows TCP to those CIDRs on that port. Keep private
endpoint addresses out of this repository.

NetworkPolicies default-deny the namespace and then allow only:

- intra-namespace traffic to application pods (databases excluded);
- PostgreSQL ingress from the seven JDBC services on 5432;
- MongoDB ingress from `clinical-records-service`, `audit-service`, and
  `genai-service` on 27017;
- Redis ingress from its ten consumers on 6379 (every service that
  validates access tokens through `security-common`);
- gateway-to-GenAI and external LoadBalancer ingress to `api-gateway`;
- DNS egress to `kube-system` and selected external egress for pods labeled
  `dentistdss.io/external-egress: "true"` (CGNAT and link-local ranges stay
  blocked): `auth-service`, `notification-service`, `genai-service`, and
  `clinic-service` (the frontend's Vercel Deploy Hook).

When a service gains or loses a database dependency, update both its
`secrets` list and the matching `allow-*-clients` policy.

`.github/workflows/release.yml` publishes every service image on each push to
`main`, mirrors the pinned `databaseImageTags` into `dentistdss-<name>`, and
cosign-signs all of them keylessly. Production Kyverno admits only those
signatures, pinned by digest: dispatching the workflow with a `sha-<40 hex>` tag
verifies each signature and writes the tag plus `global.imageDigests` to the
`gitops-prod` branch. Packages must be public, so no registry credential is
stored in the cluster.

## Validation

```bash
# ci/private-placeholders.yaml stands in for the private network values.
helm lint deploy/chart -f deploy/chart/values-dev.yaml -f deploy/chart/ci/private-placeholders.yaml
helm template dentistdss deploy/chart \
  --namespace dev-dentistdss \
  -f deploy/chart/values-dev.yaml -f deploy/chart/ci/private-placeholders.yaml |
  kubeconform -strict -ignore-missing-schemas -summary
```

ExternalSecret resources are skipped by `kubeconform` unless their CRD schema
is supplied separately.
