package com.businessflow.dashboard.api;

import com.businessflow.shared.tenancy.TenantContext;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/modules")
public class ModuleOverviewController {
    private final JdbcTemplate jdbcTemplate;

    public ModuleOverviewController(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @GetMapping("/{moduleKey}/overview")
    ModuleOverview overview(@PathVariable String moduleKey) {
        UUID companyId = TenantContext.requiredCompanyId();
        return switch (moduleKey) {
            case "sales" -> new ModuleOverview("งานขาย", List.of(
                    count("ลูกค้าทั้งหมด", "customers", companyId),
                    count("คำสั่งขาย", "sales_orders", companyId),
                    amount("ยอดขายรวม", "sales_orders", "total", companyId)),
                    List.of(
                            new Column("number", "เลขที่"),
                            new Column("customer", "ลูกค้า"),
                            new Column("date", "วันที่"),
                            new Column("status", "สถานะ"),
                            new Column("invoice", "Invoice"),
                            new Column("amount", "ยอดรวม")),
                    rows("""
                        SELECT orders.id::text AS id, orders.number, customer.name AS customer,
                               orders.order_date::text AS date, orders.status,
                               coalesce(inv.number, '-') AS invoice,
                               inv.id::text AS "invoiceId",
                               orders.total AS amount
                        FROM sales_orders orders
                        JOIN customers customer ON customer.id = orders.customer_id
                        LEFT JOIN sales_invoices inv ON inv.sales_order_id = orders.id
                        WHERE orders.company_id = ?
                        ORDER BY orders.order_date DESC, orders.created_at DESC LIMIT 20
                        """, companyId));
            case "purchases" -> new ModuleOverview("งานซื้อ", List.of(
                    count("ผู้จำหน่าย", "suppliers", companyId),
                    count("ใบสั่งซื้อ", "purchase_orders", companyId),
                    amount("ค่าใช้จ่ายรวม", "expenses", "total", companyId)),
                    List.of(
                            new Column("number", "เลขที่"),
                            new Column("supplier", "ผู้จำหน่าย"),
                            new Column("date", "วันที่"),
                            new Column("status", "สถานะ"),
                            new Column("invoice", "Invoice"),
                            new Column("amount", "ยอดรวม")),
                    rows("""
                        SELECT po.id::text AS id, po.number, supplier.name AS supplier,
                               po.order_date::text AS date, po.status,
                               coalesce(inv.number, '-') AS invoice,
                               inv.id::text AS "invoiceId",
                               po.total AS amount
                        FROM purchase_orders po
                        JOIN suppliers supplier ON supplier.id = po.supplier_id
                        LEFT JOIN purchase_invoices inv ON inv.purchase_order_id = po.id
                        WHERE po.company_id = ?
                        ORDER BY po.order_date DESC, po.created_at DESC LIMIT 20
                        """, companyId));
            case "inventory" -> new ModuleOverview("สินค้าคงคลัง", List.of(
                    count("สินค้า", "products", companyId),
                    count("คลังสินค้า", "warehouses", companyId),
                    count("รายการเคลื่อนไหว", "inventory_transactions", companyId)),
                    List.of(
                            new Column("sku", "SKU"),
                            new Column("name", "สินค้า"),
                            new Column("unit", "หน่วย"),
                            new Column("onHand", "คงเหลือ"),
                            new Column("minimum", "ขั้นต่ำ"),
                            new Column("status", "สถานะ")),
                    rows("""
                        SELECT p.sku, p.name, p.unit_code AS unit,
                               coalesce(sum(i.quantity_on_hand), 0) AS "onHand",
                               p.minimum_stock AS minimum,
                               CASE
                                 WHEN coalesce(sum(i.quantity_on_hand), 0) <= p.minimum_stock THEN 'LOW_STOCK'
                                 ELSE p.status
                               END AS status
                        FROM products p
                        LEFT JOIN inventory i
                          ON i.company_id = p.company_id AND i.product_id = p.id
                        WHERE p.company_id = ?
                        GROUP BY p.id, p.sku, p.name, p.unit_code, p.minimum_stock, p.status
                        ORDER BY p.updated_at DESC LIMIT 20
                        """, companyId));
            case "accounting" -> new ModuleOverview("บัญชี", List.of(
                    count("ผังบัญชี", "accounts", companyId),
                    count("สมุดรายวัน", "journal_entries", companyId),
                    amount("เงินรับ-จ่าย", "cashflows", "amount", companyId)),
                    List.of(
                            new Column("number", "เลขที่"),
                            new Column("date", "วันที่ลงบัญชี"),
                            new Column("description", "คำอธิบาย"),
                            new Column("status", "สถานะ")),
                    rows("""
                        SELECT number, posting_date::text AS date, description, status
                        FROM journal_entries WHERE company_id = ?
                        ORDER BY posting_date DESC, created_at DESC LIMIT 20
                        """, companyId));
            case "tax" -> new ModuleOverview("ศูนย์ภาษี", List.of(
                    count("ใบกำกับภาษี", "tax_invoices", companyId),
                    count("รายการ VAT/WHT", "tax_transactions", companyId),
                    count("ภาระภาษี", "tax_obligations", companyId)),
                    List.of(
                            new Column("number", "เลขที่"),
                            new Column("date", "วันที่"),
                            new Column("direction", "ประเภท"),
                            new Column("vat", "VAT"),
                            new Column("status", "สถานะ")),
                    rows("""
                        SELECT number, tax_invoice_date::text AS date, direction,
                               vat_amount AS vat, status
                        FROM tax_invoices WHERE company_id = ?
                        ORDER BY tax_invoice_date DESC, created_at DESC LIMIT 20
                        """, companyId));
            case "documents" -> new ModuleOverview("เอกสาร", List.of(
                    count("เอกสาร", "documents", companyId),
                    count("เวอร์ชันเอกสาร", "document_versions", companyId),
                    count("งาน OCR", "ocr_jobs", companyId)),
                    List.of(
                            new Column("title", "ชื่อเอกสาร"),
                            new Column("type", "ประเภท"),
                            new Column("status", "สถานะ"),
                            new Column("created", "วันที่สร้าง")),
                    rows("""
                        SELECT title, document_type AS type, status,
                               created_at::date::text AS created
                        FROM documents WHERE company_id = ?
                        ORDER BY created_at DESC LIMIT 20
                        """, companyId));
            case "reports" -> new ModuleOverview("รายงาน", List.of(
                    count("รายการบัญชี", "journal_entries", companyId),
                    count("รายงาน VAT", "vat_reports", companyId),
                    count("Metric snapshots", "metric_snapshots", companyId)),
                    List.of(
                            new Column("report", "รายงาน"),
                            new Column("description", "รายละเอียด"),
                            new Column("status", "สถานะ")),
                    List.of(
                            Map.of("report", "งบกำไรขาดทุน", "description", "จากรายการบัญชีที่ผ่านการลงบัญชี", "status", "พร้อมใช้"),
                            Map.of("report", "งบดุล", "description", "สินทรัพย์ หนี้สิน และส่วนของเจ้าของ", "status", "พร้อมใช้"),
                            Map.of("report", "รายงาน VAT", "description", "ภาษีซื้อและภาษีขายตามรอบ", "status", "พร้อมใช้")));
            case "assistant" -> new ModuleOverview("ผู้ช่วยธุรกิจ", List.of(
                    count("บทสนทนา", "ai_conversations", companyId),
                    count("AI tool runs", "ai_tool_runs", companyId),
                    count("Risk cases", "risk_cases", companyId)),
                    List.of(
                            new Column("capability", "ความสามารถ"),
                            new Column("description", "รายละเอียด"),
                            new Column("status", "สถานะ")),
                    List.of(
                            Map.of("capability", "AI Accountant", "description", "วิเคราะห์กำไรและค่าใช้จ่าย", "status", "Foundation"),
                            Map.of("capability", "AI Tax Assistant", "description", "ตรวจความพร้อมข้อมูลภาษี", "status", "Foundation"),
                            Map.of("capability", "Fraud Risk", "description", "ค้นหารายการซ้ำและผิดปกติ", "status", "Foundation")));
            case "settings" -> new ModuleOverview("ตั้งค่าระบบ", List.of(
                    count("ผู้ใช้งาน", "company_memberships", companyId),
                    count("การตั้งค่า", "settings", companyId),
                    count("Audit logs", "audit_logs", companyId)),
                    List.of(
                            new Column("section", "หัวข้อ"),
                            new Column("description", "รายละเอียด"),
                            new Column("status", "สถานะ")),
                    List.of(
                            Map.of("section", "บริษัทและสาขา", "description", "ข้อมูลนิติบุคคลและสำนักงานใหญ่", "status", "พร้อมใช้"),
                            Map.of("section", "ผู้ใช้และสิทธิ์", "description", "RBAC และ company membership", "status", "พร้อมใช้"),
                            Map.of("section", "เลขที่เอกสาร", "description", "รูปแบบเลขที่เอกสารรายปี", "status", "กำหนดค่าได้")));
            case "notifications" -> new ModuleOverview("ศูนย์แจ้งเตือน", List.of(
                    count("แจ้งเตือนทั้งหมด", "notifications", companyId),
                    notificationCount("รอดำเนินการ", "PENDING", companyId),
                    notificationCount("อ่านแล้ว", "READ", companyId)),
                    List.of(
                            new Column("template", "ประเภท"),
                            new Column("channel", "ช่องทาง"),
                            new Column("status", "สถานะ"),
                            new Column("created", "วันที่สร้าง")),
                    rows("""
                        SELECT template_code AS template, channel, status,
                               created_at::date::text AS created
                        FROM notifications
                        WHERE company_id = ?
                        ORDER BY created_at DESC LIMIT 20
                        """, companyId));
            case "help" -> new ModuleOverview("ศูนย์ช่วยเหลือ", List.of(),
                    List.of(
                            new Column("topic", "หัวข้อ"),
                            new Column("description", "คำอธิบาย")),
                    List.of(
                            Map.of("topic", "เริ่มต้นใช้งาน", "description", "ตั้งค่าบริษัท สาขา และผู้ใช้"),
                            Map.of("topic", "งานขาย", "description", "ลูกค้า คำสั่งขาย ใบแจ้งหนี้ และรับชำระ"),
                            Map.of("topic", "ความปลอดภัย", "description", "เปลี่ยนรหัสผ่านและตรวจสอบประวัติการเข้าใช้")));
            default -> throw new IllegalArgumentException("unknown module: " + moduleKey);
        };
    }

    private Stat count(String label, String table, UUID companyId) {
        Long value = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM " + table + " WHERE company_id = ?",
                Long.class, companyId);
        return new Stat(label, BigDecimal.valueOf(value == null ? 0 : value), "COUNT");
    }

    private Stat amount(String label, String table, String column, UUID companyId) {
        BigDecimal value = jdbcTemplate.queryForObject(
                "SELECT coalesce(sum(" + column + "), 0) FROM " + table + " WHERE company_id = ?",
                BigDecimal.class, companyId);
        return new Stat(label, value == null ? BigDecimal.ZERO : value, "MONEY");
    }

    private Stat notificationCount(String label, String status, UUID companyId) {
        Long value = jdbcTemplate.queryForObject("""
                SELECT count(*) FROM notifications WHERE company_id = ? AND status = ?
                """, Long.class, companyId, status);
        return new Stat(label, BigDecimal.valueOf(value == null ? 0 : value), "COUNT");
    }

    private List<Map<String, Object>> rows(String sql, UUID companyId) {
        return jdbcTemplate.queryForList(sql, companyId);
    }

    record ModuleOverview(
            String title,
            List<Stat> stats,
            List<Column> columns,
            List<Map<String, Object>> rows) {}
    record Stat(String label, BigDecimal value, String unit) {}
    record Column(String key, String label) {}
}
