package com.visionguard.backend.decision;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.sql.Timestamp;
import java.time.Instant;

@Component
public class DecisionDatabaseClock {
    private final JdbcTemplate jdbc;

    public DecisionDatabaseClock(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    /** CURRENT_TIMESTAMP representa el inicio de la transacción en PostgreSQL. */
    public Instant now() {
        return jdbc.queryForObject("select clock_timestamp()", Timestamp.class).toInstant();
    }
}
