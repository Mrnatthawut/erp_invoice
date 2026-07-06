package com.businessflow.purchase.api;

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
@RequestMapping("/api/v1/purchase")
public class PurchaseBillingController {
    private final JdbcTemplate jdbcTemplate;
    private final DocumentNumberService numberService;
    private final AuditService auditService;
    private final AccountingPostingService accountingPostingService;

    public PurchaseBillingController(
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
    @PreAuthorize("hasAuthority('purchasing:read')")
    PageResponse<PurchaseInvoiceResponse> invoices(
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "50") @Min(1) @Max(200) int size) {
        UUID companyId = TenantContext.requiredCompanyId();
        int safePage = Math.max(0, page);
        int safeSize = Math.max(1, Math.min(size, 200));
        Long total = jdbcTemplate.queryForObject("""
            SELECT count(*) FROM purchase_invoices WHERE company_id = ?
            """, Long.class, companyId);
        List<PurchaseInvoiceResponse> items = jdbcTemplate.query("""
            SELECT inv.id, inv.number, inv.supplier_invoice_number, inv.invoice_date,
                   inv.due_date, inv.status, inv.subtotal, inv.vat_amount, inv.total,
                   inv.paid_amount, inv.tax_invoice_id, s.name AS supplier,
                   po.number AS purchase_order_number
            FROM purchase_invoices inv
            JOIN suppliers s ON s.id = inv.supplier_id
            LEFT JOIN purchase_orders po ON po.id = inv.purchase_order_id
            WHERE inv.company_id = ?
            ORDER BY inv.invoice_date DESC, inv.created_at DESC
            LIMIT ? OFFSET ?
            """, (rs, row) -> new PurchaseInvoiceResponse(
                rs.getObject("id", UUID.class),
                rs.getString("number"),
                rs.getString("supplier_invoice_number"),
                rs.getString("supplier"),
                rs.getString("purchase_order_number"),
                rs.getObject("invoice_date", LocalDate.class),
                rs.getObject("due_date", LocalDate.class),
                rs.getString("status"),
                rs.getBigDecimal("subtotal"),
                rs.getBigDecimal("vat_amount"),
                rs.getBigDecimal("total"),
                rs.getBigDecimal("paid_amount"),
                rs.getObject("tax_invoice_id", UUID.class)), companyId, safeSize, safePage * safeSize);
        return PageResponse.of(items, safePage, safeSize, total == null ? 0 : total);
    }

