package com.visionguard.backend.decision;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.Timestamp;
import java.time.Instant;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class DecisionDatabaseClockTest {
    @Test void requestsActualPostgresTimeOnEveryReadRatherThanTransactionStart() {
        var jdbc = mock(JdbcTemplate.class);
        var before = Instant.parse("2026-12-04T18:00:59Z");
        var after = before.plusSeconds(1);
        when(jdbc.queryForObject("select clock_timestamp()", Timestamp.class)).thenReturn(Timestamp.from(before), Timestamp.from(after));
        var clock = new DecisionDatabaseClock(jdbc);
        assertThat(clock.now()).isEqualTo(before);
        assertThat(clock.now()).isEqualTo(after);
        verify(jdbc, times(2)).queryForObject("select clock_timestamp()", Timestamp.class);
        verifyNoMoreInteractions(jdbc);
    }

    @Test void processingDefaultsAndLimitsAreValidated() {
        assertThat(new DecisionProcessingProperties(1000, 100).batchSize()).isEqualTo(100);
        assertThatThrownBy(() -> new DecisionProcessingProperties(0, 100)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new DecisionProcessingProperties(1000, 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new DecisionProcessingProperties(1000, 1001)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test void recoveryFailureDoesNotPreventExpirationOfOtherPendingCycles() {
        var decisions = mock(InspectionDecisionService.class);
        when(decisions.recoverSent(100)).thenThrow(new RuntimeException("private provider details"));
        new DecisionScheduler(decisions, new DecisionProcessingProperties(1000, 100)).process();
        verify(decisions).expirePending(100);
    }
}
