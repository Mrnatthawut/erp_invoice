package com.businessflow.insights.domain;

import static com.businessflow.insights.domain.BusinessHealthScore.Band.GOOD;
import static com.businessflow.insights.domain.BusinessHealthScore.Band.INSUFFICIENT_DATA;
import static com.businessflow.insights.domain.BusinessHealthScore.Pillar.INVENTORY;
import static com.businessflow.insights.domain.BusinessHealthScore.Pillar.LIQUIDITY;
import static com.businessflow.insights.domain.BusinessHealthScore.Pillar.PAYABLES;
import static com.businessflow.insights.domain.BusinessHealthScore.Pillar.PROFITABILITY;
import static com.businessflow.insights.domain.BusinessHealthScore.Pillar.RECEIVABLES;
import static com.businessflow.insights.domain.BusinessHealthScore.Pillar.TAX_READINESS;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.util.Map;
import org.junit.jupiter.api.Test;

class BusinessHealthScoreTest {
    @Test
    void calculatesExplainableWeightedScore() {
        BusinessHealthScore.Result result = BusinessHealthScore.calculate(Map.of(
                PROFITABILITY, observation("80", "1"),
                LIQUIDITY, observation("70", "1"),
                TAX_READINESS, observation("90", "1"),
                RECEIVABLES, observation("60", "1"),
                PAYABLES, observation("75", "1"),
                INVENTORY, observation("85", "1")
        ), new BigDecimal("0.70"));

        assertEquals(new BigDecimal("77.00"), result.score().orElseThrow());
        assertEquals(GOOD, result.band());
        assertEquals(new BigDecimal("1.0000"), result.completeness());
        assertEquals(new BigDecimal("16.00"),
                result.pillars().get(PROFITABILITY).weightedContribution());
    }

    @Test
    void marksIncompleteDataInsteadOfTreatingMissingPillarsAsZero() {
        BusinessHealthScore.Result result = BusinessHealthScore.calculate(Map.of(
                PROFITABILITY, observation("95", "1"),
                LIQUIDITY, observation("90", "1")
        ), new BigDecimal("0.70"));

        assertTrue(result.score().isEmpty());
        assertEquals(INSUFFICIENT_DATA, result.band());
        assertEquals(new BigDecimal("0.4000"), result.completeness());
        assertEquals(BigDecimal.ZERO, result.pillars().get(INVENTORY).completeness());
    }

    private BusinessHealthScore.PillarObservation observation(
            String score, String completeness) {
        return new BusinessHealthScore.PillarObservation(
                new BigDecimal(score), new BigDecimal(completeness));
    }
}

