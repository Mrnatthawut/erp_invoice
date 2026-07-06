package com.businessflow.sales.api;

import com.businessflow.accounting.application.AccountingPostingService;
import com.businessflow.shared.api.PageResponse;
import com.businessflow.shared.audit.AuditService;
import com.businessflow.shared.domain.DocumentNumberService;
import com.businessflow.shared.tenancy.TenantContext;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/sales")
public class SalesBillingController {
    private final JdbcTemplate jdbcTemplate;
    private final DocumentNumberService numberService;
    private final AuditService auditService;
    private final AccountingPostingService accountingPostingService;

    public SalesBillingController(
            JdbcTemplate jdbcTemplate,
            DocumentNumberService numberService,
            AuditService auditService,
            AccountingPostingService accountingPostingService) {
        this.jdbcTemplate = jdbcTemplate;
        this.numberService = numberService;
        this.auditService = auditService;
        this.accountingPostingService = accountingPostingService;
    }

    @GetMapping("/invoices")
    @PreAuthorize("hasAuthority('sales:read')")
    PageResponse<SalesInvoiceResponse> invoices(
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "50") @Min(1) @Max(200) int size) {
        UUID companyId = TenantContext.requiredCompanyId();
        int safePage = Math.max(0, page);
        int safeSize = Math.max(1, Math.min(size, 200));
        Long total = jdbcTemplate.queryForObject("""
            SELECT count(*) FROM sales_invoices WHERE company_id = ?
            """, Long.class, companyId);
        List<SalesInvoiceResponse> items = jdbcTemplate.query("""
            SELECT inv.id, inv.number, inv.invoice_date, inv.due_date, inv.status,
                   inv.subtotal, inv.vat_amount, inv.total, inv.paid_amount,
                   inv.tax_invoice_id, c.name AS customer, so.number AS sales_order_number
            FROM sales_invoices inv
            JOIN customers c ON c.id = inv.customer_id
            LEFT JOIN sales_orders so ON so.id = inv.sales_order_id
            WHERE inv.company_id = ?
            ORDER BY inv.invoice_date DESC, inv.created_at DESC
            LIMIT ? OFFSET ?
            """, (rs, row) -> new SalesInvoiceResponse(
                rs.getObject("id", UUID.class),
                rs.getString("number"),
                rs.getString("customer"),
                rs.getString("sales_order_number"),
                rs.getObject("invoice_date", LocalDate.class),
                rs.getObject("due_date", LocalDate.class),
                rs.getString("status"),
                rs.getBigDecimal("subtotal"),
                rs.getBigDecimal("vat_amount"),
                rs.getBigDecimal("total"),
                rs.getBigDecimal("paid_amount"),
                rs.getObject("tax_invoice_id", UUID.class)),
                companyId, safeSize, safePage * safeSize);
        return PageResponse.of(items, safePage, safeSize, total == null ? 0 : total);
    }

    @PostMapping("/orders/{orderId}/invoice")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('sales:post')")
    @Transactional
    SalesInvoiceResponse invoiceFromOrder(
            @PathVariable UUID orderId,
            @Valid @RequestBody InvoiceFromOrderRequest request) {
        UUID companyId = TenantContext.requiredCompanyId();
        OrderSnapshot order = order(orderId, companyId);
        if (!"CONFIRMED".equals(order.status())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Sales order must be CONFIRMED");
        }
        boolean exists = Boolean.TRUE.equals(jdbcTemplate.queryForObject("""
            SELECT EXISTS(SELECT 1 FROM sales_invoices WHERE company_id = ? AND sales_order_id = ?)
            """, Boolean.class, companyId, orderId));
        if (exists) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Sales order already has invoice");
        }
        UUID invoiceId = UUID.randomUUID();
        LocalDate invoiceDate = request.invoiceDate() == null ? LocalDate.now() : request.invoiceDate();
        LocalDate dueDate = request.dueDate() == null ? invoiceDate : request.dueDate();
        String number = numberService.next(companyId, order.branchId(), "INV", invoiceDate);
        jdbcTemplate.update("""
            INSERT INTO sales_invoices(
                id, company_id, branch_id, customer_id, sales_order_id, number,
                invoice_date, due_date, status, currency, subtotal, vat_amount, total
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'ISSUED', 'THB', ?, ?, ?)
            """, invoiceId, companyId, order.branchId(), order.customerId(), orderId, number,
                invoiceDate, dueDate, order.subtotal(), order.vatAmount(), order.total());
        jdbcTemplate.update("""
            INSERT INTO sales_invoice_items(
                id, company_id, sales_invoice_id, line_number, product_id, description,
                quantity, unit_price, discount, vat_rate, line_total
            )
            SELECT gen_random_uuid(), company_id, ?, line_number, product_id, description,
                   quantity, unit_price, discount, vat_rate, line_total
            FROM sales_order_items
            WHERE company_id = ? AND sales_order_id = ?
            ORDER BY line_number
            """, invoiceId, companyId, orderId);
        auditService.record("SALES_INVOICE_CREATED", "SALES_INVOICE", invoiceId);
        accountingPostingService.postSalesInvoice(
                companyId, order.branchId(), invoiceId, order.customerId(), invoiceDate,
                number, order.subtotal(), order.vatAmount(), order.total());
        return invoice(invoiceId, companyId);
    }

    @PostMapping("/invoices/{invoiceId}/tax-invoice")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('sales:post')")
    @Transactional
    TaxInvoiceResponse issueTaxInvoice(@PathVariable UUID invoiceId) {
        UUID companyId = TenantContext.requiredCompanyId();
        InvoiceSnapshot invoice = invoiceSnapshot(invoiceId, companyId);
        if (invoice.taxInvoiceId() != null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Tax invoice already issued");
        }
        UUID taxInvoiceId = UUID.randomUUID();
        String number = numberService.next(companyId, invoice.branchId(), "TAX", invoice.invoiceDate());
        jdbcTemplate.update("""
            INSERT INTO tax_invoices(
                id, company_id, branch_id, customer_id, number, tax_invoice_date,
                direction, subtotal, vat_amount, total, status
            ) VALUES (?, ?, ?, ?, ?, ?, 'SALE', ?, ?, ?, 'ISSUED')
            """, taxInvoiceId, companyId, invoice.branchId(), invoice.customerId(), number,
                invoice.invoiceDate(), invoice.subtotal(), invoice.vatAmount(), invoice.total());
        jdbcTemplate.update("""
            UPDATE sales_invoices
            SET tax_invoice_id = ?, version = version + 1, updated_at = now()
            WHERE id = ? AND company_id = ?
            """, taxInvoiceId, invoiceId, companyId);
        auditService.record("TAX_INVOICE_ISSUED", "TAX_INVOICE", taxInvoiceId);
        return taxInvoice(taxInvoiceId, companyId);
    }

    @PostMapping("/invoices/{invoiceId}/payments")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('sales:post')")
    @Transactional
    ReceiptResponse receivePayment(
            @PathVariable UUID invoiceId,
            @Valid @RequestBody ReceivePaymentRequest request) {
        UUID companyId = TenantContext.requiredCompanyId();
        InvoiceSnapshot invoice = invoiceSnapshot(invoiceId, companyId);
        if ("VOID".equals(invoice.status()) || "PAID".equals(invoice.status())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Invoice cannot receive payment");
        }
        BigDecimal remaining = invoice.total().subtract(invoice.paidAmount());
        if (request.amount().compareTo(remaining) > 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Payment exceeds outstanding amount");
        }
        LocalDate paymentDate = request.paymentDate() == null ? LocalDate.now() : request.paymentDate();
        UUID paymentId = UUID.randomUUID();
        UUID receiptId = UUID.randomUUID();
        String paymentNumber = numberService.next(companyId, invoice.branchId(), "PAY", paymentDate);
        String receiptNumber = numberService.next(companyId, invoice.branchId(), "RC", paymentDate);
        jdbcTemplate.update("""
            INSERT INTO payments(
                id, company_id, branch_id, number, direction, payment_date, method,
                currency, amount, bank_reference, status
            ) VALUES (?, ?, ?, ?, 'IN', ?, ?, 'THB', ?, ?, 'CONFIRMED')
            """, paymentId, companyId, invoice.branchId(), paymentNumber, paymentDate,
                request.method(), request.amount(), blankToNull(request.bankReference()));
        jdbcTemplate.update("""
            INSERT INTO receipts(
                id, company_id, customer_id, payment_id, number, receipt_date, amount, status
            ) VALUES (?, ?, ?, ?, ?, ?, ?, 'ISSUED')
            """, receiptId, companyId, invoice.customerId(), paymentId, receiptNumber,
                paymentDate, request.amount());
        jdbcTemplate.update("""
            INSERT INTO receipt_applications(
                id, company_id, receipt_id, sales_invoice_id, amount
            ) VALUES (?, ?, ?, ?, ?)
            """, UUID.randomUUID(), companyId, receiptId, invoiceId, request.amount());
        BigDecimal paid = invoice.paidAmount().add(request.amount());
        String status = paid.compareTo(invoice.total()) >= 0 ? "PAID" : "PARTIALLY_PAID";
        jdbcTemplate.update("""
            UPDATE sales_invoices
            SET paid_amount = ?, status = ?, version = version + 1, updated_at = now()
            WHERE id = ? AND company_id = ?
            """, paid, status, invoiceId, companyId);
        jdbcTemplate.update("""
            INSERT INTO cashflows(
                id, company_id, payment_id, flow_date, activity_type, amount, currency
            ) VALUES (?, ?, ?, ?, 'OPERATING', ?, 'THB')
            """, UUID.randomUUID(), companyId, paymentId, paymentDate, request.amount());
        auditService.record("RECEIPT_ISSUED", "RECEIPT", receiptId);
        accountingPostingService.postReceipt(
                companyId, invoice.branchId(), receiptId, invoice.customerId(), paymentDate,
                receiptNumber, request.amount());
        return receipt(receiptId, companyId);
    }

    private OrderSnapshot order(UUID orderId, UUID companyId) {
        return jdbcTemplate.query("""
            SELECT id, branch_id, customer_id, status, subtotal, vat_amount, total
            FROM sales_orders
            WHERE id = ? AND company_id = ?
            """, (rs, row) -> new OrderSnapshot(
                rs.getObject("id", UUID.class),
                rs.getObject("branch_id", UUID.class),
                rs.getObject("customer_id", UUID.class),
                rs.getString("status"),
                rs.getBigDecimal("subtotal"),
                rs.getBigDecimal("vat_amount"),
                rs.getBigDecimal("total")), orderId, companyId)
                .stream().findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    private SalesInvoiceResponse invoice(UUID invoiceId, UUID companyId) {
        return jdbcTemplate.query("""
            SELECT inv.id, inv.number, inv.invoice_date, inv.due_date, inv.status,
                   inv.subtotal, inv.vat_amount, inv.total, inv.paid_amount,
                   inv.tax_invoice_id, c.name AS customer, so.number AS sales_order_number
            FROM sales_invoices inv
            JOIN customers c ON c.id = inv.customer_id
            LEFT JOIN sales_orders so ON so.id = inv.sales_order_id
            WHERE inv.id = ? AND inv.company_id = ?
            """, (rs, row) -> new SalesInvoiceResponse(
                rs.getObject("id", UUID.class),
                rs.getString("number"),
                rs.getString("customer"),
                rs.getString("sales_order_number"),
                rs.getObject("invoice_date", LocalDate.class),
                rs.getObject("due_date", LocalDate.class),
                rs.getString("status"),
                rs.getBigDecimal("subtotal"),
                rs.getBigDecimal("vat_amount"),
                rs.getBigDecimal("total"),
                rs.getBigDecimal("paid_amount"),
                rs.getObject("tax_invoice_id", UUID.class)), invoiceId, companyId)
                .stream().findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    private InvoiceSnapshot invoiceSnapshot(UUID invoiceId, UUID companyId) {
        return jdbcTemplate.query("""
            SELECT id, branch_id, customer_id, tax_invoice_id, invoice_date, status,
                   subtotal, vat_amount, total, paid_amount
            FROM sales_invoices
            WHERE id = ? AND company_id = ?
            """, (rs, row) -> new InvoiceSnapshot(
                rs.getObject("id", UUID.class),
                rs.getObject("branch_id", UUID.class),
                rs.getObject("customer_id", UUID.class),
                rs.getObject("tax_invoice_id", UUID.class),
                rs.getObject("invoice_date", LocalDate.class),
                rs.getString("status"),
                rs.getBigDecimal("subtotal"),
                rs.getBigDecimal("vat_amount"),
                rs.getBigDecimal("total"),
                rs.getBigDecimal("paid_amount")), invoiceId, companyId)
                .stream().findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    private TaxInvoiceResponse taxInvoice(UUID id, UUID companyId) {
        return jdbcTemplate.query("""
            SELECT id, number, tax_invoice_date, direction, subtotal, vat_amount, total, status
            FROM tax_invoices
            WHERE id = ? AND company_id = ?
            """, (rs, row) -> new TaxInvoiceResponse(
                rs.getObject("id", UUID.class),
                rs.getString("number"),
                rs.getObject("tax_invoice_date", LocalDate.class),
                rs.getString("direction"),
                rs.getBigDecimal("subtotal"),
                rs.getBigDecimal("vat_amount"),
                rs.getBigDecimal("total"),
                rs.getString("status")), id, companyId)
                .stream().findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    private ReceiptResponse receipt(UUID id, UUID companyId) {
        return jdbcTemplate.query("""
            SELECT r.id, r.number, r.receipt_date, r.amount, r.status,
                   p.number AS payment_number, p.method, c.name AS customer
            FROM receipts r
            JOIN payments p ON p.id = r.payment_id
            JOIN customers c ON c.id = r.customer_id
            WHERE r.id = ? AND r.company_id = ?
            """, (rs, row) -> new ReceiptResponse(
                rs.getObject("id", UUID.class),
                rs.getString("number"),
                rs.getString("payment_number"),
                rs.getString("customer"),
                rs.getObject("receipt_date", LocalDate.class),
                rs.getBigDecimal("amount"),
                rs.getString("method"),
                rs.getString("status")), id, companyId)
                .stream().findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    private String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    public record InvoiceFromOrderRequest(LocalDate invoiceDate, LocalDate dueDate) {}

    public record ReceivePaymentRequest(
            @NotNull @DecimalMin("0.01") BigDecimal amount,
            LocalDate paymentDate,
            @NotBlank @Pattern(regexp = "CASH|BANK_TRANSFER|CARD|PROMPTPAY|CHEQUE|OTHER")
            String method,
            @Size(max = 255) String bankReference) {}

    public record SalesInvoiceResponse(
            UUID id,
            String number,
            String customer,
            String salesOrderNumber,
            LocalDate invoiceDate,
            LocalDate dueDate,
            String status,
            BigDecimal subtotal,
            BigDecimal vatAmount,
            BigDecimal total,
            BigDecimal paidAmount,
            UUID taxInvoiceId) {}

    public record TaxInvoiceResponse(
            UUID id,
            String number,
            LocalDate taxInvoiceDate,
            String direction,
            BigDecimal subtotal,
            BigDecimal vatAmount,
            BigDecimal total,
            String status) {}

    public record ReceiptResponse(
            UUID id,
            String number,
            String paymentNumber,
            String customer,
            LocalDate receiptDate,
            BigDecimal amount,
            String method,
            String status) {}

    private record OrderSnapshot(
            UUID id,
            UUID branchId,
            UUID customerId,
            String status,
            BigDecimal subtotal,
            BigDecimal vatAmount,
            BigDecimal total) {}

    private record InvoiceSnapshot(
            UUID id,
            UUID branchId,
            UUID customerId,
            UUID taxInvoiceId,
            LocalDate invoiceDate,
            String status,
            BigDecimal subtotal,
            BigDecimal vatAmount,
            BigDecimal total,
            BigDecimal paidAmount) {}
}
