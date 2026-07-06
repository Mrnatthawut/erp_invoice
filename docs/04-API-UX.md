# Phases 4–6 — API and UX contract

## REST conventions

Base path `/api/v1`. JSON uses ISO-8601 Gregorian dates, UUIDs, decimal strings
for money, and IETF language tags. All writes accept `Idempotency-Key`.

```text
POST   /auth/sessions                 sign in through configured identity flow
POST   /auth/sessions/refresh         rotate session
DELETE /auth/sessions/current         revoke session
GET    /companies                     accessible companies
GET    /companies/{id}/dashboard      dashboard projection
GET    /customers                     page/filter/sort/search
POST   /customers                     create
GET    /customers/{id}                detail
PATCH  /customers/{id}                update using If-Match
POST   /sales/orders                  create draft
POST   /sales/orders/{id}/confirm     state transition
POST   /sales/invoices/{id}/post      immutable posting
POST   /purchases/documents:upload    upload and enqueue OCR
GET    /jobs/{id}                     asynchronous status
GET    /inventory/availability        warehouse/SKU availability
POST   /inventory/transfers           transfer command
GET    /accounting/trial-balance      report query
POST   /accounting/journals/{id}/post balanced posting
GET    /tax/filings                   filing workspaces
POST   /tax/filings/{id}/generate     produce review artifact
GET    /reports/{type}?format=pdf     authorized export job
```

Collection parameters: `page` (0-based), `size` (max 200), repeated `sort`,
`q`, and whitelisted filters. Responses use `items`, `page`, `size`,
`totalElements`, and `links`. Errors use RFC 9457 Problem Details with
`code`, `traceId`, and field-level `violations`. OpenAPI is the source for
generated TypeScript clients and contract tests.

## Information architecture

```text
Overview
Sales       Customers · Quotes · Orders · Invoices · Receipts · POS
Purchases   Suppliers · POs · Bills · Expenses · Approvals
Inventory   Products · Warehouses · Movements · Counts · Reorder
Accounting  COA · Journals · Banking · Reconciliation · Statements
Tax Center  VAT · WHT · PP30 · PND3 · PND53 · Calendar · Exports
Documents   Inbox · Search · Tags · OCR review · Versions
Reports
Assistant
Administration  Companies · Branches · Users · Roles · Settings · Audit
```

## Dashboard wireframe

```text
┌ Sidebar ┬ Company / Branch / Period        Search  Help  Alerts  User ┐
│         ├ Sales today ─ MTD ─ Gross profit ─ Net cash ─ VAT payable  │
│         ├ Sales & purchase trend (12 months) ┬ Business health       │
│         ├ Cash forecast / receivables aging  ├ Tax deadlines         │
│         ├ Top products ┬ Top customers       ├ Low stock             │
│         └ Exceptions requiring action / drill-through                │
└─────────┴─────────────────────────────────────────────────────────────┘
```

Desktop uses persistent navigation; tablet uses compact rail; mobile uses a
drawer and bottom actions. Dense accounting tables retain sticky headers,
keyboard navigation, saved views, column visibility, and export. Forms use
short progressive sections; document creation is a wizard with a persistent
totals panel. Every chart has a table alternative. Dark/light/system themes
meet contrast requirements.

## Representative acceptance criteria

- Switching company invalidates tenant cache, aborts inflight queries, and no
  prior-company data remains visible.
- A cashier cannot view cost/margin without permission even if manually calling
  the endpoint.
- Posting an unbalanced journal returns a domain error and writes no partial data.
- Replaying a posting command with the same idempotency key returns the original
  result.
- OCR values are visually mapped to the source region and require confirmation
  below confidence thresholds.
- Dashboard cards state currency, company/branch scope, date range, comparison,
  and last refresh time.

