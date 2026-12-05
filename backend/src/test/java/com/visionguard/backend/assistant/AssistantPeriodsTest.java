package com.visionguard.backend.assistant;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import static com.visionguard.backend.assistant.AssistantContracts.*;
import static org.assertj.core.api.Assertions.*;

class AssistantPeriodsTest {
    private final AssistantPeriods periods = new AssistantPeriods(Clock.fixed(Instant.parse("2026-12-04T18:00:00Z"), ZoneOffset.UTC));
    @ParameterizedTest @CsvSource({
            "TODAY,2026-12-04T06:00:00Z,2026-12-04T18:00:00Z",
            "YESTERDAY,2026-12-03T06:00:00Z,2026-12-04T06:00:00Z",
            "THIS_WEEK,2026-11-30T06:00:00Z,2026-12-04T18:00:00Z",
            "LAST_WEEK,2026-11-23T06:00:00Z,2026-11-30T06:00:00Z",
            "THIS_MONTH,2026-12-01T06:00:00Z,2026-12-04T18:00:00Z",
            "LAST_MONTH,2026-11-01T06:00:00Z,2026-12-01T06:00:00Z"
    }) void resolvesRelativePeriodsInMexicoCity(Range range, String from, String until) {
        var result = periods.resolve(new Dates(range, null, null, null));
        assertThat(result.from()).isEqualTo(Instant.parse(from));
        assertThat(result.toExclusive()).isEqualTo(Instant.parse(until));
        assertThat(result.timeZone()).isEqualTo("America/Mexico_City");
        assertThat(result.label()).contains("de", "fin excluido");
    }
    @Test void sevenDaysAndCustomDatesAreInclusiveCalendarDatesWithExclusiveEnd() {
        assertThat(periods.resolve(new Dates(Range.LAST_DAYS, 7, null, null)).from()).isEqualTo(Instant.parse("2026-11-28T06:00:00Z"));
        var custom = periods.resolve(new Dates(Range.CUSTOM, null, LocalDate.of(2026,12,1), LocalDate.of(2026,12,2)));
        assertThat(custom.toExclusive()).isEqualTo(Instant.parse("2026-12-03T06:00:00Z"));
    }
    @Test void beforeMidnightUtcStillMeansPreviousLocalDay() {
        var before = new AssistantPeriods(Clock.fixed(Instant.parse("2026-12-04T02:00:00Z"), ZoneOffset.UTC));
        assertThat(before.resolve(new Dates(Range.TODAY, null, null, null)).from()).isEqualTo(Instant.parse("2026-12-03T06:00:00Z"));
    }
    @Test void elapsedMonthComparisonIsCappedAtShorterPreviousMonth() {
        var atMarchEnd = new AssistantPeriods(Clock.fixed(Instant.parse("2026-03-31T18:00:00Z"), ZoneOffset.UTC));
        var dates = new Dates(Range.THIS_MONTH, null, null, null);
        var previous = atMarchEnd.previous(atMarchEnd.resolve(dates), dates);
        assertThat(previous.from()).isEqualTo(Instant.parse("2026-02-01T06:00:00Z"));
        assertThat(previous.toExclusive()).isEqualTo(Instant.parse("2026-03-01T06:00:00Z"));
    }
}
