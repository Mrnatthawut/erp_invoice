package com.businessflow.insights.api;

import com.businessflow.shared.api.PageResponse;
import com.businessflow.shared.tenancy.TenantContext;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/insights")
public class BusinessTimelineController {
    private final JdbcTemplate jdbcTemplate;

    public BusinessTimelineController(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @GetMapping("/timeline")
    @PreAuthorize("hasAnyAuthority('dashboard:read','assistant:use')")
    PageResponse<TimelineEvent> timeline(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size,
            @RequestParam(defaultValue = "") String type) {
        UUID companyId = TenantContext.requiredCompanyId();
        int safeSize = Math.max(1, Math.min(size, 200));
        int safePage = Math.max(0, page);
        String typeFilter = type.strip().toUpperCase();
        String filter = typeFilter.isBlank() ? "%" : typeFilter;
        Long total = jdbcTemplate.queryForObject("""
            SELECT count(*) FROM (
              SELECT 'SALE' AS type, created_at FROM sales_orders WHERE company_id = ?
              UNION ALL SELECT 'PURCHASE', created_at FROM purchase_orders WHERE company_id = ?
              UNION ALL SELECT 'DOCUMENT', created_at FROM documents WHERE company_id = ?
              UNION ALL SELECT 'TAX', created_at FROM tax_invoices WHERE company_id = ?
              UNION ALL SELECT 'CASHFLOW', created_at FROM cashflows WHERE company_id = ?
              UNION ALL SELECT 'INVENTORY', created_at FROM inventory_transactions WHERE company_id = ?
              UNION ALL SELECT 'AUDIT', occurred_at AS created_at FROM audit_logs WHERE company_id = ?
            ) events
            WHERE (? = '%' OR events.type = ?)
            """, Long.class, companyId, companyId, companyId, companyId, companyId, companyId, companyId,
                filter, filter);
        List<TimelineEvent> items = jdbcTemplate.query("""
            SELECT * FROM (
              SELECT so.created_at AS occurred_at, 'SALE' AS type, 'SALES_ORDER' AS resource_type,
                     so.id, so.number AS title, c.name AS actor_or_party, so.status,
                     so.total AS amount, 'สร้าง/อัปเดตคำสั่งขาย' AS description
              FROM sales_orders so JOIN customers c ON c.id = so.customer_id
              WHERE so.company_id = ?
              UNION ALL
              SELECT po.created_at, 'PURCHASE', 'PURCHASE_ORDER',
                     po.id, po.number, s.name, po.status, po.total, 'สร้าง/อัปเดตใบสั่งซื้อ'
              FROM purchase_orders po JOIN suppliers s ON s.id = po.supplier_id
              WHERE po.company_id = ?
              UNION ALL
              SELECT d.created_at, 'DOCUMENT', 'DOCUMENT',
                     d.id, d.title, d.document_type, d.status, NULL::numeric, 'อัปโหลดเอกสาร'
              FROM documents d WHERE d.company_id = ?
              UNION ALL
              SELECT ti.created_at, 'TAX', 'TAX_INVOICE',
                     ti.id, ti.number, ti.direction, ti.status, ti.total, 'ออก/บันทึกใบกำกับภาษี'
              FROM tax_invoices ti WHERE ti.company_id = ?
              UNION ALL
              SELECT cf.created_at, 'CASHFLOW', 'CASHFLOW',
                     cf.id, cf.activity_type, cf.currency, 'POSTED', cf.amount, 'เงินเข้า/เงินออก'
              FROM cashflows cf WHERE cf.company_id = ?
              UNION ALL
              SELECT it.created_at, 'INVENTORY', 'INVENTORY_TRANSACTION',
                     it.id, p.sku || ' · ' || p.name, it.transaction_type, 'POSTED',
                     it.quantity * coalesce(it.unit_cost, 0), 'Stock movement'
              FROM inventory_transactions it JOIN products p ON p.id = it.product_id
              WHERE it.company_id = ?
              UNION ALL
              SELECT al.occurred_at, 'AUDIT', al.resource_type,
                     coalesce(al.resource_id, al.id), al.action, u.email, 'RECORDED',
                     NULL::numeric, 'Audit trail'
              FROM audit_logs al LEFT JOIN users u ON u.id = al.actor_user_id
              WHERE al.company_id = ?
            ) events
            WHERE (? = '%' OR events.type = ?)
            ORDER BY occurred_at DESC
            LIMIT ? OFFSET ?
            """, (rs, row) -> new TimelineEvent(
                    rs.getObject("occurred_at", OffsetDateTime.class),
                    rs.getString("type"),
                    rs.getString("resource_type"),
                    rs.getObject("id", UUID.class),
                    rs.getString("title"),
                    rs.getString("actor_or_party"),
                    rs.getString("status"),
                    rs.getBigDecimal("amount"),
                    rs.getString("description")),
                companyId, companyId, companyId, companyId, companyId, companyId, companyId,
                filter, filter, safeSize, safePage * safeSize);
        return PageResponse.of(items, safePage, safeSize, total == null ? 0 : total);
    }

    public record TimelineEvent(
            OffsetDateTime occurredAt,
            String type,
            String resourceType,
            UUID resourceId,
            String title,
            String actorOrParty,
            String status,
            BigDecimal amount,
            String description) {}
}
