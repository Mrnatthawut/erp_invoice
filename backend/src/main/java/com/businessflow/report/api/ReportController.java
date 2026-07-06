package com.businessflow.report.api;

import com.businessflow.shared.tenancy.TenantContext;
import java.math.BigDecimal;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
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
import org.springframework.http.HttpStatus;

@RestController
@RequestMapping("/api/v1/reports")
public class ReportController {
    private final JdbcTemplate jdbcTemplate;
    private final PdfDocumentFactory pdfDocumentFactory;

    public ReportController(JdbcTemplate jdbcTemplate, PdfDocumentFactory pdfDocumentFactory) {
        this.jdbcTemplate = jdbcTemplate;
        this.pdfDocumentFactory = pdfDocumentFactory;
    }

    @GetMapping
    @PreAuthorize("hasAnyAuthority('sales:read','purchasing:read','inventory:read','accounting:read','tax:read')")
    List<ReportDefinition> catalog() {
        return List.of(
                new ReportDefinition("sales-invoices", "รายงานขาย", "Sales invoices, receipts and outstanding", "sales:read"),
                new ReportDefinition("purchase-invoices", "รายงานซื้อ", "Purchase invoices and supplier outstanding", "purchasing:read"),
                new ReportDefinition("inventory-balances", "รายงานสินค้าคงคลัง", "Stock balance and low stock status", "inventory:read"),
                new ReportDefinition("ledger", "บัญชีแยกประเภท", "Posted ledger lines from journal entries", "accounting:read"),
                new ReportDefinition("profit-loss", "งบกำไรขาดทุน", "Revenue and expense summary from posted ledger", "accounting:read"),
                new ReportDefinition("tax-invoices", "รายงาน VAT", "Sale and purchase tax invoices", "tax:read"),
                new ReportDefinition("cashflow", "กระแสเงินสด", "Operating cash inflow and outflow", "accounting:read"));
    }

