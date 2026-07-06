package com.businessflow.insights.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

public final class BusinessHealthScore {
    private static final BigDecimal ONE_HUNDRED = new BigDecimal("100");

    private BusinessHealthScore() {}

    public static Result calculate(
            Map<Pillar, PillarObservation> observations,
            BigDecimal minimumCompleteness) {
        Objects.requireNonNull(observations, "observations are required");
        requireRange(minimumCompleteness, BigDecimal.ZERO, BigDecimal.ONE, "minimumCompleteness");

        EnumMap<Pillar, PillarResult> pillarResults = new EnumMap<>(Pillar.class);
        BigDecimal availableWeight = BigDecimal.ZERO;
        BigDecimal weightedScore = BigDecimal.ZERO;

        for (Pillar pillar : Pillar.values()) {
            PillarObservation observation = observations.get(pillar);
            if (observation == null) {
                pillarResults.put(pillar, new PillarResult(null, BigDecimal.ZERO, BigDecimal.ZERO));
                continue;
            }

            BigDecimal evidenceWeight = pillar.weight()
                    .multiply(observation.completeness())
                    .setScale(6, RoundingMode.HALF_UP);
            BigDecimal contribution = observation.score()
                    .multiply(evidenceWeight)
                    .divide(ONE_HUNDRED, 6, RoundingMode.HALF_UP);
            availableWeight = availableWeight.add(evidenceWeight);
            weightedScore = weightedScore.add(contribution);
            pillarResults.put(pillar, new PillarResult(
                    observation.score(),
                    observation.completeness(),
                    contribution.setScale(2, RoundingMode.HALF_UP)));
        }

        BigDecimal completeness = availableWeight
                .divide(ONE_HUNDRED, 4, RoundingMode.HALF_UP);
        if (completeness.compareTo(minimumCompleteness) < 0) {
            return new Result(Optional.empty(), Band.INSUFFICIENT_DATA, completeness, pillarResults);
        }

        BigDecimal total = weightedScore
                .multiply(ONE_HUNDRED)
                .divide(availableWeight, 2, RoundingMode.HALF_UP);
        return new Result(Optional.of(total), Band.from(total), completeness, pillarResults);
    }

    public enum Pillar {
        PROFITABILITY("20"),
        LIQUIDITY("20"),
        TAX_READINESS("15"),
        RECEIVABLES("15"),
        PAYABLES("10"),
        INVENTORY("20");

        private final BigDecimal weight;

        Pillar(String weight) {
            this.weight = new BigDecimal(weight);
        }

        public BigDecimal weight() {
            return weight;
        }
    }

    public enum Band {
        EXCELLENT,
        GOOD,
        WARNING,
        CRITICAL,
        INSUFFICIENT_DATA;

        static Band from(BigDecimal score) {
            if (score.compareTo(new BigDecimal("85")) >= 0) {
                return EXCELLENT;
            }
            if (score.compareTo(new BigDecimal("70")) >= 0) {
                return GOOD;
            }
            if (score.compareTo(new BigDecimal("50")) >= 0) {
                return WARNING;
            }
            return CRITICAL;
        }
    }

    public record PillarObservation(BigDecimal score, BigDecimal completeness) {
        public PillarObservation {
            requireRange(score, BigDecimal.ZERO, ONE_HUNDRED, "score");
            requireRange(completeness, BigDecimal.ZERO, BigDecimal.ONE, "completeness");
        }
    }

    public record PillarResult(
            BigDecimal score,
            BigDecimal completeness,
            BigDecimal weightedContribution) {}

    public record Result(
            Optional<BigDecimal> score,
            Band band,
            BigDecimal completeness,
            Map<Pillar, PillarResult> pillars) {
        public Result {
            score = Objects.requireNonNull(score);
            band = Objects.requireNonNull(band);
            completeness = Objects.requireNonNull(completeness);
            pillars = Map.copyOf(pillars);
        }
    }

    private static void requireRange(
            BigDecimal value, BigDecimal minimum, BigDecimal maximum, String field) {
        Objects.requireNonNull(value, field + " is required");
        if (value.compareTo(minimum) < 0 || value.compareTo(maximum) > 0) {
            throw new IllegalArgumentException(
                    field + " must be between " + minimum + " and " + maximum);
        }
    }
}