    @PostMapping("/orders/{orderId}/invoice")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('purchasing:write')")
    @Transactional
    PurchaseInvoiceResponse invoiceFromOrder(
            @PathVariable UUID orderId,
            @Valid @RequestBody PurchaseInvoiceFromOrderRequest request) {
        UUID companyId = TenantContext.requiredCompanyId();
        PurchaseOrderSnapshot order = order(orderId, companyId);
        if (!"APPROVED".equals(order.status())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Purchase order must be APPROVED");
        }
        boolean exists = Boolean.TRUE.equals(jdbcTemplate.queryForObject("""
            SELECT EXISTS(SELECT 1 FROM purchase_invoices WHERE company_id = ? AND purchase_order_id = ?)
            """, Boolean.class, companyId, orderId));
        if (exists) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Purchase order already has invoice");
        }
        UUID invoiceId = UUID.randomUUID();
        LocalDate invoiceDate = request.invoiceDate() == null ? LocalDate.now() : request.invoiceDate();
        LocalDate dueDate = request.dueDate() == null ? invoiceDate : request.dueDate();
        String number = numberService.next(companyId, order.branchId(), "PINV", invoiceDate);
        jdbcTemplate.update("""
            INSERT INTO purchase_invoices(
                id, company_id, branch_id, supplier_id, purchase_order_id, number,
                supplier_invoice_number, invoice_date, due_date, status, currency,
                subtotal, vat_amount, total
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 'ISSUED', 'THB', ?, ?, ?)
            """, invoiceId, companyId, order.branchId(), order.supplierId(), orderId,
                number, blankToNull(request.supplierInvoiceNumber()), invoiceDate, dueDate,
                order.subtotal(), order.vatAmount(), order.total());
        jdbcTemplate.update("""
            INSERT INTO purchase_invoice_items(
                id, company_id, purchase_invoice_id, line_number, product_id, description,
                quantity, unit_price, vat_rate, line_total
            )
            SELECT gen_random_uuid(), company_id, ?, line_number, product_id, description,
                   quantity, unit_price, vat_rate, line_total
            FROM purchase_order_items
            WHERE company_id = ? AND purchase_order_id = ?
            ORDER BY line_number
            """, invoiceId, companyId, orderId);
        auditService.record("PURCHASE_INVOICE_CREATED", "PURCHASE_INVOICE", invoiceId);
        accountingPostingService.postPurchaseInvoice(
                companyId, order.branchId(), invoiceId, order.supplierId(), invoiceDate,
                number, order.subtotal(), order.vatAmount(), order.total());
        return invoice(invoiceId, companyId);
    }

    @PostMapping("/invoices/{invoiceId}/tax-invoice")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('purchasing:write')")
    @Transactional
    TaxInvoiceResponse recordPurchaseTaxInvoice(@PathVariable UUID invoiceId) {
        UUID companyId = TenantContext.requiredCompanyId();
        PurchaseInvoiceSnapshot invoice = invoiceSnapshot(invoiceId, companyId);
        if (invoice.taxInvoiceId() != null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Purchase tax invoice already recorded");
        }
        UUID taxInvoiceId = UUID.randomUUID();
        String number = numberService.next(companyId, invoice.branchId(), "PTAX", invoice.invoiceDate());
        jdbcTemplate.update("""
            INSERT INTO tax_invoices(
                id, company_id, branch_id, supplier_id, number, tax_invoice_date,
                direction, subtotal, vat_amount, total, status
            ) VALUES (?, ?, ?, ?, ?, ?, 'PURCHASE', ?, ?, ?, 'ISSUED')
            """, taxInvoiceId, companyId, invoice.branchId(), invoice.supplierId(), number,
                invoice.invoiceDate(), invoice.subtotal(), invoice.vatAmount(), invoice.total());
        jdbcTemplate.update("""
            UPDATE purchase_invoices
            SET tax_invoice_id = ?, version = version + 1, updated_at = now()
            WHERE id = ? AND company_id = ?
            """, taxInvoiceId, invoiceId, companyId);
        auditService.record("PURCHASE_TAX_INVOICE_RECORDED", "TAX_INVOICE", taxInvoiceId);
        return taxInvoice(taxInvoiceId, companyId);
    }

    @PostMapping("/invoices/{invoiceId}/payments")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('purchasing:write')")
    @Transactional
    SupplierPaymentResponse paySupplier(
            @PathVariable UUID invoiceId,
            @Valid @RequestBody SupplierPaymentRequest request) {
        UUID companyId = TenantContext.requiredCompanyId();
        PurchaseInvoiceSnapshot invoice = invoiceSnapshot(invoiceId, companyId);
        if ("VOID".equals(invoice.status()) || "PAID".equals(invoice.status())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Purchase invoice cannot be paid");
        }
        BigDecimal remaining = invoice.total().subtract(invoice.paidAmount());
        if (request.amount().compareTo(remaining) > 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Payment exceeds outstanding amount");
        }
        LocalDate paymentDate = request.paymentDate() == null ? LocalDate.now() : request.paymentDate();
        UUID paymentId = UUID.randomUUID();
        String number = numberService.next(companyId, invoice.branchId(), "SPAY", paymentDate);
        jdbcTemplate.update("""
            INSERT INTO payments(
                id, company_id, branch_id, number, direction, payment_date, method,
                currency, amount, bank_reference, status
            ) VALUES (?, ?, ?, ?, 'OUT', ?, ?, 'THB', ?, ?, 'CONFIRMED')
            """, paymentId, companyId, invoice.branchId(), number, paymentDate,
                request.method(), request.amount(), blankToNull(request.bankReference()));
        jdbcTemplate.update("""
            INSERT INTO purchase_payment_applications(
                id, company_id, payment_id, purchase_invoice_id, amount
            ) VALUES (?, ?, ?, ?, ?)
            """, UUID.randomUUID(), companyId, paymentId, invoiceId, request.amount());
        BigDecimal paid = invoice.paidAmount().add(request.amount());
        String status = paid.compareTo(invoice.total()) >= 0 ? "PAID" : "PARTIALLY_PAID";
        jdbcTemplate.update("""
            UPDATE purchase_invoices
            SET paid_amount = ?, status = ?, version = version + 1, updated_at = now()
            WHERE id = ? AND company_id = ?
            """, paid, status, invoiceId, companyId);
        jdbcTemplate.update("""
            INSERT INTO cashflows(
                id, company_id, payment_id, flow_date, activity_type, amount, currency
            ) VALUES (?, ?, ?, ?, 'OPERATING', ?, 'THB')
            """, UUID.randomUUID(), companyId, paymentId, paymentDate, request.amount().negate());
        auditService.record("SUPPLIER_PAYMENT_CONFIRMED", "PAYMENT", paymentId);
        accountingPostingService.postSupplierPayment(
                companyId, invoice.branchId(), paymentId, invoice.supplierId(), paymentDate,
                number, request.amount());
        return payment(paymentId, companyId);
    }

    private PurchaseOrderSnapshot order(UUID id, UUID companyId) {
        return jdbcTemplate.query("""
            SELECT id, branch_id, supplier_id, status, subtotal, vat_amount, total
            FROM purchase_orders WHERE id = ? AND company_id = ?
            """, (rs, row) -> new PurchaseOrderSnapshot(
                rs.getObject("id", UUID.class),
                rs.getObject("branch_id", UUID.class),
                rs.getObject("supplier_id", UUID.class),
                rs.getString("status"),
                rs.getBigDecimal("subtotal"),
                rs.getBigDecimal("vat_amount"),
                rs.getBigDecimal("total")), id, companyId)
                .stream().findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    private PurchaseInvoiceResponse invoice(UUID id, UUID companyId) {
        return jdbcTemplate.query("""
            SELECT inv.id, inv.number, inv.supplier_invoice_number, inv.invoice_date,
                   inv.due_date, inv.status, inv.subtotal, inv.vat_amount, inv.total,
                   inv.paid_amount, inv.tax_invoice_id, s.name AS supplier,
                   po.number AS purchase_order_number
            FROM purchase_invoices inv
            JOIN suppliers s ON s.id = inv.supplier_id
            LEFT JOIN purchase_orders po ON po.id = inv.purchase_order_id
            WHERE inv.id = ? AND inv.company_id = ?
            """, (rs, row) -> new PurchaseInvoiceResponse(
                rs.getObject("id", UUID.class),
                rs.getString("number"),
                rs.getString("supplier_invoice_number"),
                rs.getString("supplier"),
                rs.getString("purchase_order_number"),
                rs.getObject("invoice_date", LocalDate.class),
                rs.getObject("due_date", LocalDate.class),
                rs.getString("status"),
                rs.getBigDecimal("subtotal"),
                rs.getBigDecimal("vat_amount"),
                rs.getBigDecimal("total"),
                rs.getBigDecimal("paid_amount"),
                rs.getObject("tax_invoice_id", UUID.class)), id, companyId)
                .stream().findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    private PurchaseInvoiceSnapshot invoiceSnapshot(UUID id, UUID companyId) {
        return jdbcTemplate.query("""
            SELECT id, branch_id, supplier_id, tax_invoice_id, invoice_date, status,
                   subtotal, vat_amount, total, paid_amount
            FROM purchase_invoices
            WHERE id = ? AND company_id = ?
            """, (rs, row) -> new PurchaseInvoiceSnapshot(
                rs.getObject("id", UUID.class),
                rs.getObject("branch_id", UUID.class),
                rs.getObject("supplier_id", UUID.class),
                rs.getObject("tax_invoice_id", UUID.class),
                rs.getObject("invoice_date", LocalDate.class),
                rs.getString("status"),
                rs.getBigDecimal("subtotal"),
                rs.getBigDecimal("vat_amount"),
                rs.getBigDecimal("total"),
                rs.getBigDecimal("paid_amount")), id, companyId)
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

    private SupplierPaymentResponse payment(UUID id, UUID companyId) {
        return jdbcTemplate.query("""
            SELECT p.id, p.number, p.payment_date, p.amount, p.method, p.bank_reference, p.status,
                   s.name AS supplier
            FROM payments p
            JOIN purchase_payment_applications app ON app.payment_id = p.id
            JOIN purchase_invoices inv ON inv.id = app.purchase_invoice_id
            JOIN suppliers s ON s.id = inv.supplier_id
            WHERE p.id = ? AND p.company_id = ?
            """, (rs, row) -> new SupplierPaymentResponse(
                rs.getObject("id", UUID.class),
                rs.getString("number"),
                rs.getString("supplier"),
                rs.getObject("payment_date", LocalDate.class),
                rs.getBigDecimal("amount"),
                rs.getString("method"),
                rs.getString("bank_reference"),
                rs.getString("status")), id, companyId)
                .stream().findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    private String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    public record PurchaseInvoiceFromOrderRequest(
            LocalDate invoiceDate,
            LocalDate dueDate,
            @Size(max = 100) String supplierInvoiceNumber) {}

    public record SupplierPaymentRequest(
            @NotNull @DecimalMin("0.01") BigDecimal amount,
            LocalDate paymentDate,
            @NotBlank @Pattern(regexp = "CASH|BANK_TRANSFER|CARD|PROMPTPAY|CHEQUE|OTHER")
            String method,
            @Size(max = 255) String bankReference) {}

    public record PurchaseInvoiceResponse(
            UUID id,
            String number,
            String supplierInvoiceNumber,
            String supplier,
            String purchaseOrderNumber,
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

    public record SupplierPaymentResponse(
            UUID id,
            String number,
            String supplier,
            LocalDate paymentDate,
            BigDecimal amount,
            String method,
            String bankReference,
            String status) {}

    private record PurchaseOrderSnapshot(
            UUID id,
            UUID branchId,
            UUID supplierId,
            String status,
            BigDecimal subtotal,
            BigDecimal vatAmount,
            BigDecimal total) {}

    private record PurchaseInvoiceSnapshot(
            UUID id,
            UUID branchId,
            UUID supplierId,
            UUID taxInvoiceId,
            LocalDate invoiceDate,
            String status,
            BigDecimal subtotal,
            BigDecimal vatAmount,
            BigDecimal total,
            BigDecimal paidAmount) {}
}
