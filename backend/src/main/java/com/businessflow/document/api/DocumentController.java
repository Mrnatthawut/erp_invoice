package com.businessflow.document.api;

import com.businessflow.shared.api.PageResponse;
import com.businessflow.shared.audit.AuditService;
import com.businessflow.shared.tenancy.TenantContext;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.io.IOException;
import java.io.InputStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Array;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.PreparedStatementCreator;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/documents")
public class DocumentController {
    private final JdbcTemplate jdbcTemplate;
    private final AuditService auditService;
    private final Path storageRoot;

    public DocumentController(
            JdbcTemplate jdbcTemplate,
            AuditService auditService,
            @Value("${app.storage.local-path:/var/businessflow/documents}") String storageRoot) {
        this.jdbcTemplate = jdbcTemplate;
        this.auditService = auditService;
        this.storageRoot = Path.of(storageRoot).toAbsolutePath().normalize();
    }

    @GetMapping
    @PreAuthorize("hasAuthority('documents:read')")
    PageResponse<DocumentResponse> documents(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "25") int size,
            @RequestParam(defaultValue = "") String q,
            @RequestParam(defaultValue = "") String type) {
        int safeSize = Math.max(1, Math.min(size, 200));
        int safePage = Math.max(0, page);
        UUID companyId = TenantContext.requiredCompanyId();
        String term = "%" + q.strip().toLowerCase() + "%";
        String typeFilter = type.strip();
        Long total = jdbcTemplate.queryForObject("""
            SELECT count(*)
            FROM documents d
            JOIN document_versions v
              ON v.document_id = d.id AND v.version = d.current_version
            LEFT JOIN ocr_jobs o ON o.document_version_id = v.id
            WHERE d.company_id = ?
              AND (? = '' OR d.document_type = ?)
              AND (? = '%%' OR lower(d.title) LIKE ? OR lower(array_to_string(d.tags, ',')) LIKE ?)
            """, Long.class, companyId, typeFilter, typeFilter, term, term, term);
        List<DocumentResponse> items = jdbcTemplate.query("""
            SELECT d.id, d.document_type, d.title, d.current_version, d.status,
                   d.tags, d.created_at, v.media_type, v.size_bytes, v.sha256,
                   v.ocr_status, coalesce(o.review_status, 'NOT_READY') AS review_status,
                   coalesce(o.status, 'PENDING') AS ocr_job_status
            FROM documents d
            JOIN document_versions v
              ON v.document_id = d.id AND v.version = d.current_version
            LEFT JOIN ocr_jobs o ON o.document_version_id = v.id
            WHERE d.company_id = ?
              AND (? = '' OR d.document_type = ?)
              AND (? = '%%' OR lower(d.title) LIKE ? OR lower(array_to_string(d.tags, ',')) LIKE ?)
            ORDER BY d.created_at DESC
            LIMIT ? OFFSET ?
            """, (rs, row) -> new DocumentResponse(
                rs.getObject("id", UUID.class),
                rs.getString("document_type"),
                rs.getString("title"),
                rs.getInt("current_version"),
                rs.getString("status"),
                List.of((String[]) rs.getArray("tags").getArray()),
                rs.getString("media_type"),
                rs.getLong("size_bytes"),
                rs.getString("sha256"),
                rs.getString("ocr_status"),
                rs.getString("ocr_job_status"),
                rs.getString("review_status"),
                rs.getObject("created_at", java.time.OffsetDateTime.class)),
                companyId, typeFilter, typeFilter, term, term, term, safeSize, safePage * safeSize);
        return PageResponse.of(items, safePage, safeSize, total == null ? 0 : total);
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('documents:write')")
    @Transactional
    DocumentResponse upload(
            @RequestPart("file") MultipartFile file,
            @RequestParam(defaultValue = "RECEIPT") @Size(max = 40) String documentType,
            @RequestParam(defaultValue = "") @Size(max = 500) String title,
            @RequestParam(defaultValue = "") String tags) {
        if (file.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "File is required");
        }
        if (file.getSize() > 20L * 1024L * 1024L) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "File exceeds 20 MB");
        }
        UUID companyId = TenantContext.requiredCompanyId();
        StoredFile stored = storeFile(companyId, file);
        boolean duplicate = Boolean.TRUE.equals(jdbcTemplate.queryForObject("""
            SELECT EXISTS(SELECT 1 FROM document_versions WHERE company_id = ? AND sha256 = ?)
            """, Boolean.class, companyId, stored.sha256()));
        if (duplicate) {
            deleteQuietly(stored.path());
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Duplicate document file");
        }
        UUID documentId = UUID.randomUUID();
        UUID versionId = UUID.randomUUID();
        UUID actorId = currentUserId();
        String safeTitle = title.isBlank()
                ? StringUtils.cleanPath(file.getOriginalFilename() == null ? "เอกสาร" : file.getOriginalFilename())
                : title.strip();
        String[] normalizedTags = parseTags(tags);
        jdbcTemplate.update(connection -> {
            var ps = connection.prepareStatement("""
                INSERT INTO documents(
                    id, company_id, document_type, title, current_version, status, tags, created_by
                ) VALUES (?, ?, ?, ?, 1, 'ACTIVE', ?, ?)
                """);
            ps.setObject(1, documentId);
            ps.setObject(2, companyId);
            ps.setString(3, documentType.strip().toUpperCase());
            ps.setString(4, safeTitle);
            ps.setArray(5, connection.createArrayOf("text", normalizedTags));
            ps.setObject(6, actorId);
            return ps;
        });
        jdbcTemplate.update("""
            INSERT INTO document_versions(
                id, company_id, document_id, version, storage_key, media_type,
                size_bytes, sha256, ocr_status, created_by
            ) VALUES (?, ?, ?, 1, ?, ?, ?, ?, 'PENDING', ?)
            """, versionId, companyId, documentId, stored.storageKey(),
                file.getContentType() == null ? MediaType.APPLICATION_OCTET_STREAM_VALUE : file.getContentType(),
                file.getSize(), stored.sha256(), actorId);
        jdbcTemplate.update("""
            INSERT INTO ocr_jobs(
                id, company_id, document_version_id, provider_code, provider_model_version,
                status, review_status
            ) VALUES (?, ?, ?, 'LOCAL_PLACEHOLDER', 'manual-review-v1', 'PENDING', 'NOT_READY')
            """, UUID.randomUUID(), companyId, versionId);
        auditService.record("DOCUMENT_UPLOADED", "DOCUMENT", documentId);
        return find(documentId, companyId);
    }

    @PatchMapping("/{id}")
    @PreAuthorize("hasAuthority('documents:write')")
    DocumentResponse update(@PathVariable UUID id, @Valid @RequestBody DocumentUpdateRequest request) {
        UUID companyId = TenantContext.requiredCompanyId();
        String[] tags = parseTags(String.join(",", request.tags() == null ? List.of() : request.tags()));
        int updated = jdbcTemplate.update(connection -> {
            var ps = connection.prepareStatement("""
                UPDATE documents
                SET title = coalesce(?, title),
                    document_type = coalesce(?, document_type),
                    status = coalesce(?, status),
                    tags = ?,
                    updated_at = now()
                WHERE id = ? AND company_id = ?
                """);
            ps.setString(1, blankToNull(request.title()));
            ps.setString(2, blankToNull(request.documentType()));
            ps.setString(3, blankToNull(request.status()));
            ps.setArray(4, connection.createArrayOf("text", tags));
            ps.setObject(5, id);
            ps.setObject(6, companyId);
            return ps;
        });
        if (updated == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        auditService.record("DOCUMENT_UPDATED", "DOCUMENT", id);
        return find(id, companyId);
    }

    @GetMapping("/{id}/download")
    @PreAuthorize("hasAuthority('documents:read')")
    ResponseEntity<Resource> download(@PathVariable UUID id) {
        UUID companyId = TenantContext.requiredCompanyId();
        DocumentFile file = jdbcTemplate.query("""
            SELECT d.title, v.storage_key, v.media_type, v.size_bytes
            FROM documents d
            JOIN document_versions v
              ON v.document_id = d.id AND v.version = d.current_version
            WHERE d.id = ? AND d.company_id = ?
            """, (rs, row) -> new DocumentFile(
                rs.getString("title"), rs.getString("storage_key"),
                rs.getString("media_type"), rs.getLong("size_bytes")), id, companyId)
                .stream().findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        Path path = storageRoot.resolve(file.storageKey()).normalize();
        if (!path.startsWith(storageRoot) || !Files.exists(path)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        String encoded = URLEncoder.encode(file.title(), StandardCharsets.UTF_8).replace("+", "%20");
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(file.mediaType()))
                .contentLength(file.sizeBytes())
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(encoded, StandardCharsets.UTF_8).build().toString())
                .body(new FileSystemResource(path));
    }

    private DocumentResponse find(UUID id, UUID companyId) {
        return jdbcTemplate.query("""
            SELECT d.id, d.document_type, d.title, d.current_version, d.status,
                   d.tags, d.created_at, v.media_type, v.size_bytes, v.sha256,
                   v.ocr_status, coalesce(o.review_status, 'NOT_READY') AS review_status,
                   coalesce(o.status, 'PENDING') AS ocr_job_status
            FROM documents d
            JOIN document_versions v
              ON v.document_id = d.id AND v.version = d.current_version
            LEFT JOIN ocr_jobs o ON o.document_version_id = v.id
            WHERE d.id = ? AND d.company_id = ?
            """, (rs, row) -> new DocumentResponse(
                rs.getObject("id", UUID.class),
                rs.getString("document_type"),
                rs.getString("title"),
                rs.getInt("current_version"),
                rs.getString("status"),
                List.of((String[]) rs.getArray("tags").getArray()),
                rs.getString("media_type"),
                rs.getLong("size_bytes"),
                rs.getString("sha256"),
                rs.getString("ocr_status"),
                rs.getString("ocr_job_status"),
                rs.getString("review_status"),
                rs.getObject("created_at", java.time.OffsetDateTime.class)), id, companyId)
                .stream().findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    private StoredFile storeFile(UUID companyId, MultipartFile file) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            String original = StringUtils.cleanPath(file.getOriginalFilename() == null ? "upload.bin" : file.getOriginalFilename());
            String extension = original.contains(".") ? original.substring(original.lastIndexOf('.')) : "";
            String storageKey = companyId + "/" + UUID.randomUUID() + extension.toLowerCase();
            Path target = storageRoot.resolve(storageKey).normalize();
            if (!target.startsWith(storageRoot)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid storage path");
            }
            Files.createDirectories(target.getParent());
            try (InputStream input = new DigestInputStream(file.getInputStream(), digest)) {
                Files.copy(input, target);
            }
            return new StoredFile(storageKey, target, HexFormat.of().formatHex(digest.digest()));
        } catch (IOException | NoSuchAlgorithmException exception) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Cannot store document");
        }
    }

    private String[] parseTags(String tags) {
        if (tags == null || tags.isBlank()) {
            return new String[0];
        }
        return java.util.Arrays.stream(tags.split(","))
                .map(String::strip)
                .filter(value -> !value.isBlank())
                .distinct()
                .limit(20)
                .toArray(String[]::new);
    }

    private UUID currentUserId() {
        Object principal = SecurityContextHolder.getContext().getAuthentication().getPrincipal();
        if (principal instanceof Jwt jwt) {
            return UUID.fromString(jwt.getClaimAsString("user_id"));
        }
        throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
    }

    private String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    private void deleteQuietly(Path path) {
        try {
            Files.deleteIfExists(path);
        } catch (IOException ignored) {
        }
    }

    public record DocumentUpdateRequest(
            @Size(max = 500) String title,
            @Size(max = 40) String documentType,
            @Pattern(regexp = "ACTIVE|ARCHIVED|QUARANTINED") String status,
            List<@Size(max = 80) String> tags) {}

    public record DocumentResponse(
            UUID id,
            String documentType,
            String title,
            int currentVersion,
            String status,
            List<String> tags,
            String mediaType,
            long sizeBytes,
            String sha256,
            String ocrStatus,
            String ocrJobStatus,
            String reviewStatus,
            java.time.OffsetDateTime createdAt) {}

    private record StoredFile(String storageKey, Path path, String sha256) {}
    private record DocumentFile(String title, String storageKey, String mediaType, long sizeBytes) {}
}
