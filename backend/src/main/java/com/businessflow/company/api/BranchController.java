package com.businessflow.company.api;

import com.businessflow.shared.audit.AuditService;
import com.businessflow.shared.tenancy.TenantContext;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.transaction.annotation.Transactional;

@RestController
@RequestMapping("/api/v1/branches")
public class BranchController {
    private final JdbcTemplate jdbcTemplate;
    private final AuditService auditService;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public BranchController(JdbcTemplate jdbcTemplate, AuditService auditService) {
        this.jdbcTemplate = jdbcTemplate;
        this.auditService = auditService;
    }

    @GetMapping
    @PreAuthorize("isAuthenticated()")
    List<BranchResponse> branches() {
        UUID companyId = TenantContext.requiredCompanyId();
        return jdbcTemplate.query("""
            SELECT id, code, name, tax_branch_number, is_head_office, address_json::text, updated_at
            FROM branches
            WHERE company_id = ?
            ORDER BY is_head_office DESC, code
            """, (rs, row) -> new BranchResponse(
                rs.getObject("id", UUID.class),
                rs.getString("code"),
                rs.getString("name"),
                rs.getString("tax_branch_number"),
                rs.getBoolean("is_head_office"),
                rs.getString("address_json"),
                rs.getObject("updated_at", OffsetDateTime.class)), companyId);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('admin:users')")
    @Transactional
    BranchResponse create(@Valid @RequestBody BranchRequest request) {
        UUID companyId = TenantContext.requiredCompanyId();
        String addressJson = normalizeAddressJson(request.addressJson());
        if (request.headOffice()) {
            clearHeadOffice(companyId, null);
        }
        UUID id = UUID.randomUUID();
        jdbcTemplate.update("""
            INSERT INTO branches(
                id, company_id, code, name, tax_branch_number, is_head_office, address_json
            ) VALUES (?, ?, ?, ?, ?, ?, ?::jsonb)
            """, id, companyId, normalizedCode(request.code()), request.name().trim(),
                request.taxBranchNumber(), request.headOffice(), addressJson);
        auditService.record("BRANCH_CREATED", "BRANCH", id);
        return branch(id);
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('admin:users')")
    @Transactional
    BranchResponse update(@PathVariable UUID id, @Valid @RequestBody BranchRequest request) {
        UUID companyId = TenantContext.requiredCompanyId();
        ensureBranchExists(companyId, id);
        String addressJson = normalizeAddressJson(request.addressJson());
        if (request.headOffice()) {
            clearHeadOffice(companyId, id);
        }
        int updated = jdbcTemplate.update("""
            UPDATE branches
            SET code = ?, name = ?, tax_branch_number = ?, is_head_office = ?,
                address_json = ?::jsonb, version = version + 1, updated_at = now()
            WHERE id = ? AND company_id = ?
            """, normalizedCode(request.code()), request.name().trim(), request.taxBranchNumber(),
                request.headOffice(), addressJson, id, companyId);
        if (updated == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Branch not found");
        }
        auditService.record("BRANCH_UPDATED", "BRANCH", id);
        return branch(id);
    }

    private BranchResponse branch(UUID id) {
        UUID companyId = TenantContext.requiredCompanyId();
        return jdbcTemplate.query("""
            SELECT id, code, name, tax_branch_number, is_head_office, address_json::text, updated_at
            FROM branches
            WHERE id = ? AND company_id = ?
            """, (rs, row) -> new BranchResponse(
                    rs.getObject("id", UUID.class),
                    rs.getString("code"),
                    rs.getString("name"),
                    rs.getString("tax_branch_number"),
                    rs.getBoolean("is_head_office"),
                    rs.getString("address_json"),
                    rs.getObject("updated_at", OffsetDateTime.class)), id, companyId)
                .stream()
                .findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Branch not found"));
    }

    private void ensureBranchExists(UUID companyId, UUID id) {
        Integer count = jdbcTemplate.queryForObject("""
            SELECT count(*)
            FROM branches
            WHERE id = ? AND company_id = ?
            """, Integer.class, id, companyId);
        if (count == null || count == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Branch not found");
        }
    }

    private void clearHeadOffice(UUID companyId, UUID exceptBranchId) {
        jdbcTemplate.update("""
            UPDATE branches
            SET is_head_office = false, version = version + 1, updated_at = now()
            WHERE company_id = ? AND (?::uuid IS NULL OR id <> ?)
              AND is_head_office = true
            """, companyId, exceptBranchId, exceptBranchId);
    }

    private String normalizedCode(String code) {
        return code.trim().toUpperCase();
    }

    private String normalizeAddressJson(String addressJson) {
        if (addressJson == null || addressJson.isBlank()) {
            return "{}";
        }
        try {
            objectMapper.readTree(addressJson);
            return addressJson;
        } catch (Exception ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "addressJson must be valid JSON");
        }
    }

    public record BranchResponse(
            UUID id,
            String code,
            String name,
            String taxBranchNumber,
            boolean headOffice,
            String addressJson,
            OffsetDateTime updatedAt) {}

    public record BranchRequest(
            @NotBlank @Size(max = 20) @Pattern(regexp = "[A-Za-z0-9_-]+") String code,
            @NotBlank @Size(max = 255) String name,
            @NotBlank @Size(min = 5, max = 5) @Pattern(regexp = "\\d{5}") String taxBranchNumber,
            boolean headOffice,
            @Size(max = 4000) String addressJson) {}
}
