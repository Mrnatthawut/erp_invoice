package com.businessflow.accounting.domain;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class JournalEntryTest {
    @Test
    void acceptsBalancedEntry() {
        JournalEntry entry = new JournalEntry(UUID.randomUUID(), List.of(
                new JournalEntry.Line(UUID.randomUUID(), new BigDecimal("107.00"), BigDecimal.ZERO),
                new JournalEntry.Line(UUID.randomUUID(), BigDecimal.ZERO, new BigDecimal("100.00")),
                new JournalEntry.Line(UUID.randomUUID(), BigDecimal.ZERO, new BigDecimal("7.00"))));
        assertDoesNotThrow(entry::validateBalanced);
    }

    @Test
    void rejectsUnbalancedEntry() {
        JournalEntry entry = new JournalEntry(UUID.randomUUID(), List.of(
                new JournalEntry.Line(UUID.randomUUID(), BigDecimal.TEN, BigDecimal.ZERO),
                new JournalEntry.Line(UUID.randomUUID(), BigDecimal.ZERO, BigDecimal.ONE)));
        assertThrows(IllegalStateException.class, entry::validateBalanced);
    }
}

