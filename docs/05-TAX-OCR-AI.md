# Phases 8–10 — Tax, OCR, and AI

## Thai tax engine

The product prepares records and printable/export artifacts; it does not assert
that a filing is legally compliant. A qualified Thai tax professional must
approve production form mappings and each ruleset release.

```mermaid
classDiagram
  class TaxRule {
    code
    jurisdiction
    taxType
    effectiveFrom
    effectiveTo
    rate
    conditionsJson
    legalReference
    approvalStatus
  }
  class TaxTransaction {
    sourceId
    taxPointDate
    taxableBase
    taxAmount
    ruleVersion
    evidenceId
  }
  class FilingWorkspace {
    formType
    period
    revision
    status
    generatedHash
  }
  TaxRule --> TaxTransaction
  FilingWorkspace o-- TaxTransaction
```

VAT supports output/input tax, zero-rated/exempt flags, disallowed input tax,
tax point, branch, original/correction, and evidence. PP30 is a review workspace
over frozen tax transactions, not a live dashboard sum. WHT records payer,
payee type, income category, rate, condition (deducted/grossed-up), certificate,
payment date, and PND3/PND53 mapping. Corporate and personal tax are estimates
with assumptions, exclusions, and explicit confidence—not filing decisions.

Tax rates and deadlines have effective intervals, jurisdiction, source URL,
source publication date, reviewer, four-eyes approval, and immutable release.
The seed VAT rate must not silently continue past its verified effective end.

## OCR pipeline

```mermaid
flowchart LR
  U[Upload] --> V[Validate + malware scan]
  V --> H[Hash + immutable store]
  H --> C[Classify]
  C --> X[OCR provider adapter]
  X --> N[Thai normalization]
  N --> E[Field/table extraction]
  E --> M[Supplier/customer match]
  M --> R[Human review]
  R --> D[Draft purchase/expense/sale/tax record]
```

Provider ports support Google Vision and Tesseract. Extraction retains bounding
boxes, raw text, confidence, provider/model, page, and corrections. Duplicate
detection combines file hash, tax ID, invoice number, date, and total. QR payload
parsing is isolated and never treated as proof of payment.

## AI assistant

The assistant uses read-only, permission-filtered tools for metrics, trends,
stock risk, receivables, VAT workspace, and forecasts. It cannot issue SQL,
change records, post journals, submit tax, or expose another tenant. Each answer
shows company/branch, period, currency, refresh time, assumptions, and links to
source reports.

Prompts and tool outputs are redacted, encrypted, retention-limited, and excluded
from provider training where contractually available. Evaluation sets cover Thai
language, prompt injection, cross-tenant leakage, arithmetic accuracy, and
unsupported tax advice. High-impact recommendations require human review.

