package com.businessflow.risk.api;

import com.businessflow.shared.api.PageResponse;
import com.businessflow.shared.domain.DocumentNumberService;
import com.businessflow.shared.tenancy.TenantContext;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/risks")
public class RiskController {
    private final JdbcTemplate jdbcTemplate;
    private final DocumentNumberService documentNumberService;

    public RiskController(JdbcTemplate jdbcTemplate, DocumentNumberService documentNumberService) {
        this.jdbcTemplate = jdbcTemplate;
        this.documentNumberService = documentNumberService;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('risk:read')")
    PageResponse<RiskCaseResponse> cases(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size,
            @RequestParam(defaultValue = "OPEN") String status) {
        UUID companyId = TenantContext.requiredCompanyId();
        int safeSize = Math.max(1, Math.min(size, 200));
        int safePage = Math.max(0, page);
        String statusFilter = status.strip().toUpperCase();
        Long total = jdbcTemplate.queryForObject("""
            SELECT count(*) FROM risk_cases
            WHERE company_id = ? AND (? = 'ALL' OR status = ?)
            """, Long.class, companyId, statusFilter, statusFilter);
        List<RiskCaseResponse> items = jdbcTemplate.query("""
            SELECT rc.id, rc.case_number, rc.category, rc.severity, rc.risk_score,
                   rc.status, rc.subject_type, rc.subject_id, rc.disposition,
                   rc.disposition_reason, rc.created_at, rc.updated_at,
                   coalesce(sig.explanation_th, '') AS explanation,
                   coalesce(sig.evidence_json::text, '{}') AS evidence_json
            FROM risk_cases rc
            LEFT JOIN LATERAL (
              SELECT explanation_th, evidence_json
              FROM risk_signals
              WHERE risk_case_id = rc.id
              ORDER BY detected_at DESC
              LIMIT 1
            ) sig ON true
            WHERE rc.company_id = ? AND (? = 'ALL' OR rc.status = ?)
            ORDER BY
              CASE rc.severity WHEN 'CRITICAL' THEN 1 WHEN 'HIGH' THEN 2 WHEN 'MEDIUM' THEN 3 ELSE 4 END,
              rc.created_at DESC
            LIMIT ? OFFSET ?
            """, (rs, row) -> new RiskCaseResponse(
                    rs.getObject("id", UUID.class),
                    rs.getString("case_number"),
                    rs.getString("category"),
                    rs.getString("severity"),
                    rs.getBigDecimal("risk_score"),
                    rs.getString("status"),
                    rs.getString("subject_type"),
                    rs.getObject("subject_id", UUID.class),
                    rs.getString("explanation"),
                    rs.getString("evidence_json"),
                    rs.getString("disposition"),
                    rs.getString("disposition_reason"),
                    rs.getObject("created_at", OffsetDateTime.class),
                    rs.getObject("updated_at", OffsetDateTime.class)),
                companyId, statusFilter, statusFilter, safeSize, safePage * safeSize);
        return PageResponse.of(items, safePage, safeSize, total == null ? 0 : total);
    }

    @PostMapping("/scan")
    @PreAuthorize("hasAuthority('risk:investigate')")
    @Transactional
    RiskScanResponse scan() {
        UUID companyId = TenantContext.requiredCompanyId();
        UUID branchId = firstBranch(companyId);
        int created = 0;
        created += scanMissingSalesTaxInvoices(companyId, branchId);
        created += scanMissingPurchaseTaxInvoices(companyId, branchId);
        created += scanDuplicateSupplierInvoices(companyId, branchId);
        created += scanLowStock(companyId, branchId);
        created += scanStaleOcr(companyId, branchId);
        created += scanLargePurchaseOutliers(companyId, branchId);
        Map<String, Object> summary = jdbcTemplate.queryForMap("""
            SELECT count(*)::numeric AS open_cases,
                   coalesce(avg(risk_score), 0) AS average_score
            FROM risk_cases
            WHERE company_id = ? AND status = 'OPEN'
            """, companyId);
        return new RiskScanResponse(
                created,
                ((Number) summary.getOrDefault("open_cases", BigDecimal.ZERO)).intValue(),
                (BigDecimal) summary.getOrDefault("average_score", BigDecimal.ZERO));
    }

    @PatchMapping("/{id}")
    @PreAuthorize("hasAuthority('risk:investigate')")
    @Transactional
    RiskCaseResponse update(@PathVariable UUID id, @Valid @RequestBody RiskDispositionRequest request) {
        UUID companyId = TenantContext.requiredCompanyId();
        int updated = jdbcTemplate.update("""
            UPDATE risk_cases
            SET status = ?, disposition = ?, disposition_reason = ?, updated_at = now(),
                resolved_at = CASE WHEN ? IN ('RESOLVED','DISMISSED') THEN now() ELSE resolved_at END
            WHERE id = ? AND company_id = ?
            """, request.status(), request.disposition(), request.dispositionReason(),
                request.status(), id, companyId);
        if (updated == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Risk case not found");
        }
        return find(companyId, id);
    }

    private int scanMissingSalesTaxInvoices(UUID companyId, UUID branchId) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
            SELECT id, number, total, vat_amount
            FROM sales_invoices
            WHERE company_id = ? AND status <> 'VOID' AND vat_amount > 0 AND tax_invoice_id IS NULL
            ORDER BY invoice_date DESC
            LIMIT 100
            """, companyId);
        int created = 0;
        for (Map<String, Object> row : rows) {
            created += createCaseIfAbsent(companyId, branchId, "DOCUMENT_GAP", "HIGH",
                    new BigDecimal("72"), "SALES_INVOICE", (UUID) row.get("id"),
                    "SALE_TAX_INVOICE_MISSING",
                    "ใบแจ้งหนี้ขาย " + row.get("number") + " มี VAT แต่ยังไม่ได้ออกใบกำกับภาษี",
                    json(Map.of("number", row.get("number"), "total", row.get("total"), "vat", row.get("vat_amount"))));
        }
        return created;
    }

    private int scanMissingPurchaseTaxInvoices(UUID companyId, UUID branchId) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
            SELECT id, number, total, vat_amount
            FROM purchase_invoices
            WHERE company_id = ? AND status <> 'VOID' AND vat_amount > 0 AND tax_invoice_id IS NULL
            ORDER BY invoice_date DESC
            LIMIT 100
            """, companyId);
        int created = 0;
        for (Map<String, Object> row : rows) {
            created += createCaseIfAbsent(companyId, branchId, "DOCUMENT_GAP", "MEDIUM",
                    new BigDecimal("64"), "PURCHASE_INVOICE", (UUID) row.get("id"),
                    "PURCHASE_TAX_INVOICE_MISSING",
                    "ใบแจ้งหนี้ซื้อ " + row.get("number") + " มี VAT แต่ยังไม่ได้ผูกใบกำกับภาษีซื้อ",
                    json(Map.of("number", row.get("number"), "total", row.get("total"), "vat", row.get("vat_amount"))));
        }
        return created;
    }

    private int scanDuplicateSupplierInvoices(UUID companyId, UUID branchId) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
            SELECT (array_agg(id ORDER BY created_at DESC))[1] AS subject_id,
                   supplier_id, supplier_invoice_number,
                   count(*) AS duplicate_count, sum(total) AS total_amount
            FROM purchase_invoices
            WHERE company_id = ? AND nullif(trim(coalesce(supplier_invoice_number, '')), '') IS NOT NULL
            GROUP BY supplier_id, supplier_invoice_number
            HAVING count(*) > 1
            LIMIT 100
            """, companyId);
        int created = 0;
        for (Map<String, Object> row : rows) {
            created += createCaseIfAbsent(companyId, branchId, "DUPLICATE_BILL", "CRITICAL",
                    new BigDecimal("91"), "PURCHASE_INVOICE", (UUID) row.get("subject_id"),
                    "DUPLICATE_SUPPLIER_INVOICE_NUMBER",
                    "พบเลขที่ invoice ผู้จำหน่ายซ้ำ: " + row.get("supplier_invoice_number"),
                    json(Map.of("supplierInvoiceNumber", row.get("supplier_invoice_number"),
                            "duplicateCount", row.get("duplicate_count"),
                            "totalAmount", row.get("total_amount"))));
        }
        return created;
    }

    private int scanLowStock(UUID companyId, UUID branchId) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
            SELECT p.id, p.sku, p.name, p.minimum_stock,
                   coalesce(sum(i.quantity_on_hand), 0) AS on_hand
            FROM products p
            LEFT JOIN inventory i ON i.company_id = p.company_id AND i.product_id = p.id
            WHERE p.company_id = ? AND p.status <> 'ARCHIVED'
            GROUP BY p.id, p.sku, p.name, p.minimum_stock
            HAVING coalesce(sum(i.quantity_on_hand), 0) <= p.minimum_stock
            LIMIT 100
            """, companyId);
        int created = 0;
        for (Map<String, Object> row : rows) {
            created += createCaseIfAbsent(companyId, branchId, "INVENTORY_RISK", "MEDIUM",
                    new BigDecimal("58"), "PRODUCT", (UUID) row.get("id"),
                    "LOW_STOCK",
                    "สินค้า " + row.get("sku") + " ต่ำกว่าหรือเท่ากับ minimum stock",
                    json(Map.of("sku", row.get("sku"), "name", row.get("name"),
                            "onHand", row.get("on_hand"), "minimumStock", row.get("minimum_stock"))));
        }
        return created;
    }

    private int scanStaleOcr(UUID companyId, UUID branchId) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
            SELECT d.id, d.title, d.document_type, o.status, o.created_at
            FROM ocr_jobs o
            JOIN document_versions v ON v.id = o.document_version_id
            JOIN documents d ON d.id = v.document_id
            WHERE o.company_id = ? AND o.status <> 'COMPLETED'
              AND o.created_at < now() - interval '1 day'
            LIMIT 100
            """, companyId);
        int created = 0;
        for (Map<String, Object> row : rows) {
            created += createCaseIfAbsent(companyId, branchId, "DOCUMENT_GAP", "LOW",
                    new BigDecimal("42"), "DOCUMENT", (UUID) row.get("id"),
                    "STALE_OCR_REVIEW",
                    "เอกสาร " + row.get("title") + " ยังรอ OCR/review เกิน 1 วัน",
                    json(Map.of("title", row.get("title"), "type", row.get("document_type"), "ocrStatus", row.get("status"))));
        }
        return created;
    }

    private int scanLargePurchaseOutliers(UUID companyId, UUID branchId) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
            WITH supplier_avg AS (
              SELECT supplier_id, avg(total) AS avg_total, count(*) AS invoice_count
              FROM purchase_invoices
              WHERE company_id = ? AND status <> 'VOID'
              GROUP BY supplier_id
            )
            SELECT pi.id, pi.number, s.name AS supplier, pi.total, supplier_avg.avg_total
            FROM purchase_invoices pi
            JOIN supplier_avg ON supplier_avg.supplier_id = pi.supplier_id
            JOIN suppliers s ON s.id = pi.supplier_id
            WHERE pi.company_id = ? AND supplier_avg.invoice_count >= 2
              AND pi.total > supplier_avg.avg_total * 2
            LIMIT 100
            """, companyId, companyId);
        int created = 0;
        for (Map<String, Object> row : rows) {
            created += createCaseIfAbsent(companyId, branchId, "PRICE_ANOMALY", "HIGH",
                    new BigDecimal("80"), "PURCHASE_INVOICE", (UUID) row.get("id"),
                    "LARGE_PURCHASE_OUTLIER",
                    "ยอดซื้อ " + row.get("number") + " สูงกว่า average supplier มากผิดปกติ",
                    json(Map.of("number", row.get("number"), "supplier", row.get("supplier"),
                            "total", row.get("total"), "average", row.get("avg_total"))));
        }
        return created;
    }

    private int createCaseIfAbsent(
            UUID companyId,
            UUID branchId,
            String category,
            String severity,
            BigDecimal score,
            String subjectType,
            UUID subjectId,
            String signalCode,
            String explanation,
            String evidenceJson) {
        UUID caseId = UUID.randomUUID();
        String caseNumber = documentNumberService.next(companyId, branchId, "RISK", LocalDate.now());
        List<UUID> ids = jdbcTemplate.query("""
            INSERT INTO risk_cases(
                id, company_id, branch_id, case_number, category, severity, risk_score,
                status, subject_type, subject_id
            )
            SELECT ?, ?, ?, ?, ?, ?, ?, 'OPEN', ?, ?
            WHERE NOT EXISTS (
              SELECT 1 FROM risk_cases
              WHERE company_id = ? AND category = ? AND subject_type = ?
                AND subject_id = ? AND status = 'OPEN'
            )
            RETURNING id
            """, (rs, row) -> rs.getObject("id", UUID.class),
                caseId, companyId, branchId, caseNumber, category, severity, score,
                subjectType, subjectId, companyId, category, subjectType, subjectId);
        if (ids.isEmpty()) {
            return 0;
        }
        jdbcTemplate.update("""
            INSERT INTO risk_signals(
                id, company_id, risk_case_id, signal_code, score, explanation_th, evidence_json
            ) VALUES (?, ?, ?, ?, ?, ?, CAST(? AS jsonb))
            """, UUID.randomUUID(), companyId, ids.getFirst(), signalCode, score, explanation, evidenceJson);
        return 1;
    }

    private RiskCaseResponse find(UUID companyId, UUID id) {
        return jdbcTemplate.queryForObject("""
            SELECT rc.id, rc.case_number, rc.category, rc.severity, rc.risk_score,
                   rc.status, rc.subject_type, rc.subject_id, rc.disposition,
                   rc.disposition_reason, rc.created_at, rc.updated_at,
                   coalesce(sig.explanation_th, '') AS explanation,
                   coalesce(sig.evidence_json::text, '{}') AS evidence_json
            FROM risk_cases rc
            LEFT JOIN LATERAL (
              SELECT explanation_th, evidence_json
              FROM risk_signals
              WHERE risk_case_id = rc.id
              ORDER BY detected_at DESC
              LIMIT 1
            ) sig ON true
            WHERE rc.company_id = ? AND rc.id = ?
            """, (rs, row) -> new RiskCaseResponse(
                    rs.getObject("id", UUID.class),
                    rs.getString("case_number"),
                    rs.getString("category"),
                    rs.getString("severity"),
                    rs.getBigDecimal("risk_score"),
                    rs.getString("status"),
                    rs.getString("subject_type"),
                    rs.getObject("subject_id", UUID.class),
                    rs.getString("explanation"),
                    rs.getString("evidence_json"),
                    rs.getString("disposition"),
                    rs.getString("disposition_reason"),
                    rs.getObject("created_at", OffsetDateTime.class),
                    rs.getObject("updated_at", OffsetDateTime.class)),
                companyId, id);
    }

    private UUID firstBranch(UUID companyId) {
        List<UUID> branches = jdbcTemplate.query("""
            SELECT id FROM branches WHERE company_id = ? ORDER BY is_head_office DESC, created_at LIMIT 1
            """, (rs, row) -> rs.getObject("id", UUID.class), companyId);
        if (branches.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Company has no branch");
        }
        return branches.getFirst();
    }

    private String json(Map<String, Object> values) {
        StringBuilder builder = new StringBuilder("{");
        boolean first = true;
        for (Map.Entry<String, Object> entry : values.entrySet()) {
            if (!first) {
                builder.append(',');
            }
            first = false;
            builder.append('"').append(escape(entry.getKey())).append('"').append(':');
            Object value = entry.getValue();
            if (value instanceof Number number) {
                builder.append(number);
            } else {
                builder.append('"').append(escape(String.valueOf(value))).append('"');
            }
        }
        return builder.append('}').toString();
    }

    private String escape(String value) {
        return value.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    public record RiskCaseResponse(
            UUID id,
            String caseNumber,
            String category,
            String severity,
            BigDecimal riskScore,
            String status,
            String subjectType,
            UUID subjectId,
            String explanation,
            String evidenceJson,
            String disposition,
            String dispositionReason,
            OffsetDateTime createdAt,
            OffsetDateTime updatedAt) {}

    public record RiskScanResponse(int createdCases, int openCases, BigDecimal averageScore) {}

    public record RiskDispositionRequest(
            @NotBlank @Pattern(regexp = "OPEN|IN_REVIEW|RESOLVED|DISMISSED") String status,
            @Size(max = 40) String disposition,
            @Size(max = 2000) String dispositionReason) {}
}
