package com.businessflow.sales.api;

import com.businessflow.shared.audit.AuditService;
import com.businessflow.shared.domain.DocumentNumberService;
import com.businessflow.shared.tenancy.TenantContext;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1")
public class OrderController {
    private final JdbcTemplate jdbcTemplate;
    private final DocumentNumberService numberService;
    private final AuditService auditService;

    public OrderController(
            JdbcTemplate jdbcTemplate,
            DocumentNumberService numberService,
            AuditService auditService) {
        this.jdbcTemplate = jdbcTemplate;
        this.numberService = numberService;
        this.auditService = auditService;
    }

    @PostMapping("/sales/orders")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('sales:write')")
    @Transactional
    OrderResponse createSalesOrder(@Valid @RequestBody SalesOrderRequest request) {
        UUID companyId = TenantContext.requiredCompanyId();
        requireOwned("branches", request.branchId(), companyId);
        requireOwned("customers", request.customerId(), companyId);
        validateProducts(request.items(), companyId);
        Totals totals = calculate(request.items());
        UUID id = UUID.randomUUID();
        LocalDate date = request.orderDate() == null ? LocalDate.now() : request.orderDate();
        String number = numberService.next(companyId, request.branchId(), "SO", date);
        jdbcTemplate.update("""
            INSERT INTO sales_orders(
                id, company_id, branch_id, customer_id, number, order_date, status,
                currency, exchange_rate, subtotal, discount, vat_amount, total
            ) VALUES (?, ?, ?, ?, ?, ?, 'DRAFT', 'THB', 1, ?, 0, ?, ?)
            """, id, companyId, request.branchId(), request.customerId(), number, date,
                totals.subtotal(), totals.vat(), totals.total());
        insertSalesItems(id, companyId, request.items());
        auditService.record("SALES_ORDER_CREATED", "SALES_ORDER", id);
        return new OrderResponse(id, number, "DRAFT", totals.subtotal(), totals.vat(), totals.total());
    }

    @PostMapping("/sales/orders/{id}/confirm")
    @PreAuthorize("hasAuthority('sales:post')")
    @Transactional
    OrderResponse confirmSalesOrder(@PathVariable UUID id) {
        UUID companyId = TenantContext.requiredCompanyId();
        int updated = jdbcTemplate.update("""
            UPDATE sales_orders SET status = 'CONFIRMED', version = version + 1,
                updated_at = now()
            WHERE id = ? AND company_id = ? AND status = 'DRAFT'
            """, id, companyId);
        requireTransition(updated, "Sales order must exist and be DRAFT");
        auditService.record("SALES_ORDER_CONFIRMED", "SALES_ORDER", id);
        return salesOrder(id, companyId);
    }

    @PostMapping("/purchase/orders")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('purchasing:write')")
    @Transactional
    OrderResponse createPurchaseOrder(@Valid @RequestBody PurchaseOrderRequest request) {
        UUID companyId = TenantContext.requiredCompanyId();
        requireOwned("branches", request.branchId(), companyId);
        requireOwned("suppliers", request.supplierId(), companyId);
        validateProducts(request.items(), companyId);
        Totals totals = calculate(request.items());
        UUID id = UUID.randomUUID();
        LocalDate date = request.orderDate() == null ? LocalDate.now() : request.orderDate();
        String number = numberService.next(companyId, request.branchId(), "PO", date);
        jdbcTemplate.update("""
            INSERT INTO purchase_orders(
                id, company_id, branch_id, supplier_id, number, order_date,
                expected_date, status, currency, subtotal, vat_amount, total
            ) VALUES (?, ?, ?, ?, ?, ?, ?, 'DRAFT', 'THB', ?, ?, ?)
            """, id, companyId, request.branchId(), request.supplierId(), number,
                date, request.expectedDate(), totals.subtotal(), totals.vat(), totals.total());
        insertPurchaseItems(id, companyId, request.items());
        auditService.record("PURCHASE_ORDER_CREATED", "PURCHASE_ORDER", id);
        return new OrderResponse(id, number, "DRAFT", totals.subtotal(), totals.vat(), totals.total());
    }

    @PostMapping("/purchase/orders/{id}/approve")
    @PreAuthorize("hasAuthority('purchasing:write')")
    @Transactional
    OrderResponse approvePurchaseOrder(@PathVariable UUID id) {
        UUID companyId = TenantContext.requiredCompanyId();
        int updated = jdbcTemplate.update("""
            UPDATE purchase_orders SET status = 'APPROVED', version = version + 1,
                updated_at = now()
            WHERE id = ? AND company_id = ? AND status = 'DRAFT'
            """, id, companyId);
        requireTransition(updated, "Purchase order must exist and be DRAFT");
        auditService.record("PURCHASE_ORDER_APPROVED", "PURCHASE_ORDER", id);
        return purchaseOrder(id, companyId);
    }

