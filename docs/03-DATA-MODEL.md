# Phase 3 — Database design

## Core ER diagram

```mermaid
erDiagram
  USERS ||--o{ COMPANY_MEMBERSHIPS : has
  COMPANIES ||--o{ COMPANY_MEMBERSHIPS : grants
  ROLES ||--o{ COMPANY_MEMBERSHIPS : scopes
  ROLES }o--o{ PERMISSIONS : includes
  COMPANIES ||--o{ BRANCHES : owns
  COMPANIES ||--o{ CUSTOMERS : owns
  COMPANIES ||--o{ SUPPLIERS : owns
  COMPANIES ||--o{ PRODUCTS : owns
  PRODUCT_CATEGORIES ||--o{ PRODUCTS : groups
  COMPANIES ||--o{ WAREHOUSES : owns
  PRODUCTS ||--o{ INVENTORY_TRANSACTIONS : moves
  WAREHOUSES ||--o{ INVENTORY_TRANSACTIONS : records
  CUSTOMERS ||--o{ SALES_ORDERS : places
  SALES_ORDERS ||--|{ SALES_ORDER_ITEMS : contains
  SUPPLIERS ||--o{ PURCHASE_ORDERS : receives
  PURCHASE_ORDERS ||--|{ PURCHASE_ORDER_ITEMS : contains
  COMPANIES ||--o{ DOCUMENTS : stores
  DOCUMENTS ||--|{ DOCUMENT_VERSIONS : versions
  COMPANIES ||--o{ JOURNAL_ENTRIES : posts
  JOURNAL_ENTRIES ||--|{ JOURNAL_LINES : balances
  ACCOUNTS ||--o{ JOURNAL_LINES : receives
  COMPANIES ||--o{ TAX_TRANSACTIONS : reports
  TAX_RULES ||--o{ TAX_TRANSACTIONS : determines
  COMPANIES ||--o{ PAYMENTS : makes
  COMPANIES ||--o{ AUDIT_LOGS : records
```

## Physical rules

- Every tenant table has `company_id`, version, created/updated timestamps and
  actor IDs. Composite indexes begin with `company_id`.
- Business number uniqueness is `(company_id, document_type, fiscal_year,
  number)`, allocated transactionally and never reused.
- `journal_lines` and `inventory_transactions` are append-only after posting.
- References to heterogeneous source documents use a stable `source_type` plus
  UUID only at integration boundaries; core aggregate relationships use FKs.
- Search uses normalized columns and PostgreSQL GIN/trigram indexes added only
  after workload measurement.
- Personal data is separated from immutable financial facts so retention and
  anonymization can be enforced without corrupting ledgers.

The executable foundation is in
`backend/src/main/resources/db/migration/V1__foundation.sql`. Later migrations
add context-specific line details, partitioning, RLS policies, and read models.

## Data lifecycle

Draft → approved → posted → reversed/closed. Posted rows are not deleted.
Operational soft deletion is `archived_at`; retention jobs produce signed
manifests. Backups use encrypted PostgreSQL base backups plus WAL archiving and
versioned object storage, with quarterly restore tests.