    @GetMapping(value = "/{code}.csv", produces = "text/csv; charset=UTF-8")
    @PreAuthorize("hasAnyAuthority('sales:read','purchasing:read','inventory:read','accounting:read','tax:read')")
    ResponseEntity<String> csv(
            @PathVariable String code,
            @RequestParam(required = false) LocalDate from,
            @RequestParam(required = false) LocalDate to) {
        UUID companyId = TenantContext.requiredCompanyId();
        LocalDate start = from == null ? LocalDate.now().withDayOfMonth(1) : from;
        LocalDate end = to == null ? LocalDate.now() : to;
        CsvReport report = switch (code) {
            case "sales-invoices" -> salesInvoices(companyId, start, end);
            case "purchase-invoices" -> purchaseInvoices(companyId, start, end);
            case "inventory-balances" -> inventoryBalances(companyId);
            case "ledger" -> ledger(companyId, start, end);
            case "profit-loss" -> profitLoss(companyId, start, end);
            case "tax-invoices" -> taxInvoices(companyId, start, end);
            case "cashflow" -> cashflow(companyId, start, end);
            default -> throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Unknown report");
        };
        String filename = URLEncoder.encode(report.filename(), StandardCharsets.UTF_8).replace("+", "%20");
        return ResponseEntity.ok()
                .contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(filename, StandardCharsets.UTF_8).build().toString())
                .body(report.content());
    }

    @GetMapping(value = "/{code}.pdf", produces = MediaType.APPLICATION_PDF_VALUE)
    @PreAuthorize("hasAnyAuthority('sales:read','purchasing:read','inventory:read','accounting:read','tax:read')")
    ResponseEntity<byte[]> pdf(
            @PathVariable String code,
            @RequestParam(required = false) LocalDate from,
            @RequestParam(required = false) LocalDate to) {
        UUID companyId = TenantContext.requiredCompanyId();
        LocalDate start = from == null ? LocalDate.now().withDayOfMonth(1) : from;
        LocalDate end = to == null ? LocalDate.now() : to;
        CsvReport report = switch (code) {
            case "sales-invoices" -> salesInvoices(companyId, start, end);
            case "purchase-invoices" -> purchaseInvoices(companyId, start, end);
            case "inventory-balances" -> inventoryBalances(companyId);
            case "ledger" -> ledger(companyId, start, end);
            case "profit-loss" -> profitLoss(companyId, start, end);
            case "tax-invoices" -> taxInvoices(companyId, start, end);
            case "cashflow" -> cashflow(companyId, start, end);
            default -> throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Unknown report");
        };
        String title = "BusinessFlow Report: " + code + " (" + start + " to " + end + ")";
        String filename = code + "-" + start + "-to-" + end + ".pdf";
        byte[] pdf = pdfDocumentFactory.simpleDocument(title, report.content().lines().skip(1).toList());
        return pdfResponse(filename, pdf);
    }

    @GetMapping(value = "/print/sales-invoices/{id}.pdf", produces = MediaType.APPLICATION_PDF_VALUE)
    @PreAuthorize("hasAuthority('sales:read')")
    ResponseEntity<byte[]> salesInvoicePdf(@PathVariable UUID id) {
        UUID companyId = TenantContext.requiredCompanyId();
        Map<String, Object> header = one("""
            SELECT inv.number, inv.invoice_date, inv.due_date, inv.status,
                   inv.subtotal, inv.vat_amount, inv.total, inv.paid_amount,
                   c.name AS customer, c.tax_id, coalesce(tax.number, '-') AS tax_invoice_number
            FROM sales_invoices inv
            JOIN customers c ON c.id = inv.customer_id
            LEFT JOIN tax_invoices tax ON tax.id = inv.tax_invoice_id
            WHERE inv.id = ? AND inv.company_id = ?
            """, id, companyId);
        List<Map<String, Object>> items = jdbcTemplate.queryForList("""
            SELECT line_number, description, quantity, unit_price, vat_rate, line_total
            FROM sales_invoice_items
            WHERE sales_invoice_id = ? AND company_id = ?
            ORDER BY line_number
            """, id, companyId);
        return printable("Sales Invoice", "sales-invoice-" + header.get("number") + ".pdf", header, items);
    }

    @GetMapping(value = "/print/receipts/{id}.pdf", produces = MediaType.APPLICATION_PDF_VALUE)
    @PreAuthorize("hasAuthority('sales:read')")
    ResponseEntity<byte[]> receiptPdf(@PathVariable UUID id) {
        UUID companyId = TenantContext.requiredCompanyId();
        Map<String, Object> header = one("""
            SELECT r.number, r.receipt_date, r.amount, r.status, c.name AS customer,
                   p.number AS payment_number, p.method, p.bank_reference
            FROM receipts r
            JOIN customers c ON c.id = r.customer_id
            LEFT JOIN payments p ON p.id = r.payment_id
            WHERE r.id = ? AND r.company_id = ?
            """, id, companyId);
        List<Map<String, Object>> items = jdbcTemplate.queryForList("""
            SELECT inv.number AS invoice_number, app.amount
            FROM receipt_applications app
            JOIN sales_invoices inv ON inv.id = app.sales_invoice_id
            WHERE app.receipt_id = ? AND app.company_id = ?
            ORDER BY inv.number
            """, id, companyId);
        return printable("Receipt", "receipt-" + header.get("number") + ".pdf", header, items);
    }

    @GetMapping(value = "/print/tax-invoices/{id}.pdf", produces = MediaType.APPLICATION_PDF_VALUE)
    @PreAuthorize("hasAuthority('tax:read')")
    ResponseEntity<byte[]> taxInvoicePdf(@PathVariable UUID id) {
        UUID companyId = TenantContext.requiredCompanyId();
        Map<String, Object> header = one("""
            SELECT tax.number, tax.tax_invoice_date, tax.direction, tax.status,
                   tax.subtotal, tax.vat_amount, tax.total,
                   coalesce(customer.name, supplier.name, '-') AS party,
                   coalesce(customer.tax_id, supplier.tax_id, '-') AS tax_id
            FROM tax_invoices tax
            LEFT JOIN customers customer ON customer.id = tax.customer_id
            LEFT JOIN suppliers supplier ON supplier.id = tax.supplier_id
            WHERE tax.id = ? AND tax.company_id = ?
            """, id, companyId);
        return printable("Tax Invoice", "tax-invoice-" + header.get("number") + ".pdf", header, List.of());
    }

    private CsvReport salesInvoices(UUID companyId, LocalDate from, LocalDate to) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
            SELECT inv.number, inv.invoice_date, inv.due_date, c.name AS customer,
                   inv.status, inv.subtotal, inv.vat_amount, inv.total, inv.paid_amount,
                   inv.total - inv.paid_amount AS outstanding,
                   coalesce(tax.number, '') AS tax_invoice_number
            FROM sales_invoices inv
            JOIN customers c ON c.id = inv.customer_id
            LEFT JOIN tax_invoices tax ON tax.id = inv.tax_invoice_id
            WHERE inv.company_id = ? AND inv.invoice_date BETWEEN ? AND ?
            ORDER BY inv.invoice_date, inv.number
            """, companyId, from, to);
        return new CsvReport("sales-invoices-" + from + "-to-" + to + ".csv",
                csv(List.of("number", "invoice_date", "due_date", "customer", "status",
                        "subtotal", "vat_amount", "total", "paid_amount", "outstanding",
                        "tax_invoice_number"), rows));
    }

    private CsvReport purchaseInvoices(UUID companyId, LocalDate from, LocalDate to) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
            SELECT inv.number, inv.supplier_invoice_number, inv.invoice_date, inv.due_date,
                   s.name AS supplier, inv.status, inv.subtotal, inv.vat_amount, inv.total,
                   inv.paid_amount, inv.total - inv.paid_amount AS outstanding,
                   coalesce(tax.number, '') AS tax_invoice_number
            FROM purchase_invoices inv
            JOIN suppliers s ON s.id = inv.supplier_id
            LEFT JOIN tax_invoices tax ON tax.id = inv.tax_invoice_id
            WHERE inv.company_id = ? AND inv.invoice_date BETWEEN ? AND ?
            ORDER BY inv.invoice_date, inv.number
            """, companyId, from, to);
        return new CsvReport("purchase-invoices-" + from + "-to-" + to + ".csv",
                csv(List.of("number", "supplier_invoice_number", "invoice_date", "due_date",
                        "supplier", "status", "subtotal", "vat_amount", "total", "paid_amount",
                        "outstanding", "tax_invoice_number"), rows));
    }

    private CsvReport inventoryBalances(UUID companyId) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
            SELECT p.sku, p.name AS product, coalesce(w.code, '-') AS warehouse,
                   p.unit_code, coalesce(sum(i.quantity_on_hand), 0) AS quantity_on_hand,
                   p.minimum_stock,
                   CASE WHEN coalesce(sum(i.quantity_on_hand), 0) <= p.minimum_stock
                        THEN 'LOW_STOCK' ELSE 'OK' END AS stock_status
            FROM products p
            LEFT JOIN inventory i ON i.company_id = p.company_id AND i.product_id = p.id
            LEFT JOIN warehouses w ON w.id = i.warehouse_id
            WHERE p.company_id = ? AND p.status <> 'ARCHIVED'
            GROUP BY p.id, p.sku, p.name, w.code, p.unit_code, p.minimum_stock
            ORDER BY p.sku, w.code
            """, companyId);
        return new CsvReport("inventory-balances.csv",
                csv(List.of("sku", "product", "warehouse", "unit_code", "quantity_on_hand",
                        "minimum_stock", "stock_status"), rows));
    }

    private CsvReport ledger(UUID companyId, LocalDate from, LocalDate to) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
            SELECT l.posting_date, l.journal_number, l.line_number,
                   a.code AS account_code, a.name_th AS account_name,
                   l.description, l.debit, l.credit, l.party_type, l.source_type
            FROM ledger l
            JOIN accounts a ON a.id = l.account_id
            WHERE l.company_id = ? AND l.posting_date BETWEEN ? AND ?
            ORDER BY l.posting_date, l.journal_number, l.line_number
            """, companyId, from, to);
        return new CsvReport("ledger-" + from + "-to-" + to + ".csv",
                csv(List.of("posting_date", "journal_number", "line_number", "account_code",
                        "account_name", "description", "debit", "credit", "party_type",
                        "source_type"), rows));
    }

    private CsvReport profitLoss(UUID companyId, LocalDate from, LocalDate to) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
            SELECT a.account_type, a.code AS account_code, a.name_th AS account_name,
                   sum(l.credit - l.debit) AS amount
            FROM ledger l
            JOIN accounts a ON a.id = l.account_id
            WHERE l.company_id = ? AND l.posting_date BETWEEN ? AND ?
              AND a.account_type IN ('REVENUE','EXPENSE')
            GROUP BY a.account_type, a.code, a.name_th
            ORDER BY a.account_type DESC, a.code
            """, companyId, from, to);
        BigDecimal revenue = sumType(rows, "REVENUE");
        BigDecimal expense = sumType(rows, "EXPENSE").abs();
        StringBuilder builder = new StringBuilder(csv(
                List.of("account_type", "account_code", "account_name", "amount"), rows));
        builder.append("SUMMARY,,,").append(escape(revenue.subtract(expense))).append('\n');
        return new CsvReport("profit-loss-" + from + "-to-" + to + ".csv", builder.toString());
    }

    private CsvReport taxInvoices(UUID companyId, LocalDate from, LocalDate to) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
            SELECT number, tax_invoice_date, direction, subtotal, vat_amount, total, status
            FROM tax_invoices
            WHERE company_id = ? AND tax_invoice_date BETWEEN ? AND ?
            ORDER BY tax_invoice_date, direction, number
            """, companyId, from, to);
        return new CsvReport("tax-invoices-" + from + "-to-" + to + ".csv",
                csv(List.of("number", "tax_invoice_date", "direction", "subtotal",
                        "vat_amount", "total", "status"), rows));
    }

    private CsvReport cashflow(UUID companyId, LocalDate from, LocalDate to) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
            SELECT flow_date, activity_type, amount, currency
            FROM cashflows
            WHERE company_id = ? AND flow_date BETWEEN ? AND ?
            ORDER BY flow_date
            """, companyId, from, to);
        return new CsvReport("cashflow-" + from + "-to-" + to + ".csv",
                csv(List.of("flow_date", "activity_type", "amount", "currency"), rows));
    }

    private String csv(List<String> columns, List<Map<String, Object>> rows) {
        StringBuilder builder = new StringBuilder("\uFEFF");
        builder.append(String.join(",", columns)).append('\n');
        for (Map<String, Object> row : rows) {
            for (int index = 0; index < columns.size(); index++) {
                if (index > 0) {
                    builder.append(',');
                }
                builder.append(escape(row.get(columns.get(index))));
            }
            builder.append('\n');
        }
        return builder.toString();
    }

    private String escape(Object value) {
        if (value == null) {
            return "";
        }
        String text = value.toString();
        if (text.contains("\"") || text.contains(",") || text.contains("\n") || text.contains("\r")) {
            return "\"" + text.replace("\"", "\"\"") + "\"";
        }
        return text;
    }

    private BigDecimal sumType(List<Map<String, Object>> rows, String type) {
        return rows.stream()
                .filter(row -> type.equals(row.get("account_type")))
                .map(row -> (BigDecimal) row.get("amount"))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private Map<String, Object> one(String sql, UUID id, UUID companyId) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(sql, id, companyId);
        if (rows.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Document not found");
        }
        return rows.getFirst();
    }

    private ResponseEntity<byte[]> printable(
            String title, String filename, Map<String, Object> header, List<Map<String, Object>> items) {
        List<String> lines = new java.util.ArrayList<>();
        header.forEach((key, value) -> lines.add(key + ": " + value));
        if (!items.isEmpty()) {
            lines.add("");
            lines.add("Items");
            for (Map<String, Object> item : items) {
                lines.add(item.toString());
            }
        }
        lines.add("");
        lines.add("Remark: This PDF is generated from BusinessFlow ERP data and should be reviewed before legal/tax filing.");
        return pdfResponse(filename, pdfDocumentFactory.simpleDocument("BusinessFlow " + title, lines));
    }

    private ResponseEntity<byte[]> pdfResponse(String filename, byte[] pdf) {
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_PDF)
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(filename, StandardCharsets.UTF_8).build().toString())
                .body(pdf);
    }

    public record ReportDefinition(String code, String name, String description, String permission) {}

    private record CsvReport(String filename, String content) {}
}
