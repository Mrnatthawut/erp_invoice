# Phase 1 — Product requirements

## Product outcome

BusinessFlow gives a Thai SME one auditable source of truth from quotation and
purchase through stock, payment, double-entry accounting, management reports,
and tax preparation. The primary personas are owner, accountant, sales,
purchasing, warehouse, cashier, auditor, and external accountant.

## Principles and scope

- Every business record belongs to exactly one company; branch scope is
  explicit. Cross-company reads are forbidden by default.
- Posted commercial documents are immutable. Corrections use reversal, credit
  note, debit note, or a superseding version.
- Money uses `numeric(19,4)` internally, document currency and exchange rate.
  Reports round only at the prescribed output boundary.
- Inventory uses an append-only movement ledger. Available stock is a projection,
  never an editable master value.
- Journal entries must balance before posting. Draft entries do not affect
  ledgers or reports.
- Tax rules, form mappings, rates, effective dates, evidence, and approval state
  are data, not conditional code.
- OCR and AI suggestions always retain source evidence, confidence, model
  version, reviewer, and correction history. They cannot post autonomously.

## Bounded contexts

| Context | Aggregate roots | Key invariant |
|---|---|---|
| Identity | user, role, permission | least privilege; MFA policy |
| Organization | company, branch, fiscal period | tenant and period isolation |
| Party | customer, supplier | unique normalized tax identity per company |
| Sales | quotation, sales order, invoice, receipt | totals and state transitions |
| Purchasing | purchase order, bill, expense | approval and three-way match |
| Inventory | product, warehouse, stock movement | no unexplained stock mutation |
| Accounting | journal entry, account, bank reconciliation | debits equal credits |
| Tax | tax rule, tax transaction, filing workspace | effective-dated reproducibility |
| Documents | document, version, OCR job | immutable original and hash |
| Insights | dashboard projection, forecast | traceable source period |
| Notifications | template, delivery | consent, deduplication, retry |

## Core workflows

1. Quote → sales order → delivery → tax invoice → receipt → payment → journal.
2. Purchase order → goods receipt → supplier bill → approval → payment → journal.
3. Upload → malware scan → OCR → classify → human review → create draft record.
4. Close period → reconciliation → trial balance → statements → tax workspace →
   reviewer approval → export.

## Non-functional requirements

- Target: 100,000 companies, 10,000 concurrent interactive users, p95 read API
  under 400 ms and write API under 700 ms at documented payload limits.
- Availability target 99.9%; RPO ≤15 minutes and RTO ≤4 hours for the initial
  commercial tier. Enterprise targets are configurable.
- Thai/English, Buddhist Era presentation with Gregorian storage, Asia/Bangkok
  default, WCAG 2.2 AA, responsive down to 360 px.
- Append-only audit evidence, seven-year configurable retention, privacy export
  and deletion workflows subject to accounting retention holds.
- Idempotency keys for financial commands; optimistic locking; outbox events;
  OpenTelemetry-compatible telemetry.

## Definition of done

A feature is complete only with authorization tests, tenant-isolation tests,
validation and error contracts, audit events, observability, migration and
rollback guidance, accessibility checks, and user-facing acceptance tests.

