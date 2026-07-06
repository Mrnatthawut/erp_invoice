package com.businessflow.accounting.domain;

import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

public record JournalEntry(UUID id, List<Line> lines) {
    public JournalEntry {
        Objects.requireNonNull(id, "id is required");
        lines = List.copyOf(lines);
        if (lines.size() < 2) {
            throw new IllegalArgumentException("journal requires at least two lines");
        }
    }

    public void validateBalanced() {
        BigDecimal debits = lines.stream().map(Line::debit).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal credits = lines.stream().map(Line::credit).reduce(BigDecimal.ZERO, BigDecimal::add);
        if (debits.compareTo(credits) != 0 || debits.signum() <= 0) {
            throw new IllegalStateException("journal entry is not balanced");
        }
    }

    public record Line(UUID accountId, BigDecimal debit, BigDecimal credit) {
        public Line {
            Objects.requireNonNull(accountId, "accountId is required");
            debit = requireNonNegative(debit, "debit");
            credit = requireNonNegative(credit, "credit");
            if (debit.signum() > 0 == (credit.signum() > 0)) {
                throw new IllegalArgumentException("line must contain either debit or credit");
            }
        }

        private static BigDecimal requireNonNegative(BigDecimal value, String field) {
            Objects.requireNonNull(value, field + " is required");
            if (value.signum() < 0) {
                throw new IllegalArgumentException(field + " cannot be negative");
            }
            return value;
        }
    }
}