    private void insertSalesItems(UUID orderId, UUID companyId, List<OrderLineRequest> items) {
        int line = 1;
        for (OrderLineRequest item : items) {
            BigDecimal lineTotal = lineSubtotal(item);
            jdbcTemplate.update("""
                INSERT INTO sales_order_items(
                    id, company_id, sales_order_id, line_number, product_id,
                    description, quantity, unit_price, discount, vat_rate, line_total
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, 0, ?, ?)
                """, UUID.randomUUID(), companyId, orderId, line++, item.productId(),
                    item.description().strip(), item.quantity(), item.unitPrice(),
                    item.vatRate(), lineTotal);
        }
    }

    private void insertPurchaseItems(UUID orderId, UUID companyId, List<OrderLineRequest> items) {
        int line = 1;
        for (OrderLineRequest item : items) {
            BigDecimal lineTotal = lineSubtotal(item);
            jdbcTemplate.update("""
                INSERT INTO purchase_order_items(
                    id, company_id, purchase_order_id, line_number, product_id,
                    description, quantity, unit_price, vat_rate, line_total
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, UUID.randomUUID(), companyId, orderId, line++, item.productId(),
                    item.description().strip(), item.quantity(), item.unitPrice(),
                    item.vatRate(), lineTotal);
        }
    }

    private Totals calculate(List<OrderLineRequest> items) {
        BigDecimal subtotal = BigDecimal.ZERO;
        BigDecimal vat = BigDecimal.ZERO;
        for (OrderLineRequest item : items) {
            BigDecimal lineSubtotal = lineSubtotal(item);
            subtotal = subtotal.add(lineSubtotal);
            vat = vat.add(lineSubtotal.multiply(item.vatRate())
                    .setScale(4, RoundingMode.HALF_UP));
        }
        subtotal = subtotal.setScale(4, RoundingMode.HALF_UP);
        vat = vat.setScale(4, RoundingMode.HALF_UP);
        return new Totals(subtotal, vat, subtotal.add(vat));
    }

    private BigDecimal lineSubtotal(OrderLineRequest item) {
        return item.quantity().multiply(item.unitPrice()).setScale(4, RoundingMode.HALF_UP);
    }

    private void validateProducts(List<OrderLineRequest> items, UUID companyId) {
        for (OrderLineRequest item : items) {
            if (item.productId() != null) {
                requireOwned("products", item.productId(), companyId);
            }
        }
    }

    private void requireOwned(String table, UUID id, UUID companyId) {
        String statusClause = "branches".equals(table) ? "" : " AND status <> 'ARCHIVED'";
        Integer count = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM " + table
                + " WHERE id = ? AND company_id = ?" + statusClause,
                Integer.class, id, companyId);
        if (count == null || count == 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid tenant resource");
        }
    }

    private void requireTransition(int updated, String message) {
        if (updated == 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, message);
        }
    }

    private OrderResponse salesOrder(UUID id, UUID companyId) {
        return jdbcTemplate.query("""
            SELECT id, number, status, subtotal, vat_amount, total
            FROM sales_orders WHERE id = ? AND company_id = ?
            """, (rs, row) -> new OrderResponse(
                rs.getObject("id", UUID.class), rs.getString("number"), rs.getString("status"),
                rs.getBigDecimal("subtotal"), rs.getBigDecimal("vat_amount"),
                rs.getBigDecimal("total")), id, companyId).stream().findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    private OrderResponse purchaseOrder(UUID id, UUID companyId) {
        return jdbcTemplate.query("""
            SELECT id, number, status, subtotal, vat_amount, total
            FROM purchase_orders WHERE id = ? AND company_id = ?
            """, (rs, row) -> new OrderResponse(
                rs.getObject("id", UUID.class), rs.getString("number"), rs.getString("status"),
                rs.getBigDecimal("subtotal"), rs.getBigDecimal("vat_amount"),
                rs.getBigDecimal("total")), id, companyId).stream().findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    public record SalesOrderRequest(
            @NotNull UUID branchId,
            @NotNull UUID customerId,
            LocalDate orderDate,
            @NotEmpty @Size(max = 200) List<@Valid OrderLineRequest> items) {}

    public record PurchaseOrderRequest(
            @NotNull UUID branchId,
            @NotNull UUID supplierId,
            LocalDate orderDate,
            LocalDate expectedDate,
            @NotEmpty @Size(max = 200) List<@Valid OrderLineRequest> items) {}

    public record OrderLineRequest(
            UUID productId,
            @NotBlank @Size(max = 1000) String description,
            @NotNull @DecimalMin("0.0001") BigDecimal quantity,
            @NotNull @DecimalMin("0.0") BigDecimal unitPrice,
            @NotNull @DecimalMin("0.0") BigDecimal vatRate) {}

    public record OrderResponse(
            UUID id, String number, String status,
            BigDecimal subtotal, BigDecimal vatAmount, BigDecimal total) {}

    private record Totals(BigDecimal subtotal, BigDecimal vat, BigDecimal total) {}
}
