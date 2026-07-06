package com.businessflow.shared.audit;

import com.businessflow.shared.tenancy.TenantContext;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;

@Service
public class AuditService {
    private final JdbcTemplate jdbcTemplate;

    public AuditService(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public void record(String action, String resourceType, UUID resourceId) {
        UUID actorId = currentUserId();
        jdbcTemplate.update("""
            INSERT INTO audit_logs(
                company_id, actor_user_id, action, resource_type, resource_id,
                correlation_id, metadata_json
            ) VALUES (?, ?, ?, ?, ?, ?, '{}'::jsonb)
            """, TenantContext.requiredCompanyId(), actorId, action, resourceType,
                resourceId, UUID.randomUUID());
    }

    private UUID currentUserId() {
        Object principal = SecurityContextHolder.getContext().getAuthentication().getPrincipal();
        if (principal instanceof Jwt jwt) {
            return UUID.fromString(jwt.getClaimAsString("user_id"));
        }
        throw new IllegalStateException("JWT user context is required");
    }
}

