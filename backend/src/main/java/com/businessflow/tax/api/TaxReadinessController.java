package com.businessflow.tax.api;

import com.businessflow.shared.tenancy.TenantContext;
import com.businessflow.report.api.PdfDocumentFactory;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/tax")
public class TaxReadinessController {
    private final JdbcTemplate jdbcTemplate;
    private final PdfDocumentFactory pdfDocumentFactory;

    public TaxReadinessController(JdbcTemplate jdbcTemplate, PdfDocumentFactory pdfDocumentFactory) {
        this.jdbcTemplate = jdbcTemplate;
        this.pdfDocumentFactory = pdfDocumentFactory;
    }

    @GetMapping("/readiness")
    @PreAuthorize("hasAuthority('tax:read')")
    TaxReadinessResponse readiness(@RequestParam(required = false) String period) {
        UUID companyId = TenantContext.requiredCompanyId();
        YearMonth target = period == null || period.isBlank()
                ? YearMonth.now()
                : YearMonth.parse(period);
        LocalDate start = target.atDay(1);
        LocalDate end = target.atEndOfMonth();
        BigDecimal outputTax = taxAmount(companyId, "SALE", start, end);
        BigDecimal inputTax = taxAmount(companyId, "PURCHASE", start, end);
        BigDecimal payable = outputTax.subtract(inputTax).max(BigDecimal.ZERO);
        BigDecimal credit = inputTax.subtract(outputTax).max(BigDecimal.ZERO);
        long taxInvoices = countInvoices(companyId, start, end);
        long purchaseInvoices = countInvoices(companyId, "PURCHASE", start, end);
        long saleInvoices = countInvoices(companyId, "SALE", start, end);
        long pendingOcr = pendingOcr(companyId, start, end);
        long missingEvidence = missingEvidence(companyId, start, end);
        long exceptions = pendingOcr + missingEvidence;
        BigDecimal score = readinessScore(taxInvoices, exceptions);
        return new TaxReadinessResponse(
                target.toString(),
                start,
                end,
                outputTax,
                inputTax,
                payable,
                credit,
                saleInvoices,
                purchaseInvoices,
                pendingOcr,
                missingEvidence,
                score,
                scoreBand(score),
                List.of(
                        obligation("PP30", "ภ.พ.30", target, 15, payable, "VAT"),
                        obligation("PND3", "ภ.ง.ด.3", target, 7, BigDecimal.ZERO, "WITHHOLDING_TAX"),
                        obligation("PND53", "ภ.ง.ด.53", target, 7, BigDecimal.ZERO, "WITHHOLDING_TAX")),
                "ข้อมูลนี้เป็นตัวช่วยเตรียมข้อมูลภาษีและต้องตรวจสอบกับผู้เชี่ยวชาญ/ประกาศกรมสรรพากรก่อนยื่นจริง");
    }

    @GetMapping("/filings")
    @PreAuthorize("hasAuthority('tax:read')")
    TaxFilingWorkspace filings(@RequestParam(required = false) String period) {
        UUID companyId = TenantContext.requiredCompanyId();
        YearMonth target = period == null || period.isBlank()
                ? YearMonth.now()
                : YearMonth.parse(period);
        LocalDate start = target.atDay(1);
        LocalDate end = target.atEndOfMonth();
        TaxReadinessResponse readiness = readiness(period);
        List<VatLine> saleVat = vatLines(companyId, "SALE", start, end);
        List<VatLine> purchaseVat = vatLines(companyId, "PURCHASE", start, end);
        List<WhtLine> pnd3 = whtLines(companyId, "PND3", start, end);
        List<WhtLine> pnd53 = whtLines(companyId, "PND53", start, end);
        return new TaxFilingWorkspace(
                target.toString(),
                start,
                end,
                new FilingForm("PP30", "ภ.พ.30", readiness.outputTax(), readiness.inputTax(),
                        readiness.vatPayable(), readiness.vatCredit(), saleVat.size() + purchaseVat.size(),
                        readiness.obligations().getFirst().estimatedDueDate(),
                        "DRAFT_REVIEW_REQUIRED"),
                new FilingForm("PND3", "ภ.ง.ด.3", sumWhtBase(pnd3), BigDecimal.ZERO,
                        sumWhtTax(pnd3), BigDecimal.ZERO, pnd3.size(),
                        readiness.obligations().get(1).estimatedDueDate(),
                        "DRAFT_REVIEW_REQUIRED"),
                new FilingForm("PND53", "ภ.ง.ด.53", sumWhtBase(pnd53), BigDecimal.ZERO,
                        sumWhtTax(pnd53), BigDecimal.ZERO, pnd53.size(),
                        readiness.obligations().get(2).estimatedDueDate(),
                        "DRAFT_REVIEW_REQUIRED"),
                saleVat,
                purchaseVat,
                pnd3,
                pnd53,
                readiness.disclaimer());
    }

