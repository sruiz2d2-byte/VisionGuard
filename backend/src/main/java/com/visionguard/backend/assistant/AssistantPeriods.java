package com.visionguard.backend.assistant;

import org.springframework.stereotype.Component;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.TemporalAdjusters;
import java.util.Locale;
import static com.visionguard.backend.assistant.AssistantContracts.*;

@Component
public class AssistantPeriods {
    public static final ZoneId ZONE = ZoneId.of("America/Mexico_City");
    private static final DateTimeFormatter FORMAT = DateTimeFormatter.ofPattern("d 'de' MMMM yyyy HH:mm", Locale.forLanguageTag("es-MX")).withZone(ZONE);
    private final Clock clock;
    public AssistantPeriods(Clock clock) { this.clock = clock; }
    public Period resolve(Dates dates) {
        Instant now = clock.instant();
        LocalDate today = now.atZone(ZONE).toLocalDate();
        LocalDate start;
        Instant end = now;
        switch (dates.range()) {
            case ALL_TIME: return new Period(null, now, "Todo el historial hasta " + FORMAT.format(now), ZONE.getId());
            case TODAY: start = today; break;
            case YESTERDAY: start = today.minusDays(1); end = midnight(today); break;
            case THIS_WEEK: start = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)); break;
            case LAST_WEEK:
                start = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).minusWeeks(1);
                end = midnight(start.plusWeeks(1)); break;
            case THIS_MONTH: start = today.withDayOfMonth(1); break;
            case LAST_MONTH: start = today.withDayOfMonth(1).minusMonths(1); end = midnight(start.plusMonths(1)); break;
            case LAST_DAYS: start = today.minusDays(dates.days() - 1L); break;
            case CUSTOM: start = dates.from(); end = midnight(dates.to().plusDays(1)); break;
            default: throw AssistantValidation.invalid();
        }
        return period(midnight(start), end);
    }
    public Period previous(Period current, Dates dates) {
        Instant end;
        if (dates.range() == Range.THIS_WEEK) end = current.toExclusive().minus(Duration.ofDays(7));
        else if (dates.range() == Range.THIS_MONTH) {
            var previousStart = current.from().atZone(ZONE).minusMonths(1).toInstant();
            var duration = Duration.between(current.from(), current.toExclusive());
            // Comparable elapsed interval; cap at the actual end of the previous month.
            end = previousStart.plus(duration);
            if (end.isAfter(current.from())) end = current.from();
            return period(previousStart, end);
        } else end = current.from();
        return period(end.minus(Duration.between(current.from(), current.toExclusive())), end);
    }
    private Instant midnight(LocalDate date) { return date.atStartOfDay(ZONE).toInstant(); }
    private Period period(Instant start, Instant end) {
        return new Period(start, end, "Del " + FORMAT.format(start) + " al " + FORMAT.format(end) + " (fin excluido)", ZONE.getId());
    }
}
