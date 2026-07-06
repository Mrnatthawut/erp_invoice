# Phases 1–11 — Delivery plan

## Version policy

The initial UI is Angular 21.2 LTS with PrimeNG 21. Angular 22 is current, but
PrimeNG 21 declares Angular 21-only peer support and PrimeNG 22 is not published
as of 2026-07-06. Angular 22 adoption is gated on an officially compatible
PrimeNG release and a successful visual/accessibility regression suite; peer
dependency checks are not bypassed.

## Release increments

| Phase | Deliverable and acceptance gate | Future improvement |
|---|---|---|
| 1 Requirements | personas, workflows, NFRs, glossary; owner sign-off | industry templates |
| 2 Architecture | modular boundaries, threat model, ADRs, SLOs | regional active-active |
| 3 Data | normalized model, migrations, tenant tests, restore rehearsal | RLS and partitions |
| 4 UX | design tokens, responsive shell, accessible prototypes | offline POS |
| 5 Backend | identity/org/party, sales/purchase posting, inventory, accounting | service extraction |
| 6 Frontend | generated API client, workflows, state/query cache, E2E | installable PWA |
| 7 Reports | PDF/XLSX/CSV jobs, Thai fonts, reconciliation totals | custom report builder |
| 8 Tax | approved versioned rules, VAT/WHT workspaces and exports | RD format adapters |
| 9 OCR | storage, scan, extraction review, duplicate detection | custom Thai models |
| 10 AI | permission-safe tools, citations, evaluations and usage limits | forecast ensembles |
| 11 Deployment | HA topology, CI/CD, secrets, telemetry, DR drill | Kubernetes autoscaling |

## Module release order

1. Platform: identity, company/branch, RBAC, audit, settings, document storage.
2. Revenue: customer, product, quote/order/invoice/receipt, payment, receivables.
3. Spend: supplier, PO/bill/expense, approval, payable and OCR inbox.
4. Stock: warehouses, lots/expiry, transfers, counts, weighted-average costing.
5. Accounting: COA, auto-journal rules, journals, ledger, trial balance, P&L,
   balance sheet, cash flow, bank reconciliation and period close.
6. Tax/reports: VAT, WHT, PP30, PND3, PND53 preparation and printable artifacts.
7. Channels: POS, online order adapters, delivery, LINE OA/email/push.
8. Intelligence: health score, forecast, reorder and permission-safe assistant.

## Intelligence delivery increments

1. Governed metrics registry, accounting reconciliation, drill-through and timeline.
2. OCR canonical model, review workbench, duplicate detection and draft creation.
3. Deterministic Health Score v1 with completeness and driver explanations.
4. Accountant and tax assistant tools over reconciled snapshots/workspaces.
5. Forecast baselines, backtesting, registry, monitoring and inventory reorder.
6. Anomaly rules, scored investigation cases and human disposition workflow.
7. Executive/mobile dashboards and assistant evaluation/operations console.

The proposed counts of pages, APIs, tables and services are capacity indicators,
not success criteria. Interfaces are added only for accepted workflows; generated
CRUD and duplicated dashboards would increase attack surface and ownership cost
without increasing product value.

## Quality gates

- Unit coverage focuses on monetary, inventory, posting, state, and tax rules;
  mutation testing is required for calculation packages.
- Integration tests run against PostgreSQL/Redis/S3-compatible services.
- API compatibility, migration, tenant isolation, authorization, OWASP, SAST,
  dependency, container, accessibility, load, backup and restore tests block
  promotion as appropriate.
- Environments: local → ephemeral PR → integration → UAT → production. Production
  uses canary/blue-green deployment and forward-compatible migrations.

## Reporting acceptance

Purchase, sales, inventory, cash flow, P&L, balance sheet, expense, customer,
supplier, tax and VAT reports reconcile to source and ledger control accounts.
Every export records filters, period, timezone, locale, rule version, generator
version, actor, timestamp, and content hash. Printable invoice, receipt and tax
invoice templates support Thai fonts, company/branch identity, page continuation,
copy labels, and attachments.

## Operational acceptance

The production launch requires load evidence, penetration testing, privacy and
retention review, Thai accountant/legal review, monitoring dashboards, paging
runbooks, encrypted backup, successful restore exercise, incident process, and
support/admin tooling. No tax form is enabled without an approved mapping and
effective-dated rule release.
