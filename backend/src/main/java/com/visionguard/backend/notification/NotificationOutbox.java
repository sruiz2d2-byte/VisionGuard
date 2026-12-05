package com.visionguard.backend.notification;

import com.visionguard.backend.entity.InspectionEntity;
import com.visionguard.backend.decision.InspectionDecisionService;
import com.visionguard.backend.settings.AlertSettingsService;
import com.visionguard.backend.repository.InspectionRepository;
import com.visionguard.backend.service.InspectionException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;

@Service
public class NotificationOutbox {
    private static final Logger LOG = LoggerFactory.getLogger(NotificationOutbox.class);
    private final JdbcTemplate jdbc;
    private final AlertProperties settings;
    private final NotificationPolicy policy;
    private final InspectionRepository inspections;
    private final Clock clock;
    private final AlertSettingsService alertSettings;
    private final InspectionDecisionService decisions;

    public NotificationOutbox(JdbcTemplate jdbc, AlertProperties settings, NotificationPolicy policy,
                              InspectionRepository inspections, Clock clock, AlertSettingsService alertSettings,
                              InspectionDecisionService decisions) {
        this.jdbc = jdbc;
        this.settings = settings;
        this.policy = policy;
        this.inspections = inspections;
        this.clock = clock;
        this.alertSettings = alertSettings;
        this.decisions = decisions;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void enqueue(InspectionEntity inspection) {
        if (!settings.enabled() || !policy.requiresAlert(inspection.getPreliminaryStatus(), inspection.getEstimatedSeverity())) return;
        var configured = alertSettings.forNewInspection();
        var notificationId = UUID.randomUUID();
        var now = clock.instant();
        jdbc.update("""
                insert into public.inspection_notifications
                (id, inspection_id, recipient, status, created_at, attempts)
                values (?, ?, ?, 'PENDING', ?, 0)
                """, notificationId, inspection.getId(), configured.recipient(), timestamp(now));
        decisions.createWaiting(inspection.getId(), notificationId, configured.responseTimeoutSeconds(), now);
    }

    /** CAS de base de datos: solo el proceso que cambia la fila puede procesarla. */
    @Transactional
    public NotificationClaim claimNext() {
        var now = clock.instant();
        var candidates = jdbc.queryForList("""
                select id from public.inspection_notifications
                where status = 'PENDING' or (status = 'FAILED' and next_attempt_at <= ?)
                order by created_at, id limit ?
                """, UUID.class, timestamp(now), settings.batchSize());
        for (var id : candidates) {
            var token = UUID.randomUUID();
            int changed = jdbc.update("""
                    update public.inspection_notifications
                    set status = 'SENDING', claim_token = ?, last_attempt_at = ?, attempts = attempts + 1,
                        next_attempt_at = null, error_code = null
                    where id = ? and (status = 'PENDING' or (status = 'FAILED' and next_attempt_at <= ?))
                    """, token, timestamp(now), id, timestamp(now));
            if (changed == 1) {
                return jdbc.queryForObject("""
                        select id, inspection_id, recipient, claim_token, attempts
                        from public.inspection_notifications where id = ?
                        """, (rs, row) -> new NotificationClaim(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class),
                        rs.getString(3), rs.getObject(4, UUID.class), rs.getInt(5)), id);
            }
        }
        return null;
    }

    /** Renueva la reserva antes de SMTP y rechaza trabajadores que perdieron su token. */
    @Transactional
    public boolean authorizeSend(NotificationClaim claim) {
        return jdbc.update("""
                update public.inspection_notifications set last_attempt_at = ?
                where id = ? and status = 'SENDING' and claim_token = ?
                """, timestamp(clock.instant()), claim.id(), claim.token()) == 1;
    }

    @Transactional
    public void sent(NotificationClaim claim) {
        if (finish(claim, NotificationStatus.SENT, null, false) == 1) {
            decisions.activateForSent(claim.id());
        }
    }

    @Transactional
    public void failed(NotificationClaim claim, Failure failure) {
        finish(claim, failure.uncertain ? NotificationStatus.UNCERTAIN : NotificationStatus.FAILED,
                failure.name(), failure.retryable);
    }

    private int finish(NotificationClaim claim, NotificationStatus status, String error, boolean retryable) {
        var now = clock.instant();
        Instant retry = retryable && claim.attempts() < settings.maxAttempts()
                ? now.plusSeconds(settings.retryDelaySeconds() * claim.attempts()) : null;
        int changed = jdbc.update("""
                update public.inspection_notifications
                set status = ?, sent_at = ?, next_attempt_at = ?, error_code = ?, claim_token = null
                where id = ? and status = 'SENDING' and claim_token = ?
                """, status.name(), status == NotificationStatus.SENT ? timestamp(now) : null,
                timestamp(retry), error, claim.id(), claim.token());
        LOG.info("NOTIFICATION_RESULT id={} status={} errorCode={} recorded={}", claim.id(), status, error, changed == 1);
        return changed;
    }

    /** Nunca devuelve SENDING a la cola: el servidor podría haber aceptado el correo antes del reinicio. */
    @Transactional
    public int recoverInterrupted() {
        int recovered = jdbc.update("""
                update public.inspection_notifications
                set status = 'UNCERTAIN', error_code = 'INTERRUPTED', next_attempt_at = null, claim_token = null
                where status = 'SENDING' and last_attempt_at < ?
                """, timestamp(clock.instant().minusSeconds(settings.leaseSeconds())));
        if (recovered > 0) LOG.warn("NOTIFICATIONS_INTERRUPTED count={}", recovered);
        return recovered;
    }

    @Transactional(readOnly = true)
    public NotificationView status(UUID inspectionId) {
        if (!inspections.existsById(inspectionId)) {
            throw new InspectionException(HttpStatus.NOT_FOUND, "INSPECTION_NOT_FOUND", "La inspección no existe.");
        }
        // El backend desactivado también funciona antes de ejecutar la migración manual.
        if (!settings.enabled() && !tableExists()) return new NotificationView(NotificationStatus.NONE, null);
        var result = jdbc.query("select status, sent_at from public.inspection_notifications where inspection_id = ?",
                (rs, row) -> new NotificationView(NotificationStatus.valueOf(rs.getString(1)),
                        rs.getTimestamp(2) == null ? null : rs.getTimestamp(2).toInstant()), inspectionId);
        return result.isEmpty() ? new NotificationView(NotificationStatus.NONE, null) : result.getFirst();
    }

    private boolean tableExists() {
        return Boolean.TRUE.equals(jdbc.execute((ConnectionCallback<Boolean>) connection -> {
            try (var tables = connection.getMetaData().getTables(null, "public", "inspection_notifications", new String[]{"TABLE"})) {
                return tables.next();
            }
        }));
    }

    private static Timestamp timestamp(Instant instant) { return instant == null ? null : Timestamp.from(instant); }

    // Códigos cerrados: nunca se guardan mensajes SMTP, credenciales, cuerpos HTTP o trazas.
    public enum Failure {
        PDF_TEMPORARY(true, false), PDF_FAILED(false, false), MESSAGE_FAILED(false, false),
        SMTP_CONNECT_FAILED(true, false), SMTP_AUTH_FAILED(false, false), SMTP_UNCERTAIN(false, true);
        final boolean retryable;
        final boolean uncertain;
        Failure(boolean retryable, boolean uncertain) { this.retryable = retryable; this.uncertain = uncertain; }
    }
}
