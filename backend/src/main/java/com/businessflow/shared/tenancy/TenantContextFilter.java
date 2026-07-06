package com.businessflow.shared.tenancy;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
public class TenantContextFilter extends OncePerRequestFilter {
    private final JdbcTemplate jdbcTemplate;

    public TenantContextFilter(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {
        String rawCompanyId = request.getHeader("X-Company-Id");
        if (rawCompanyId == null || rawCompanyId.isBlank()) {
            if (request.getRequestURI().startsWith("/api/v1/")
                    && SecurityContextHolder.getContext().getAuthentication() != null) {
                writeProblem(response, 400, "COMPANY_CONTEXT_REQUIRED",
                        "X-Company-Id is required for tenant APIs");
                return;
            }
            filterChain.doFilter(request, response);
            return;
        }
        try {
            UUID companyId = UUID.fromString(rawCompanyId);
            Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
            if (authentication == null || !(authentication.getPrincipal() instanceof Jwt jwt)) {
                filterChain.doFilter(request, response);
                return;
            }
            if (!hasActiveMembership(jwt.getSubject(), companyId)) {
                writeProblem(response, 403, "COMPANY_ACCESS_DENIED",
                        "The authenticated user has no active membership for this company");
                return;
            }
            TenantContext.set(companyId);
            filterChain.doFilter(request, response);
        } catch (IllegalArgumentException ex) {
            writeProblem(response, 400, "INVALID_COMPANY_ID", "X-Company-Id must be a UUID");
        } finally {
            TenantContext.clear();
        }
    }

    private boolean hasActiveMembership(String subject, UUID companyId) {
        Integer count = jdbcTemplate.queryForObject("""
            SELECT count(*)
            FROM company_memberships membership
            JOIN users app_user ON app_user.id = membership.user_id
            WHERE membership.company_id = ?
              AND app_user.external_subject = ?
              AND membership.status = 'ACTIVE'
              AND app_user.status = 'ACTIVE'
            """, Integer.class, companyId, subject);
        return count != null && count > 0;
    }

    private void writeProblem(
            HttpServletResponse response, int status, String code, String detail) throws IOException {
        response.setStatus(status);
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.getWriter().write("""
            {"type":"about:blank","title":"Tenant context rejected","status":%d,
             "code":"%s","detail":"%s"}""".formatted(status, code, detail));
    }
}
