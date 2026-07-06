package com.businessflow.inventory.api;

import com.businessflow.shared.api.PageResponse;
import com.businessflow.shared.audit.AuditService;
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
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/inventory")
public class InventoryController {
    private final JdbcTemplate jdbcTemplate;
    private final AuditService auditService;

    public InventoryController(JdbcTemplate jdbcTemplate, AuditService auditService) {
        this.jdbcTemplate = jdbcTemplate;
        this.auditService = auditService;
    }

    @GetMapping("/warehouses")
    @PreAuthorize("hasAuthority('inventory:read')")
    List<WarehouseResponse> warehouses() {
        UUID companyId = TenantContext.requiredCompanyId();
        return jdbcTemplate.query("""
            SELECT w.id, w.code, w.name, w.status, b.name AS branch
            FROM warehouses w
            JOIN branches b ON b.id = w.branch_id
            WHERE w.company_id = ? AND w.status <> 'ARCHIVED'
            ORDER BY w.code
            """, (rs, row) -> new WarehouseResponse(
                rs.getObject("id", UUID.class),
                rs.getString("code"),
                rs.getString("name"),
                rs.getString("branch"),
                rs.getString("status")), companyId);
    }

    @GetMapping("/balances")
    @PreAuthorize("hasAuthority('inventory:read')")
    PageResponse<InventoryBalanceResponse> balances(
            @RequestParam(required = false) UUID warehouseId,
            @RequestParam(defaultValue = "") @Size(max = 200) String q,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "50") @Min(1) @Max(200) int size) {
        UUID companyId = TenantContext.requiredCompanyId();
        int safeSize = Math.max(1, Math.min(size, 200));
        int safePage = Math.max(0, page);
        String term = "%" + q.strip().toLowerCase() + "%";
        Long total = jdbcTemplate.queryForObject("""
            SELECT count(*)
            FROM products p
            LEFT JOIN (
                SELECT company_id, warehouse_id, product_id, sum(quantity_on_hand) AS quantity_on_hand
                FROM inventory
                GROUP BY company_id, warehouse_id, product_id
            ) stock ON stock.company_id = p.company_id AND stock.product_id = p.id
            LEFT JOIN warehouses w ON w.id = stock.warehouse_id
            WHERE p.company_id = ? AND p.status <> 'ARCHIVED'
              AND (?::uuid IS NULL OR stock.warehouse_id = ?::uuid)
              AND (? = '%%' OR lower(p.sku) LIKE ? OR lower(p.name) LIKE ?)
            """, Long.class, companyId, warehouseId, warehouseId, term, term, term);
        List<InventoryBalanceResponse> items = jdbcTemplate.query("""
            SELECT p.id AS product_id, p.sku, p.name AS product_name, p.unit_code,
                   p.minimum_stock, p.standard_cost,
                   w.id AS warehouse_id, coalesce(w.code, '-') AS warehouse_code,
                   coalesce(w.name, '-') AS warehouse_name,
                   coalesce(stock.quantity_on_hand, 0) AS quantity_on_hand
            FROM products p
            LEFT JOIN (
                SELECT company_id, warehouse_id, product_id, sum(quantity_on_hand) AS quantity_on_hand
                FROM inventory
                GROUP BY company_id, warehouse_id, product_id
            ) stock ON stock.company_id = p.company_id AND stock.product_id = p.id
            LEFT JOIN warehouses w ON w.id = stock.warehouse_id
            WHERE p.company_id = ? AND p.status <> 'ARCHIVED'
              AND (?::uuid IS NULL OR stock.warehouse_id = ?::uuid)
              AND (? = '%%' OR lower(p.sku) LIKE ? OR lower(p.name) LIKE ?)
            ORDER BY p.name, w.code NULLS LAST
            LIMIT ? OFFSET ?
            """, (rs, row) -> new InventoryBalanceResponse(
                rs.getObject("product_id", UUID.class),
                rs.getString("sku"),
                rs.getString("product_name"),
                rs.getString("unit_code"),
                rs.getObject("warehouse_id", UUID.class),
                rs.getString("warehouse_code"),
                rs.getString("warehouse_name"),
                rs.getBigDecimal("quantity_on_hand"),
                rs.getBigDecimal("minimum_stock"),
                rs.getBigDecimal("standard_cost"),
                rs.getBigDecimal("quantity_on_hand").compareTo(rs.getBigDecimal("minimum_stock")) <= 0),
                companyId, warehouseId, warehouseId, term, term, term, safeSize, safePage * safeSize);
        return PageResponse.of(items, safePage, safeSize, total == null ? 0 : total);
    }

    @GetMapping("/transactions")
    @PreAuthorize("hasAuthority('inventory:read')")
    PageResponse<InventoryTransactionResponse> transactions(
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "50") @Min(1) @Max(200) int size) {
        UUID companyId = TenantContext.requiredCompanyId();
        int safeSize = Math.max(1, Math.min(size, 200));
        int safePage = Math.max(0, page);
        Long total = jdbcTemplate.queryForObject("""
            SELECT count(*) FROM inventory_transactions WHERE company_id = ?
            """, Long.class, companyId);
        List<InventoryTransactionResponse> items = jdbcTemplate.query("""
            SELECT t.id, t.transaction_type, t.occurred_at, t.quantity, t.unit_cost,
                   t.source_type, p.sku, p.name AS product_name, w.code AS warehouse_code,
                   w.name AS warehouse_name
            FROM inventory_transactions t
            JOIN products p ON p.id = t.product_id
            JOIN warehouses w ON w.id = t.warehouse_id
            WHERE t.company_id = ?
            ORDER BY t.occurred_at DESC, t.created_at DESC
            LIMIT ? OFFSET ?
            """, (rs, row) -> new InventoryTransactionResponse(
                rs.getObject("id", UUID.class),
                rs.getString("transaction_type"),
                rs.getObject("occurred_at", OffsetDateTime.class),
                rs.getBigDecimal("quantity"),
                rs.getBigDecimal("unit_cost"),
                rs.getString("source_type"),
                rs.getString("sku"),
                rs.getString("product_name"),
                rs.getString("warehouse_code"),
                rs.getString("warehouse_name")),
                companyId, safeSize, safePage * safeSize);
        return PageResponse.of(items, safePage, safeSize, total == null ? 0 : total);
    }

    @PostMapping("/movements")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('inventory:adjust')")
    @Transactional
    InventoryTransactionResponse movement(@Valid @RequestBody InventoryMovementRequest request) {
        UUID companyId = TenantContext.requiredCompanyId();
        requireOwned("warehouses", request.warehouseId(), companyId);
        requireOwned("products", request.productId(), companyId);
        BigDecimal signedQuantity = signedQuantity(request, companyId);
        if (signedQuantity.compareTo(BigDecimal.ZERO) == 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Adjustment quantity is unchanged");
        }
        UUID id = UUID.randomUUID();
        jdbcTemplate.update("""
            INSERT INTO inventory_transactions(
                id, company_id, warehouse_id, product_id, transaction_type, occurred_at,
                quantity, unit_cost, lot_number, expiration_date, source_type, source_id, correlation_id
            ) VALUES (?, ?, ?, ?, ?, now(), ?, ?, ?, ?, 'MANUAL_MOVEMENT', ?, ?)
            """, id, companyId, request.warehouseId(), request.productId(), request.movementType(),
                signedQuantity, request.unitCost(), blankToNull(request.lotNumber()), request.expirationDate(),
                id, id);
        auditService.record("INVENTORY_MOVEMENT_CREATED", "INVENTORY_TRANSACTION", id);
        return transaction(id, companyId);
    }

    private BigDecimal signedQuantity(InventoryMovementRequest request, UUID companyId) {
        BigDecimal quantity = request.quantity();
        return switch (request.movementType()) {
            case "STOCK_IN" -> quantity;
            case "STOCK_OUT" -> {
                BigDecimal current = currentQuantity(companyId, request.warehouseId(), request.productId());
                if (current.subtract(quantity).compareTo(BigDecimal.ZERO) < 0) {
                    throw new ResponseStatusException(HttpStatus.CONFLICT, "Insufficient stock");
                }
                yield quantity.negate();
            }
            case "ADJUSTMENT" -> {
                BigDecimal current = currentQuantity(companyId, request.warehouseId(), request.productId());
                yield quantity.subtract(current);
            }
            default -> throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid movement type");
        };
    }

    private BigDecimal currentQuantity(UUID companyId, UUID warehouseId, UUID productId) {
        BigDecimal value = jdbcTemplate.queryForObject("""
            SELECT coalesce(sum(quantity_on_hand), 0)
            FROM inventory
            WHERE company_id = ? AND warehouse_id = ? AND product_id = ?
            """, BigDecimal.class, companyId, warehouseId, productId);
        return value == null ? BigDecimal.ZERO : value;
    }

    private InventoryTransactionResponse transaction(UUID id, UUID companyId) {
        return jdbcTemplate.query("""
            SELECT t.id, t.transaction_type, t.occurred_at, t.quantity, t.unit_cost,
                   t.source_type, p.sku, p.name AS product_name, w.code AS warehouse_code,
                   w.name AS warehouse_name
            FROM inventory_transactions t
            JOIN products p ON p.id = t.product_id
            JOIN warehouses w ON w.id = t.warehouse_id
            WHERE t.id = ? AND t.company_id = ?
            """, (rs, row) -> new InventoryTransactionResponse(
                rs.getObject("id", UUID.class),
                rs.getString("transaction_type"),
                rs.getObject("occurred_at", OffsetDateTime.class),
                rs.getBigDecimal("quantity"),
                rs.getBigDecimal("unit_cost"),
                rs.getString("source_type"),
                rs.getString("sku"),
                rs.getString("product_name"),
                rs.getString("warehouse_code"),
                rs.getString("warehouse_name")), id, companyId)
                .stream().findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    private void requireOwned(String table, UUID id, UUID companyId) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM " + table + " WHERE id = ? AND company_id = ? AND status <> 'ARCHIVED'",
                Integer.class, id, companyId);
        if (count == null || count == 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid tenant resource");
        }
    }

    private String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    public record WarehouseResponse(
            UUID id, String code, String name, String branch, String status) {}

    public record InventoryBalanceResponse(
            UUID productId,
            String sku,
            String productName,
            String unitCode,
            UUID warehouseId,
            String warehouseCode,
            String warehouseName,
            BigDecimal quantityOnHand,
            BigDecimal minimumStock,
            BigDecimal standardCost,
            boolean lowStock) {}

    public record InventoryTransactionResponse(
            UUID id,
            String transactionType,
            OffsetDateTime occurredAt,
            BigDecimal quantity,
            BigDecimal unitCost,
            String sourceType,
            String sku,
            String productName,
            String warehouseCode,
            String warehouseName) {}

    public record InventoryMovementRequest(
            @NotNull UUID warehouseId,
            @NotNull UUID productId,
            @NotBlank @Pattern(regexp = "STOCK_IN|STOCK_OUT|ADJUSTMENT") String movementType,
            @NotNull @DecimalMin("0.0000") BigDecimal quantity,
            @DecimalMin("0.0") BigDecimal unitCost,
            @Size(max = 100) String lotNumber,
            java.time.LocalDate expirationDate) {}
}
