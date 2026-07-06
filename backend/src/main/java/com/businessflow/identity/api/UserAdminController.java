package com.businessflow.identity.api;

import com.businessflow.shared.audit.AuditService;
import com.businessflow.shared.tenancy.TenantContext;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/admin")
public class UserAdminController {
    private final JdbcTemplate jdbcTemplate;
    private final PasswordEncoder passwordEncoder;
    private final AuditService auditService;

    public UserAdminController(
            JdbcTemplate jdbcTemplate,
            PasswordEncoder passwordEncoder,
            AuditService auditService) {
        this.jdbcTemplate = jdbcTemplate;
        this.passwordEncoder = passwordEncoder;
        this.auditService = auditService;
    }

    @GetMapping("/roles")
    @PreAuthorize("hasAuthority('admin:users')")
    List<RoleOption> roles() {
        UUID companyId = TenantContext.requiredCompanyId();
        return jdbcTemplate.query("""
            SELECT role.id, role.code, role.name, role.system_role,
                   count(role_permission.permission_id)::int AS permission_count
            FROM roles role
            LEFT JOIN role_permissions role_permission ON role_permission.role_id = role.id
            WHERE role.company_id = ? OR role.company_id IS NULL
            GROUP BY role.id, role.code, role.name, role.system_role
            ORDER BY role.system_role DESC, role.code
            """, (rs, row) -> new RoleOption(
                    rs.getObject("id", UUID.class),
                    rs.getString("code"),
                    rs.getString("name"),
                    rs.getBoolean("system_role"),
                    rs.getInt("permission_count")), companyId);
    }

