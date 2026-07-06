# Phase 2 — System architecture

## Deployment architecture

```mermaid
flowchart LR
  U[Browser / PWA] --> E[Nginx / WAF]
  E --> W[Angular Web]
  E --> A[Spring Boot API]
  A --> P[(PostgreSQL HA)]
  A --> R[(Redis)]
  A --> S[(S3 / MinIO)]
  A --> O[OCR adapters]
  A --> AI[AI gateway]
  A --> Q[Outbox relay]
  Q --> N[Workers / notifications]
  A --> OT[Metrics logs traces]
```

The initial deployable is a modular monolith. Contexts communicate through
application ports and domain events, never by reaching into another context's
repositories. PostgreSQL is the transactional authority. Redis is disposable
cache, rate-limit, and short-lived job state. Files are immutable S3 objects
addressed by metadata and SHA-256.

## Request and posting sequence

```mermaid
sequenceDiagram
  actor User
  participant API
  participant Policy
  participant Domain
  participant DB
  participant Outbox
  User->>API: POST command + Idempotency-Key + JWT
  API->>Policy: authorize(company, branch, permission)
  Policy-->>API: allowed
  API->>Domain: validated command
  Domain->>Domain: enforce state and accounting invariants
  Domain->>DB: aggregate + journal + audit (one transaction)
  Domain->>Outbox: event (same transaction)
  DB-->>API: commit
  API-->>User: 201 + resource version
  Outbox-->>Outbox: retryable asynchronous delivery
```

## Backend package structure

```text
com.businessflow
├── shared        errors, money, tenancy, audit, outbox, security
├── identity      users, roles, permissions, sessions, MFA
├── organization  companies, branches, periods, settings
├── party         customers, suppliers
├── sales         quotations, orders, invoices, receipts, returns
├── purchasing    POs, bills, expenses, approvals
├── inventory     catalog, warehouses, movements, costing
├── accounting    COA, journals, ledger, reconciliation, statements
├── tax           effective rules, VAT, WHT, filing workspaces
├── documents     metadata, versions, storage, OCR
├── insights      dashboard, projections, AI tools
└── notification  templates, preferences, delivery
```

Each context contains `domain`, `application`, `infrastructure`, and `api`.
Domain code has no Spring, HTTP, JPA, OCR, or AI dependency.

## Security

- External OIDC provider issues short-lived signed JWT access tokens; refresh
  tokens are rotated and stored only by the identity system in HttpOnly,
  Secure, SameSite cookies.
- API validates issuer, audience, signature, expiry, and token type. A membership
  lookup validates company/branch access; JWT claims alone do not grant tenancy.
- Argon2id for locally managed emergency credentials; envelope encryption using
  KMS for tax IDs, bank data, and provider secrets.
- CSRF is required for cookie-authenticated endpoints. Bearer-only APIs reject
  credentials in URLs. CSP, HSTS, MIME, frame and referrer headers are set at edge.
- Rate limits key on tenant, user, IP, and operation. Uploads are size/type
  constrained, quarantined, malware scanned, and served from a separate origin.
- Database roles separate migration, runtime, reporting, and backup privileges.

## Scale path

Partition large append-only tables by accounting month and company hash. Add
read replicas for reports, then extract document/OCR, notification, and analytics
workers first. Accounting posting remains a single consistency boundary until
measured contention requires a dedicated service.

## Architecture decisions

| Decision | Choice | Reason |
|---|---|---|
| Service topology | modular monolith + outbox | consistency and lower operational risk |
| Tenant model | shared schema, mandatory company key, future RLS | efficient SME density |
| IDs | UUID v7-compatible UUID | locality and globally safe generation |
| API | REST commands/resources; async jobs | predictable clients and long tasks |
| CQRS | separate read projections where needed | avoid premature dual persistence |
| Tax | versioned rules and snapshots | historical reproduction |

