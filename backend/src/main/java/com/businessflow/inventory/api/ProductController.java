package com.businessflow.inventory.api;

import com.businessflow.shared.api.PageResponse;
import com.businessflow.shared.audit.AuditService;
import com.businessflow.shared.tenancy.TenantContext;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/products")
public class ProductController {
    private final JdbcTemplate jdbcTemplate;
    private final AuditService auditService;

    public ProductController(JdbcTemplate jdbcTemplate, AuditService auditService) {
        this.jdbcTemplate = jdbcTemplate;
        this.auditService = auditService;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('inventory:read')")
    PageResponse<ProductResponse> list(
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "25") @Min(1) @Max(200) int size,
            @RequestParam(defaultValue = "") @Size(max = 200) String q) {
        UUID companyId = TenantContext.requiredCompanyId();
        String term = "%" + q.strip().toLowerCase() + "%";
        Long total = jdbcTemplate.queryForObject("""
            SELECT count(*) FROM products
            WHERE company_id = ? AND status <> 'ARCHIVED'
              AND (? = '%%' OR lower(sku) LIKE ? OR lower(name) LIKE ?)
            """, Long.class, companyId, term, term, term);
        List<ProductResponse> items = jdbcTemplate.query("""
            SELECT id, sku, barcode, name, product_type, unit_code, sale_price,
                   standard_cost, minimum_stock, track_lot, track_expiry, status, version
            FROM products WHERE company_id = ? AND status <> 'ARCHIVED'
              AND (? = '%%' OR lower(sku) LIKE ? OR lower(name) LIKE ?)
            ORDER BY name, sku LIMIT ? OFFSET ?
            """, (rs, row) -> map(rs), companyId, term, term, term, size, page * size);
        return PageResponse.of(items, page, size, total == null ? 0 : total);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('inventory:adjust')")
    ProductResponse create(@Valid @RequestBody ProductRequest request) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update("""
            INSERT INTO products(
                id, company_id, sku, barcode, name, product_type, unit_code,
                sale_price, standard_cost, minimum_stock, track_lot, track_expiry, status
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'ACTIVE')
            """, id, TenantContext.requiredCompanyId(), request.sku().strip(),
                blankToNull(request.barcode()), request.name().strip(), request.productType(),
                request.unitCode().strip(), request.salePrice(), request.standardCost(),
                request.minimumStock(), request.trackLot(), request.trackExpiry());
        auditService.record("PRODUCT_CREATED", "PRODUCT", id);
        return find(id);
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('inventory:adjust')")
    ProductResponse update(@PathVariable UUID id, @Valid @RequestBody ProductRequest request) {
        int updated = jdbcTemplate.update("""
            UPDATE products SET sku = ?, barcode = ?, name = ?, product_type = ?,
                unit_code = ?, sale_price = ?, standard_cost = ?, minimum_stock = ?,
                track_lot = ?, track_expiry = ?, version = version + 1, updated_at = now()
            WHERE id = ? AND company_id = ? AND status <> 'ARCHIVED'
            """, request.sku().strip(), blankToNull(request.barcode()), request.name().strip(),
                request.productType(), request.unitCode().strip(), request.salePrice(),
                request.standardCost(), request.minimumStock(), request.trackLot(),
                request.trackExpiry(), id, TenantContext.requiredCompanyId());
        requireUpdated(updated);
        auditService.record("PRODUCT_UPDATED", "PRODUCT", id);
        return find(id);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasAuthority('inventory:adjust')")
    void archive(@PathVariable UUID id) {
        int updated = jdbcTemplate.update("""
            UPDATE products SET status = 'ARCHIVED', version = version + 1, updated_at = now()
            WHERE id = ? AND company_id = ? AND status <> 'ARCHIVED'
            """, id, TenantContext.requiredCompanyId());
        requireUpdated(updated);
        auditService.record("PRODUCT_ARCHIVED", "PRODUCT", id);
    }

    private ProductResponse find(UUID id) {
        return jdbcTemplate.query("""
            SELECT id, sku, barcode, name, product_type, unit_code, sale_price,
                   standard_cost, minimum_stock, track_lot, track_expiry, status, version
            FROM products WHERE id = ? AND company_id = ?
            """, (rs, row) -> map(rs), id, TenantContext.requiredCompanyId())
                .stream().findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    private ProductResponse map(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new ProductResponse(
                rs.getObject("id", UUID.class), rs.getString("sku"), rs.getString("barcode"),
                rs.getString("name"), rs.getString("product_type"), rs.getString("unit_code"),
                rs.getBigDecimal("sale_price"), rs.getBigDecimal("standard_cost"),
                rs.getBigDecimal("minimum_stock"), rs.getBoolean("track_lot"),
                rs.getBoolean("track_expiry"), rs.getString("status"), rs.getLong("version"));
    }

    private void requireUpdated(int updated) {
        if (updated == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
    }

    private String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    public record ProductRequest(
            @NotBlank @Size(max = 80) String sku,
            @Size(max = 80) String barcode,
            @NotBlank @Size(max = 255) String name,
            @NotBlank @Pattern(regexp = "STOCK|SERVICE|BUNDLE") String productType,
            @NotBlank @Size(max = 20) String unitCode,
            @DecimalMin("0.0") BigDecimal salePrice,
            @DecimalMin("0.0") BigDecimal standardCost,
            @DecimalMin("0.0") BigDecimal minimumStock,
            boolean trackLot,
            boolean trackExpiry) {}

    public record ProductResponse(
            UUID id, String sku, String barcode, String name, String productType,
            String unitCode, BigDecimal salePrice, BigDecimal standardCost,
            BigDecimal minimumStock, boolean trackLot, boolean trackExpiry,
            String status, long version) {}
}

