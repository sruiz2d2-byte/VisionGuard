package com.visionguard.backend.decision;

import com.visionguard.backend.notification.NotificationPolicy;
import com.visionguard.backend.repository.InspectionRepository;
import com.visionguard.backend.service.InspectionException;
import org.springframework.http.HttpStatus;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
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
    private final DecisionDatabaseClock clock;

    public InspectionDecisionService(JdbcTemplate jdbc, InspectionRepository inspections, NotificationPolicy policy,
                                     DecisionDatabaseClock clock) {
        this.jdbc = jdbc;
        this.inspections = inspections;
        this.policy = policy;
        this.clock = clock;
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
        var decisions = jdbc.query("select * from public.inspection_decisions where inspection_id = ?", mapper(), inspectionId);
        if (!decisions.isEmpty()) return new DecisionLookup(DecisionLookup.Availability.REGISTERED, decisions.getFirst(), clock.now());
        var availability = policy.requiresAlert(inspection.getPreliminaryStatus(), inspection.getEstimatedSeverity())
                ? DecisionLookup.Availability.NOT_REGISTERED : DecisionLookup.Availability.NOT_REQUIRED;
        return new DecisionLookup(availability, null, clock.now());
    }

    @Transactional(readOnly = true)
    public Integer notificationTimeout(UUID notificationId) {
        var result = jdbc.queryForList("select response_timeout_seconds from public.inspection_decisions where notification_id = ?",
                Integer.class, notificationId);
        return result.isEmpty() ? null : result.getFirst();
    }

    /** Comparte la transacción del UPDATE del outbox protegido por token. */
    @Transactional(propagation = Propagation.MANDATORY)
    public int activateForSent(UUID notificationId) {
        var accepted = jdbc.query("select sent_at from public.inspection_notifications where id = ? and status = 'SENT'",
                (rs, row) -> rs.getTimestamp(1).toInstant(), notificationId);
        if (accepted.isEmpty()) return 0;
        var sentAt = Timestamp.from(accepted.getFirst());
        return jdbc.update("""
                update public.inspection_decisions set status = 'PENDING', started_at = ?,
                    deadline_at = cast(? as timestamp with time zone) + response_timeout_seconds * INTERVAL '1' SECOND
                where notification_id = ? and status = 'WAITING_NOTIFICATION'
                """, sentAt, sentAt, notificationId);
    }

    @Transactional
    public DecisionActionResult decide(UUID inspectionId, String requestedStatus) {
        if (!"ACCEPTED".equals(requestedStatus) && !"REJECTED".equals(requestedStatus)) {
            throw new InspectionException(HttpStatus.BAD_REQUEST, "INVALID_DECISION_STATUS", "La decisión manual debe ser ACCEPTED o REJECTED.");
        }
        if (!inspections.existsById(inspectionId)) {
            throw new InspectionException(HttpStatus.NOT_FOUND, "INSPECTION_NOT_FOUND", "La inspección no existe.");
        }
        var result = jdbc.query("select * from public.inspection_decisions where inspection_id = ? for update", mapper(), inspectionId);
        // El reloj se consulta después de adquirir la fila, nunca al iniciar la transacción.
        var now = clock.now();
        if (result.isEmpty()) return new DecisionActionResult(true, find(inspectionId));
        var decision = result.getFirst();
        if (decision.status() != DecisionStatus.PENDING) {
            return new DecisionActionResult(true, new DecisionLookup(DecisionLookup.Availability.REGISTERED, decision, now));
        }
        boolean expired = !now.isBefore(decision.deadlineAt());
        var status = expired ? DecisionStatus.AUTO_REJECTED : DecisionStatus.valueOf(requestedStatus);
        int changed = jdbc.update("update public.inspection_decisions set status = ?, decided_at = ? where id = ? and status = 'PENDING'",
                status.name(), Timestamp.from(now), decision.id());
        if (changed != 1) throw new DataAccessResourceFailureException("DECISION_UPDATE_FAILED");
        var updated = new InspectionDecision(decision.id(), decision.inspectionId(), decision.notificationId(), status,
                decision.responseTimeoutSeconds(), decision.createdAt(), decision.startedAt(), decision.deadlineAt(), now);
        return new DecisionActionResult(expired, new DecisionLookup(DecisionLookup.Availability.REGISTERED, updated, now));
    }

    /** Solo recupera ciclos ya existentes de 8A; no crea decisiones ni reenvía correo. */
    @Transactional
    public int recoverSent(int batchSize) {
        var waiting = jdbc.queryForList("""
                select notification_id from public.inspection_decisions d
                where status = 'WAITING_NOTIFICATION' and exists (
                    select 1 from public.inspection_notifications n where n.id = d.notification_id and n.status = 'SENT')
                order by created_at, id limit ? for update skip locked
                """, UUID.class, batchSize);
        int changed = 0;
        for (var notificationId : waiting) changed += activateForSent(notificationId);
        return changed;
    }

    @Transactional
    public int expirePending(int batchSize) {
        var candidates = jdbc.query("""
                select * from public.inspection_decisions where status = 'PENDING' and deadline_at <= ?
                order by deadline_at, id limit ? for update skip locked
                """, mapper(), Timestamp.from(clock.now()), batchSize);
        int changed = 0;
        for (var decision : candidates) {
            var now = clock.now();
            changed += jdbc.update("""
                    update public.inspection_decisions set status = 'AUTO_REJECTED', decided_at = ?
                    where id = ? and status = 'PENDING' and deadline_at <= ?
                    """, Timestamp.from(now), decision.id(), Timestamp.from(now));
        }
        return changed;
    }

    private static RowMapper<InspectionDecision> mapper() {
        return (rs, row) -> new InspectionDecision(rs.getObject("id", UUID.class), rs.getObject("inspection_id", UUID.class),
                rs.getObject("notification_id", UUID.class), DecisionStatus.valueOf(rs.getString("status")),
                rs.getInt("response_timeout_seconds"), instant(rs, "created_at"), instant(rs, "started_at"),
                instant(rs, "deadline_at"), instant(rs, "decided_at"));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        var value = rs.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }
}