    @PostMapping("/users")
    @PreAuthorize("hasAuthority('admin:users')")
    @Transactional
    UserMembershipResponse createUser(@Valid @RequestBody CreateUserRequest request) {
        UUID companyId = TenantContext.requiredCompanyId();
        String normalizedEmail = request.email().trim().toLowerCase();
        validateRole(companyId, request.roleId());
        validateBranch(companyId, request.branchId());

        UUID userId = findUserIdByEmail(normalizedEmail).orElseGet(() -> createLocalUser(request, normalizedEmail));
        jdbcTemplate.update("""
            UPDATE users
            SET display_name = CASE WHEN trim(?) = '' THEN display_name ELSE ? END,
                preferred_locale = ?,
                status = 'ACTIVE',
                updated_at = now(),
                version = version + 1
            WHERE id = ?
            """, request.displayName(), request.displayName(), request.preferredLocale(), userId);

        UUID membershipId = jdbcTemplate.query("""
            INSERT INTO company_memberships(id, company_id, user_id, role_id, branch_id, status)
            VALUES (gen_random_uuid(), ?, ?, ?, ?, 'ACTIVE')
            ON CONFLICT (company_id, user_id, role_id, branch_id)
            DO UPDATE SET status = 'ACTIVE'
            RETURNING id
            """, (rs, row) -> rs.getObject("id", UUID.class),
                companyId, userId, request.roleId(), request.branchId())
                .stream()
                .findFirst()
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.INTERNAL_SERVER_ERROR, "Cannot create membership"));

        auditService.record("USER_MEMBERSHIP_CREATED", "USER", userId);
        return membership(membershipId);
    }

    @PatchMapping("/memberships/{membershipId}")
    @PreAuthorize("hasAuthority('admin:users')")
    @Transactional
    UserMembershipResponse updateMembership(
            @PathVariable UUID membershipId,
            @Valid @RequestBody MembershipStatusRequest request) {
        UUID companyId = TenantContext.requiredCompanyId();
        MembershipTarget target = jdbcTemplate.query("""
            SELECT id, user_id, status
            FROM company_memberships
            WHERE id = ? AND company_id = ?
            """, (rs, row) -> new MembershipTarget(
                    rs.getObject("id", UUID.class),
                    rs.getObject("user_id", UUID.class),
                    rs.getString("status")), membershipId, companyId)
                .stream()
                .findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Membership not found"));
        if (!"ACTIVE".equals(request.status()) && target.userId().equals(currentUserId())) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "Cannot suspend your own active admin membership");
        }
        jdbcTemplate.update("""
            UPDATE company_memberships
            SET status = ?
            WHERE id = ? AND company_id = ?
            """, request.status(), membershipId, companyId);
        auditService.record("USER_MEMBERSHIP_" + request.status(), "USER", target.userId());
        return membership(membershipId);
    }

    private UUID createLocalUser(CreateUserRequest request, String normalizedEmail) {
        if (request.password() == null || request.password().length() < 8) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Password must be at least 8 characters");
        }
        return jdbcTemplate.query("""
            INSERT INTO users(
                id, external_subject, email, display_name, preferred_locale,
                status, mfa_enrolled, password_hash, password_changed_at
            )
            VALUES (gen_random_uuid(), ?, ?, ?, ?, 'ACTIVE', false, ?, now())
            RETURNING id
            """, (rs, row) -> rs.getObject("id", UUID.class),
                "local-" + UUID.randomUUID(), normalizedEmail, request.displayName(),
                request.preferredLocale(), passwordEncoder.encode(request.password()))
                .stream()
                .findFirst()
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.INTERNAL_SERVER_ERROR, "Cannot create user"));
    }

    private Optional<UUID> findUserIdByEmail(String email) {
        return jdbcTemplate.query("""
            SELECT id
            FROM users
            WHERE lower(email) = ?
            """, (rs, row) -> rs.getObject("id", UUID.class), email)
                .stream()
                .findFirst();
    }

    private void validateRole(UUID companyId, UUID roleId) {
        Integer count = jdbcTemplate.queryForObject("""
            SELECT count(*)
            FROM roles
            WHERE id = ? AND (company_id = ? OR company_id IS NULL)
            """, Integer.class, roleId, companyId);
        if (count == null || count == 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Role is not available for this company");
        }
    }

    private void validateBranch(UUID companyId, UUID branchId) {
        if (branchId == null) {
            return;
        }
        Integer count = jdbcTemplate.queryForObject("""
            SELECT count(*)
            FROM branches
            WHERE id = ? AND company_id = ?
            """, Integer.class, branchId, companyId);
        if (count == null || count == 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Branch is not available for this company");
        }
    }

    private UserMembershipResponse membership(UUID membershipId) {
        UUID companyId = TenantContext.requiredCompanyId();
        return jdbcTemplate.query("""
            SELECT membership.id AS membership_id,
                   app_user.id, app_user.email, app_user.display_name, app_user.status,
                   membership.status AS membership_status,
                   app_user.mfa_enrolled, app_user.last_login_at,
                   role.code AS role_code, role.name AS role_name,
                   branch.code AS branch_code
            FROM company_memberships membership
            JOIN users app_user ON app_user.id = membership.user_id
            JOIN roles role ON role.id = membership.role_id
            LEFT JOIN branches branch ON branch.id = membership.branch_id
            WHERE membership.id = ? AND membership.company_id = ?
            """, (rs, row) -> new UserMembershipResponse(
                    rs.getObject("membership_id", UUID.class),
                    rs.getObject("id", UUID.class),
                    rs.getString("email"),
                    rs.getString("display_name"),
                    rs.getString("status"),
                    rs.getString("membership_status"),
                    rs.getBoolean("mfa_enrolled"),
                    rs.getObject("last_login_at", OffsetDateTime.class),
                    rs.getString("role_code"),
                    rs.getString("role_name"),
                    rs.getString("branch_code")), membershipId, companyId)
                .stream()
                .findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Membership not found"));
    }

    private UUID currentUserId() {
        Object principal = SecurityContextHolder.getContext().getAuthentication().getPrincipal();
        if (principal instanceof Jwt jwt) {
            return UUID.fromString(jwt.getClaimAsString("user_id"));
        }
        throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "JWT user context is required");
    }

    public record RoleOption(
            UUID id,
            String code,
            String name,
            boolean systemRole,
            int permissionCount) {}

    public record CreateUserRequest(
            @Email @NotBlank @Size(max = 320) String email,
            @NotBlank @Size(max = 255) String displayName,
            @Size(min = 8, max = 72) String password,
            @NotNull UUID roleId,
            UUID branchId,
            @NotBlank @Size(max = 15) String preferredLocale) {}

    public record MembershipStatusRequest(
            @NotBlank @Pattern(regexp = "ACTIVE|SUSPENDED") String status) {}

    public record UserMembershipResponse(
            UUID membershipId,
            UUID id,
            String email,
            String displayName,
            String status,
            String membershipStatus,
            boolean mfaEnrolled,
            OffsetDateTime lastLoginAt,
            String roleCode,
            String roleName,
            String branchCode) {}

    private record MembershipTarget(UUID id, UUID userId, String status) {}
}
