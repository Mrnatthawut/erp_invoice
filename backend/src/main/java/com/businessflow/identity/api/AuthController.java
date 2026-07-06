package com.businessflow.identity.api;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();
    private static final String DUMMY_PASSWORD_HASH =
            "$2a$12$0HqS5pT5tEdF0pDmY5vNRe7P7nARh1Gj4Zz0bCXqvHILfOu6Slb3y";

    private final JdbcTemplate jdbcTemplate;
    private final PasswordEncoder passwordEncoder;
    private final JwtEncoder jwtEncoder;
    private final Duration accessTokenTtl;
    private final Duration refreshTokenTtl;

    public AuthController(
            JdbcTemplate jdbcTemplate,
            PasswordEncoder passwordEncoder,
            JwtEncoder jwtEncoder,
            @Value("${app.security.access-token-ttl:PT15M}") Duration accessTokenTtl,
            @Value("${app.security.refresh-token-ttl:P14D}") Duration refreshTokenTtl) {
        this.jdbcTemplate = jdbcTemplate;
        this.passwordEncoder = passwordEncoder;
        this.jwtEncoder = jwtEncoder;
        this.accessTokenTtl = accessTokenTtl;
        this.refreshTokenTtl = refreshTokenTtl;
    }

    @PostMapping("/login")
    LoginResponse login(
            @Valid @RequestBody LoginRequest request,
            HttpServletRequest servletRequest,
            HttpServletResponse servletResponse) {
        UserAccount account = findByEmail(request.email()).orElse(null);
        String hash = account == null || account.passwordHash() == null
                ? DUMMY_PASSWORD_HASH : account.passwordHash();
        boolean passwordMatches = passwordEncoder.matches(request.password(), hash);
        if (account == null || !passwordMatches || !"ACTIVE".equals(account.status())
                || account.isLocked()) {
            if (account != null) {
                recordFailedLogin(account.id());
            }
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "อีเมลหรือรหัสผ่านไม่ถูกต้อง");
        }

        jdbcTemplate.update("""
            UPDATE users
            SET failed_login_count = 0, locked_until = NULL, last_login_at = now()
            WHERE id = ?
            """, account.id());
        return issueSession(account, UUID.randomUUID(), servletRequest, servletResponse);
    }

    @PostMapping("/refresh")
    LoginResponse refresh(
            @CookieValue(name = "refresh_token", required = false) String rawToken,
            HttpServletRequest servletRequest,
            HttpServletResponse servletResponse) {
        if (rawToken == null || rawToken.isBlank()) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "ไม่พบ refresh token");
        }
        RefreshToken token = findRefreshToken(hash(rawToken))
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.UNAUTHORIZED, "refresh token ไม่ถูกต้อง"));
        if (token.usedAt() != null || token.revokedAt() != null
                || token.expiresAt().isBefore(Instant.now())) {
            revokeFamily(token.familyId());
            clearRefreshCookie(servletResponse);
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "session หมดอายุ");
        }
        jdbcTemplate.update("UPDATE refresh_tokens SET used_at = now() WHERE id = ?", token.id());
        UserAccount account = findById(token.userId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED));
        return issueSession(account, token.familyId(), servletRequest, servletResponse);
    }

    @PostMapping("/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void logout(
            @CookieValue(name = "refresh_token", required = false) String rawToken,
            HttpServletResponse response) {
        if (rawToken != null) {
            jdbcTemplate.update("""
                UPDATE refresh_tokens SET revoked_at = now()
                WHERE token_hash = ? AND revoked_at IS NULL
                """, hash(rawToken));
        }
        clearRefreshCookie(response);
    }

    private LoginResponse issueSession(
            UserAccount account,
            UUID familyId,
            HttpServletRequest request,
            HttpServletResponse response) {
        List<CompanyAccess> companies = companyAccess(account.id());
        if (companies.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "ผู้ใช้ไม่มีสิทธิ์เข้าบริษัท");
        }
        List<String> permissions = permissions(account.id());
        Instant now = Instant.now();
        Instant expiresAt = now.plus(accessTokenTtl);
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer("businessflow")
                .issuedAt(now)
                .expiresAt(expiresAt)
                .subject(account.externalSubject())
                .claim("user_id", account.id().toString())
                .claim("name", account.displayName())
                .claim("permissions", permissions)
                .claim("company_ids", companies.stream().map(c -> c.id().toString()).toList())
                .build();
        String accessToken = jwtEncoder.encode(JwtEncoderParameters.from(
                JwsHeader.with(MacAlgorithm.HS256).build(), claims)).getTokenValue();

        String refreshToken = randomToken();
        UUID refreshId = UUID.randomUUID();
        jdbcTemplate.update("""
            INSERT INTO refresh_tokens(
                id, user_id, token_hash, family_id, expires_at, user_agent_hash, ip_address
            ) VALUES (?, ?, ?, ?, ?, ?, cast(? as inet))
            """, refreshId, account.id(), hash(refreshToken), familyId,
                Timestamp.from(now.plus(refreshTokenTtl)),
                hash(request.getHeader(HttpHeaders.USER_AGENT)),
                clientIp(request));
        setRefreshCookie(response, refreshToken);
        return new LoginResponse(
                accessToken,
                accessTokenTtl.toSeconds(),
                new CurrentUser(account.id(), account.displayName(), account.email()),
                companies,
                permissions);
    }

    private Optional<UserAccount> findByEmail(String email) {
        return jdbcTemplate.query("""
            SELECT id, external_subject, email, display_name, status, password_hash,
                   locked_until
            FROM users WHERE lower(email) = lower(?)
            """, (rs, row) -> new UserAccount(
                rs.getObject("id", UUID.class),
                rs.getString("external_subject"),
                rs.getString("email"),
                rs.getString("display_name"),
                rs.getString("status"),
                rs.getString("password_hash"),
                rs.getTimestamp("locked_until") == null
                        ? null : rs.getTimestamp("locked_until").toInstant()), email)
                .stream().findFirst();
    }

    private Optional<UserAccount> findById(UUID id) {
        return jdbcTemplate.query("""
            SELECT id, external_subject, email, display_name, status, password_hash,
                   locked_until
            FROM users WHERE id = ?
            """, (rs, row) -> new UserAccount(
                rs.getObject("id", UUID.class),
                rs.getString("external_subject"),
                rs.getString("email"),
                rs.getString("display_name"),
                rs.getString("status"),
                rs.getString("password_hash"),
                rs.getTimestamp("locked_until") == null
                        ? null : rs.getTimestamp("locked_until").toInstant()), id)
                .stream().findFirst();
    }

    private Optional<RefreshToken> findRefreshToken(String tokenHash) {
        return jdbcTemplate.query("""
            SELECT id, user_id, family_id, expires_at, used_at, revoked_at
            FROM refresh_tokens WHERE token_hash = ?
            """, (rs, row) -> new RefreshToken(
                rs.getObject("id", UUID.class),
                rs.getObject("user_id", UUID.class),
                rs.getObject("family_id", UUID.class),
                rs.getTimestamp("expires_at").toInstant(),
                rs.getTimestamp("used_at") == null ? null : rs.getTimestamp("used_at").toInstant(),
                rs.getTimestamp("revoked_at") == null
                        ? null : rs.getTimestamp("revoked_at").toInstant()), tokenHash)
                .stream().findFirst();
    }

    private List<CompanyAccess> companyAccess(UUID userId) {
        return jdbcTemplate.query("""
            SELECT DISTINCT company.id, company.display_name
            FROM company_memberships membership
            JOIN companies company ON company.id = membership.company_id
            WHERE membership.user_id = ? AND membership.status = 'ACTIVE'
              AND company.status = 'ACTIVE'
            ORDER BY company.display_name
            """, (rs, row) -> new CompanyAccess(
                rs.getObject("id", UUID.class), rs.getString("display_name")), userId);
    }

    private List<String> permissions(UUID userId) {
        return jdbcTemplate.queryForList("""
            SELECT DISTINCT permission.code
            FROM company_memberships membership
            JOIN role_permissions role_permission ON role_permission.role_id = membership.role_id
            JOIN permissions permission ON permission.id = role_permission.permission_id
            WHERE membership.user_id = ? AND membership.status = 'ACTIVE'
            ORDER BY permission.code
            """, String.class, userId);
    }

    private void recordFailedLogin(UUID userId) {
        jdbcTemplate.update("""
            UPDATE users
            SET failed_login_count = failed_login_count + 1,
                locked_until = CASE WHEN failed_login_count + 1 >= 5
                    THEN now() + interval '15 minutes' ELSE locked_until END
            WHERE id = ?
            """, userId);
    }

    private void revokeFamily(UUID familyId) {
        jdbcTemplate.update("""
            UPDATE refresh_tokens SET revoked_at = now()
            WHERE family_id = ? AND revoked_at IS NULL
            """, familyId);
    }

    private void setRefreshCookie(HttpServletResponse response, String value) {
        response.addHeader(HttpHeaders.SET_COOKIE,
                "refresh_token=" + value
                + "; Path=/api/v1/auth; Max-Age=" + refreshTokenTtl.toSeconds()
                + "; HttpOnly; SameSite=Strict");
    }

    private void clearRefreshCookie(HttpServletResponse response) {
        response.addHeader(HttpHeaders.SET_COOKIE,
                "refresh_token=; Path=/api/v1/auth; Max-Age=0; HttpOnly; SameSite=Strict");
    }

    private String randomToken() {
        byte[] bytes = new byte[32];
        SECURE_RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private String hash(String value) {
        try {
            String safeValue = value == null ? "" : value;
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(safeValue.getBytes(StandardCharsets.UTF_8));
            return java.util.HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private String clientIp(HttpServletRequest request) {
        String forwarded = request.getHeader("X-Forwarded-For");
        return forwarded == null ? request.getRemoteAddr() : forwarded.split(",")[0].trim();
    }

    public record LoginRequest(@NotBlank @Email String email, @NotBlank String password) {}
    public record LoginResponse(
            String accessToken,
            long expiresIn,
            CurrentUser user,
            List<CompanyAccess> companies,
            List<String> permissions) {}
    public record CurrentUser(UUID id, String displayName, String email) {}
    public record CompanyAccess(UUID id, String name) {}

    private record UserAccount(
            UUID id,
            String externalSubject,
            String email,
            String displayName,
            String status,
            String passwordHash,
            Instant lockedUntil) {
        boolean isLocked() {
            return lockedUntil != null && lockedUntil.isAfter(Instant.now());
        }
    }

    private record RefreshToken(
            UUID id,
            UUID userId,
            UUID familyId,
            Instant expiresAt,
            Instant usedAt,
            Instant revokedAt) {}
}
