package com.visionguard.backend.notification;

import com.visionguard.backend.service.InspectionException;
import com.visionguard.backend.service.InspectionQueryService;
import com.visionguard.backend.service.InspectionReportService;
import com.visionguard.backend.decision.InspectionDecisionService;
import jakarta.mail.internet.MimeMessage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import static com.visionguard.backend.notification.NotificationOutbox.Failure;

@Service
@ConditionalOnProperty(name = "visionguard.alerts.enabled", havingValue = "true")
public class NotificationWorker {
    private static final Logger LOG = LoggerFactory.getLogger(NotificationWorker.class);
    private final NotificationOutbox outbox;
    private final InspectionQueryService queries;
    private final InspectionReportService reports;
    private final NotificationMailService mail;
    private final AlertProperties settings;
    private final InspectionDecisionService decisions;

    public NotificationWorker(NotificationOutbox outbox, InspectionQueryService queries, InspectionReportService reports,
                              NotificationMailService mail, AlertProperties settings, InspectionDecisionService decisions) {
        this.outbox = outbox;
        this.queries = queries;
        this.reports = reports;
        this.mail = mail;
        this.settings = settings;
        this.decisions = decisions;
    }

    @Scheduled(fixedDelayString = "${visionguard.alerts.poll-delay-ms:10000}",
            initialDelayString = "${visionguard.alerts.poll-delay-ms:10000}", scheduler = "notificationTaskScheduler")
    @Transactional(propagation = Propagation.NEVER)
    public void processPending() {
        if (!settings.enabled()) return;
        try {
            outbox.recoverInterrupted();
            for (int i = 0; i < settings.batchSize(); i++) {
                var claim = outbox.claimNext();
                if (claim == null) break;
                process(claim);
            }
        } catch (RuntimeException ex) {
            // Si la BD cae después de SMTP, la reserva expirará a UNCERTAIN; nunca reenviar aquí.
            LOG.error("NOTIFICATION_WORKER_FAILED");
        }
    }

    private void process(NotificationClaim claim) {
        com.visionguard.backend.dto.InspectionReport report;
        try {
            report = reports.generate(claim.inspectionId());
        } catch (RuntimeException ex) {
            boolean temporary = ex instanceof InspectionException error
                    && (error.status().is5xxServerError() || error.status().value() == 429);
            outbox.failed(claim, temporary ? Failure.PDF_TEMPORARY : Failure.PDF_FAILED);
            return;
        }
        MimeMessage message;
        try {
            message = mail.prepare(queries.detail(claim.inspectionId()), report, claim, decisions.notificationTimeout(claim.id()));
        } catch (Exception ex) {
            outbox.failed(claim, Failure.MESSAGE_FAILED);
            return;
        }
        if (!outbox.authorizeSend(claim)) return;
        try {
            mail.send(message);
        } catch (RuntimeException ex) {
            outbox.failed(claim, mail.classifySmtpFailure(ex));
            return;
        }
        // Solo se fija sent_at después de que JavaMailSender confirme aceptación SMTP.
        outbox.sent(claim);
    }
}
