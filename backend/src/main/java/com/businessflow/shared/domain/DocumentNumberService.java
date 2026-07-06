package com.businessflow.shared.domain;

import java.time.LocalDate;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class DocumentNumberService {
    private final JdbcTemplate jdbcTemplate;

    public DocumentNumberService(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public String next(UUID companyId, UUID branchId, String type, LocalDate date) {
        Long value = jdbcTemplate.queryForObject("""
            INSERT INTO document_sequences(
                company_id, branch_id, document_type, fiscal_year, next_value
            ) VALUES (?, ?, ?, ?, 2)
            ON CONFLICT (company_id, branch_id, document_type, fiscal_year)
            DO UPDATE SET next_value = document_sequences.next_value + 1, updated_at = now()
            RETURNING next_value - 1
            """, Long.class, companyId, branchId, type, date.getYear());
        if (value == null) {
            throw new IllegalStateException("document sequence allocation failed");
        }
        return "%s-%d-%06d".formatted(type, date.getYear(), value);
    }
}

