package com.visionguard.backend.decision;

import com.visionguard.backend.notification.NotificationPolicy;
import com.visionguard.backend.repository.InspectionRepository;
import com.visionguard.backend.service.InspectionException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;

@Service
public class InspectionDecisionService {
    private final JdbcTemplate jdbc;
    private final InspectionRepository inspections;
    private final NotificationPolicy policy;

    public InspectionDecisionService(JdbcTemplate jdbc, InspectionRepository inspections, NotificationPolicy policy) {
        this.jdbc = jdbc;
        this.inspections = inspections;
        this.policy = policy;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void createWaiting(UUID inspectionId, UUID notificationId, int timeoutSeconds, Instant createdAt) {
        jdbc.update("""
                insert into public.inspection_decisions
                (id, inspection_id, notification_id, status, response_timeout_seconds, created_at)
                values (?, ?, ?, 'WAITING_NOTIFICATION', ?, ?)
                """, UUID.randomUUID(), inspectionId, notificationId, timeoutSeconds, Timestamp.from(createdAt));
    }

    @Transactional(readOnly = true)
    public DecisionLookup find(UUID inspectionId) {
        var inspection = inspections.findById(inspectionId).orElseThrow(() -> new InspectionException(
                HttpStatus.NOT_FOUND, "INSPECTION_NOT_FOUND", "La inspección no existe."));
        var decisions = jdbc.query("select * from public.inspection_decisions where inspection_id = ?",
                (rs, row) -> new InspectionDecision(rs.getObject("id", UUID.class), rs.getObject("inspection_id", UUID.class),
                        rs.getObject("notification_id", UUID.class), DecisionStatus.valueOf(rs.getString("status")),
                        rs.getInt("response_timeout_seconds"), instant(rs, "created_at"), instant(rs, "started_at"),
                        instant(rs, "deadline_at"), instant(rs, "decided_at")), inspectionId);
        if (!decisions.isEmpty()) return new DecisionLookup(DecisionLookup.Availability.REGISTERED, decisions.getFirst());
        var availability = policy.requiresAlert(inspection.getPreliminaryStatus(), inspection.getEstimatedSeverity())
                ? DecisionLookup.Availability.NOT_REGISTERED : DecisionLookup.Availability.NOT_REQUIRED;
        return new DecisionLookup(availability, null);
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        var value = rs.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }
}
