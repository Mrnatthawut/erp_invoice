# Phase 11 — Deployment and operations

## Environments and delivery

CI compiles, tests, scans dependencies and images, creates SBOMs, signs immutable
images, and applies policy checks. CD promotes the same digest through integration,
UAT, and production with manual approval for database or tax-rule releases.
Migrations are expand/contract and run once with a dedicated database role.

Production uses at least two API replicas across failure domains, managed
PostgreSQL with point-in-time recovery, Redis HA, versioned object storage,
managed secrets/KMS, a CDN/WAF, and isolated workers. Compose is for local and
single-node evaluation, not the 100,000-company production topology.

## Observability

- Structured JSON logs include trace, tenant, user (pseudonymous), operation,
  result and duration; never document contents, tokens, or tax IDs.
- RED metrics for APIs and workers; saturation for DB pools, Redis, queues,
  storage and OCR/AI quotas.
- Business controls: unbalanced posting attempts, outbox lag, failed tax
  generation, OCR review backlog, notification retries and reconciliation drift.
- SLO alerts consume error budget and link to runbooks. Health endpoints separate
  liveness from readiness.

## Backup and recovery

Encrypted daily backups plus continuous WAL archive; object versioning with
replication; secrets and infrastructure definitions backed up separately.
Monthly automated restore validation and quarterly full DR exercises record
achieved RPO/RTO. Restoration requires dual approval and produces audit evidence.

## Runbooks

Required before launch: database saturation, failed migration, outbox backlog,
storage/provider outage, suspicious tenant access, credential compromise,
incorrect tax ruleset, corrupt report, data export/deletion, backup restore,
region failure, and provider cost spike.