    @GetMapping(value = "/filings/{formType}.csv", produces = "text/csv; charset=UTF-8")
    @PreAuthorize("hasAuthority('tax:read')")
    ResponseEntity<String> filingCsv(
            @PathVariable String formType,
            @RequestParam(required = false) String period) {
        TaxFilingWorkspace workspace = filings(period);
        String normalized = normalizeForm(formType);
        String csv = switch (normalized) {
            case "PP30" -> pp30Csv(workspace);
            case "PND3" -> whtCsv(workspace.pnd3Lines());
            case "PND53" -> whtCsv(workspace.pnd53Lines());
            default -> throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Unknown tax form");
        };
        String filename = URLEncoder.encode(normalized + "-" + workspace.period() + ".csv", StandardCharsets.UTF_8)
                .replace("+", "%20");
        return ResponseEntity.ok()
                .contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(filename, StandardCharsets.UTF_8).build().toString())
                .body(csv);
    }

    @GetMapping(value = "/filings/{formType}.pdf", produces = MediaType.APPLICATION_PDF_VALUE)
    @PreAuthorize("hasAuthority('tax:read')")
    ResponseEntity<byte[]> filingPdf(
            @PathVariable String formType,
            @RequestParam(required = false) String period) {
        TaxFilingWorkspace workspace = filings(period);
        String normalized = normalizeForm(formType);
        FilingForm form = switch (normalized) {
            case "PP30" -> workspace.pp30();
            case "PND3" -> workspace.pnd3();
            case "PND53" -> workspace.pnd53();
            default -> throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Unknown tax form");
        };
        List<String> lines = new ArrayList<>();
        lines.add("Period: " + workspace.period());
        lines.add("Period start: " + workspace.periodStart());
        lines.add("Period end: " + workspace.periodEnd());
        lines.add("Due date: " + form.dueDate());
        lines.add("Output/Base: " + form.outputAmount());
        lines.add("Input/Credit: " + form.inputAmount());
        lines.add("Payable: " + form.payableAmount());
        lines.add("Credit: " + form.creditAmount());
        lines.add("Line count: " + form.lineCount());
        lines.add("Status: " + form.status());
        lines.add("");
        lines.add("Disclaimer: " + workspace.disclaimer());
        byte[] pdf = pdfDocumentFactory.simpleDocument("BusinessFlow Tax Filing " + normalized, lines);
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_PDF)
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(normalized + "-" + workspace.period() + ".pdf", StandardCharsets.UTF_8).build().toString())
                .body(pdf);
    }

    private BigDecimal taxAmount(UUID companyId, String direction, LocalDate start, LocalDate end) {
        BigDecimal value = jdbcTemplate.queryForObject("""
            SELECT coalesce(sum(vat_amount), 0)
            FROM tax_invoices
            WHERE company_id = ? AND direction = ?
              AND tax_invoice_date BETWEEN ? AND ?
              AND status <> 'CANCELLED'
            """, BigDecimal.class, companyId, direction, start, end);
        return value == null ? BigDecimal.ZERO : value;
    }

    private long countInvoices(UUID companyId, LocalDate start, LocalDate end) {
        Long value = jdbcTemplate.queryForObject("""
            SELECT count(*) FROM tax_invoices
            WHERE company_id = ? AND tax_invoice_date BETWEEN ? AND ?
            """, Long.class, companyId, start, end);
        return value == null ? 0 : value;
    }

    private long countInvoices(UUID companyId, String direction, LocalDate start, LocalDate end) {
        Long value = jdbcTemplate.queryForObject("""
            SELECT count(*) FROM tax_invoices
            WHERE company_id = ? AND direction = ? AND tax_invoice_date BETWEEN ? AND ?
            """, Long.class, companyId, direction, start, end);
        return value == null ? 0 : value;
    }

    private long pendingOcr(UUID companyId, LocalDate start, LocalDate end) {
        Long value = jdbcTemplate.queryForObject("""
            SELECT count(*)
            FROM documents d
            JOIN document_versions v
              ON v.document_id = d.id AND v.version = d.current_version
            WHERE d.company_id = ?
              AND d.document_type IN ('TAX_INVOICE','RECEIPT','BILL','SLIP')
              AND d.created_at::date BETWEEN ? AND ?
              AND v.ocr_status <> 'COMPLETED'
            """, Long.class, companyId, start, end);
        return value == null ? 0 : value;
    }

    private long missingEvidence(UUID companyId, LocalDate start, LocalDate end) {
        Long value = jdbcTemplate.queryForObject("""
            SELECT count(*)
            FROM tax_transactions
            WHERE company_id = ?
              AND tax_point_date BETWEEN ? AND ?
              AND evidence_document_id IS NULL
            """, Long.class, companyId, start, end);
        return value == null ? 0 : value;
    }

    private BigDecimal readinessScore(long taxInvoices, long exceptions) {
        if (taxInvoices == 0 && exceptions == 0) {
            return BigDecimal.valueOf(80);
        }
        BigDecimal penalty = BigDecimal.valueOf(exceptions)
                .multiply(BigDecimal.valueOf(100))
                .divide(BigDecimal.valueOf(Math.max(1, taxInvoices + exceptions)), 3, RoundingMode.HALF_UP);
        return BigDecimal.valueOf(100).subtract(penalty).max(BigDecimal.ZERO);
    }

    private String scoreBand(BigDecimal score) {
        int value = score.intValue();
        if (value >= 85) {
            return "EXCELLENT";
        }
        if (value >= 70) {
            return "GOOD";
        }
        if (value >= 50) {
            return "WARNING";
        }
        return "CRITICAL";
    }

    private TaxObligationSummary obligation(
            String formType,
            String formName,
            YearMonth period,
            int defaultDayOfNextMonth,
            BigDecimal estimatedAmount,
            String taxRuleType) {
        String reference = jdbcTemplate.query("""
            SELECT legal_reference_url
            FROM tax_rules
            WHERE tax_type = ?
            ORDER BY effective_from DESC, version DESC
            LIMIT 1
            """, (rs, row) -> rs.getString("legal_reference_url"), taxRuleType)
                .stream().findFirst().orElse(null);
        return new TaxObligationSummary(
                formType,
                formName,
                period.plusMonths(1).atDay(defaultDayOfNextMonth),
                estimatedAmount,
                reference,
                "SYSTEM_DEFAULT_REVIEW_REQUIRED");
    }

    private List<VatLine> vatLines(UUID companyId, String direction, LocalDate start, LocalDate end) {
        return jdbcTemplate.query("""
            SELECT tax.id, tax.number, tax.tax_invoice_date, tax.direction,
                   coalesce(customer.name, supplier.name, '-') AS party_name,
                   coalesce(customer.tax_id, supplier.tax_id, '-') AS tax_id,
                   tax.subtotal, tax.vat_amount, tax.total, tax.status
            FROM tax_invoices tax
            LEFT JOIN customers customer ON customer.id = tax.customer_id
            LEFT JOIN suppliers supplier ON supplier.id = tax.supplier_id
            WHERE tax.company_id = ? AND tax.direction = ?
              AND tax.tax_invoice_date BETWEEN ? AND ?
              AND tax.status <> 'CANCELLED'
            ORDER BY tax.tax_invoice_date, tax.number
            """, (rs, row) -> new VatLine(
                    rs.getObject("id", UUID.class),
                    rs.getString("number"),
                    rs.getObject("tax_invoice_date", LocalDate.class),
                    rs.getString("direction"),
                    rs.getString("party_name"),
                    rs.getString("tax_id"),
                    rs.getBigDecimal("subtotal"),
                    rs.getBigDecimal("vat_amount"),
                    rs.getBigDecimal("total"),
                    rs.getString("status")),
                companyId, direction, start, end);
    }

    private List<WhtLine> whtLines(UUID companyId, String formType, LocalDate start, LocalDate end) {
        return jdbcTemplate.query("""
            SELECT wht.id, wht.certificate_number, wht.payment_date, supplier.name AS supplier,
                   supplier.tax_id, wht.income_category, wht.form_type, wht.condition_code,
                   wht.taxable_base, wht.rate, wht.tax_amount, wht.status
            FROM withholding_taxes wht
            JOIN suppliers supplier ON supplier.id = wht.supplier_id
            WHERE wht.company_id = ? AND wht.form_type = ?
              AND wht.payment_date BETWEEN ? AND ?
            ORDER BY wht.payment_date, wht.certificate_number
            """, (rs, row) -> new WhtLine(
                    rs.getObject("id", UUID.class),
                    rs.getString("certificate_number"),
                    rs.getObject("payment_date", LocalDate.class),
                    rs.getString("supplier"),
                    rs.getString("tax_id"),
                    rs.getString("income_category"),
                    rs.getString("form_type"),
                    rs.getString("condition_code"),
                    rs.getBigDecimal("taxable_base"),
                    rs.getBigDecimal("rate"),
                    rs.getBigDecimal("tax_amount"),
                    rs.getString("status")),
                companyId, formType, start, end);
    }

    private BigDecimal sumWhtBase(List<WhtLine> lines) {
        return lines.stream().map(WhtLine::taxableBase).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private BigDecimal sumWhtTax(List<WhtLine> lines) {
        return lines.stream().map(WhtLine::taxAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private String normalizeForm(String formType) {
        return formType == null ? "" : formType.strip().toUpperCase().replace(".", "");
    }

    private String pp30Csv(TaxFilingWorkspace workspace) {
        StringBuilder builder = new StringBuilder("\uFEFFsection,number,date,direction,party_name,tax_id,subtotal,vat,total,status\n");
        for (VatLine line : workspace.saleVatLines()) {
            appendVat(builder, "SALE", line);
        }
        for (VatLine line : workspace.purchaseVatLines()) {
            appendVat(builder, "PURCHASE", line);
        }
        builder.append("SUMMARY,,,,,,")
                .append(workspace.pp30().outputAmount()).append(',')
                .append(workspace.pp30().payableAmount()).append(',')
                .append(workspace.pp30().creditAmount()).append(",")
                .append(workspace.pp30().status()).append('\n');
        return builder.toString();
    }

    private void appendVat(StringBuilder builder, String section, VatLine line) {
        builder.append(section).append(',')
                .append(csv(line.number())).append(',')
                .append(line.taxInvoiceDate()).append(',')
                .append(line.direction()).append(',')
                .append(csv(line.partyName())).append(',')
                .append(csv(line.taxId())).append(',')
                .append(line.subtotal()).append(',')
                .append(line.vatAmount()).append(',')
                .append(line.total()).append(',')
                .append(line.status()).append('\n');
    }

    private String whtCsv(List<WhtLine> lines) {
        StringBuilder builder = new StringBuilder("\uFEFFcertificate_number,payment_date,supplier,tax_id,income_category,form_type,condition,taxable_base,rate,tax_amount,status\n");
        for (WhtLine line : lines) {
            builder.append(csv(line.certificateNumber())).append(',')
                    .append(line.paymentDate()).append(',')
                    .append(csv(line.supplier())).append(',')
                    .append(csv(line.taxId())).append(',')
                    .append(csv(line.incomeCategory())).append(',')
                    .append(line.formType()).append(',')
                    .append(line.conditionCode()).append(',')
                    .append(line.taxableBase()).append(',')
                    .append(line.rate()).append(',')
                    .append(line.taxAmount()).append(',')
                    .append(line.status()).append('\n');
        }
        return builder.toString();
    }

    private String csv(Object value) {
        if (value == null) {
            return "";
        }
        String text = value.toString();
        if (text.contains(",") || text.contains("\"") || text.contains("\n") || text.contains("\r")) {
            return "\"" + text.replace("\"", "\"\"") + "\"";
        }
        return text;
    }

    public record TaxReadinessResponse(
            String period,
            LocalDate periodStart,
            LocalDate periodEnd,
            BigDecimal outputTax,
            BigDecimal inputTax,
            BigDecimal vatPayable,
            BigDecimal vatCredit,
            long saleTaxInvoices,
            long purchaseTaxInvoices,
            long pendingOcrDocuments,
            long missingEvidenceTransactions,
            BigDecimal readinessScore,
            String readinessBand,
            List<TaxObligationSummary> obligations,
            String disclaimer) {}

    public record TaxObligationSummary(
            String formType,
            String formName,
            LocalDate estimatedDueDate,
            BigDecimal estimatedAmount,
            String legalReferenceUrl,
            String ruleSource) {}

    public record TaxFilingWorkspace(
            String period,
            LocalDate periodStart,
            LocalDate periodEnd,
            FilingForm pp30,
            FilingForm pnd3,
            FilingForm pnd53,
            List<VatLine> saleVatLines,
            List<VatLine> purchaseVatLines,
            List<WhtLine> pnd3Lines,
            List<WhtLine> pnd53Lines,
            String disclaimer) {}

    public record FilingForm(
            String formType,
            String formName,
            BigDecimal outputAmount,
            BigDecimal inputAmount,
            BigDecimal payableAmount,
            BigDecimal creditAmount,
            int lineCount,
            LocalDate dueDate,
            String status) {}

    public record VatLine(
            UUID id,
            String number,
            LocalDate taxInvoiceDate,
            String direction,
            String partyName,
            String taxId,
            BigDecimal subtotal,
            BigDecimal vatAmount,
            BigDecimal total,
            String status) {}

    public record WhtLine(
            UUID id,
            String certificateNumber,
            LocalDate paymentDate,
            String supplier,
            String taxId,
            String incomeCategory,
            String formType,
            String conditionCode,
            BigDecimal taxableBase,
            BigDecimal rate,
            BigDecimal taxAmount,
            String status) {}
}
