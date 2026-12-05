package com.visionguard.backend.notification;

import com.visionguard.backend.controller.InspectionDecisionController;
import com.visionguard.backend.controller.InspectionExceptionHandler;
import com.visionguard.backend.decision.*;
import com.visionguard.backend.dto.AnalysisResult;
import com.visionguard.backend.dto.AnalysisResult.PreliminaryStatus;
import com.visionguard.backend.dto.AnalysisResult.Severity;
import com.visionguard.backend.dto.InspectionReport;
import com.visionguard.backend.entity.InspectionEntity;
import com.visionguard.backend.repository.InspectionRepository;
import com.visionguard.backend.service.InspectionPersistenceService;
import com.visionguard.backend.service.InspectionReportService;
import com.visionguard.backend.settings.AlertSettingsService;
import com.visionguard.backend.settings.AlertSettingsUpdate;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Pruebas locales H2; no sustituyen la verificación de bloqueo/MVCC en PostgreSQL. */
@SpringJUnitConfig(NotificationOutboxTest.LocalConfiguration.class)
@TestPropertySource(properties = "visionguard.alerts.enabled=true")
class DecisionTransitionsTest {
    private static final Instant NOW = Instant.parse("2026-12-04T18:00:00Z");
    @Autowired InspectionPersistenceService persistence;
    @Autowired InspectionRepository inspections;
    @Autowired NotificationOutbox outbox;
    @Autowired NotificationWorker worker;
    @Autowired InspectionDecisionService decisions;
    @Autowired AlertSettingsService settings;
    @Autowired InspectionReportService reports;
    @Autowired JavaMailSender sender;
    @Autowired JdbcTemplate jdbc;
    @Autowired Clock clock;
    @Autowired PlatformTransactionManager transactions;
    private MockMvc mvc;

    @BeforeEach void setUp() {
        jdbc.update("delete from public.inspection_decisions");
        jdbc.update("delete from public.inspection_notifications");
        jdbc.update("delete from public.alert_settings");
        jdbc.update("delete from public.defects");
        jdbc.update("delete from public.inspections");
        reset(clock, sender, reports);
        when(clock.instant()).thenReturn(NOW);
        when(reports.generate(any())).thenReturn(new InspectionReport(new byte[]{1}, "safe.pdf"));
        when(sender.createMimeMessage()).thenAnswer(call -> new MimeMessage((Session) null));
        mvc = MockMvcBuilders.standaloneSetup(new InspectionDecisionController(decisions))
                .setControllerAdvice(new InspectionExceptionHandler()).build();
    }

    @Test void acceptedSmtpStartsCapturedDeadlineOnceAndHonorsClaimToken() {
        settings.update(new AlertSettingsUpdate("one@visionguard.test", BigDecimal.valueOf(300)));
        var id = save();
        var claim = outbox.claimNext();
        settings.update(new AlertSettingsUpdate("two@visionguard.test", BigDecimal.valueOf(60)));
        assertThat(decision(id).status()).isEqualTo(DecisionStatus.WAITING_NOTIFICATION);
        outbox.sent(new NotificationClaim(claim.id(), id, claim.recipient(), UUID.randomUUID(), claim.attempts()));
        assertThat(outbox.status(id).status()).isEqualTo(NotificationStatus.SENDING);
        assertThat(decision(id).startedAt()).isNull();
        when(clock.instant()).thenReturn(NOW.plusSeconds(10));
        outbox.sent(claim);
        var snapshot = decision(id);
        assertThat(snapshot.status()).isEqualTo(DecisionStatus.PENDING);
        assertThat(snapshot.startedAt()).isEqualTo(outbox.status(id).sentAt()).isEqualTo(NOW.plusSeconds(10));
        assertThat(snapshot.deadlineAt()).isEqualTo(NOW.plusSeconds(310));
        when(clock.instant()).thenReturn(NOW.plusSeconds(20));
        outbox.sent(claim);
        assertThat(decision(id)).isEqualTo(snapshot);
        verifyNoInteractions(reports, sender);
    }

    @Test void activationFailureRollsBackSentAndTimestampWithTheDecision() {
        var id = save();
        var claim = outbox.claimNext();
        jdbc.execute("alter table public.inspection_decisions add constraint reject_pending_test check (status <> 'PENDING')");
        try {
            assertThatThrownBy(() -> outbox.sent(claim)).isInstanceOf(RuntimeException.class);
            assertThat(outbox.status(id)).isEqualTo(new NotificationView(NotificationStatus.SENDING, null));
            assertThat(decision(id).status()).isEqualTo(DecisionStatus.WAITING_NOTIFICATION);
            assertThat(decision(id).startedAt()).isNull();
            assertThat(jdbc.queryForObject("select claim_token from public.inspection_notifications", UUID.class)).isEqualTo(claim.token());
        } finally {
            jdbc.execute("alter table public.inspection_decisions drop constraint reject_pending_test");
        }
    }

    @ParameterizedTest @ValueSource(strings = {"PENDING", "SENDING", "FAILED", "UNCERTAIN"})
    void unsentNotificationsDoNotStartTimers(String state) {
        var id = save();
        if (!state.equals("PENDING")) {
            var claim = outbox.claimNext();
            if (state.equals("FAILED")) outbox.failed(claim, NotificationOutbox.Failure.SMTP_AUTH_FAILED);
            if (state.equals("UNCERTAIN")) outbox.failed(claim, NotificationOutbox.Failure.SMTP_UNCERTAIN);
        }
        when(clock.instant()).thenReturn(NOW.plusSeconds(1000));
        assertThat(decisions.recoverSent(100)).isZero();
        assertThat(decisions.expirePending(100)).isZero();
        assertThat(decision(id).status()).isEqualTo(DecisionStatus.WAITING_NOTIFICATION);
        assertThat(decision(id).deadlineAt()).isNull();
    }

    @ParameterizedTest @ValueSource(strings = {"ACCEPTED", "REJECTED"})
    void manualDecisionBeforeDeadlineUsesDatabaseTimeAndIsTerminal(String status) throws Exception {
        var id = pending();
        when(clock.instant()).thenReturn(NOW.plusSeconds(59));
        mvc.perform(post("/api/inspections/{id}/decision", id).contentType(MediaType.APPLICATION_JSON)
                .content("{\"status\":\"" + status + "\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.decision.status").value(status))
                .andExpect(jsonPath("$.decision.decidedAt").value(NOW.plusSeconds(59).toString()))
                .andExpect(jsonPath("$.serverNow").value(NOW.plusSeconds(59).toString()));
        var snapshot = decision(id);
        when(clock.instant()).thenReturn(NOW.plusSeconds(600));
        assertThat(decisions.decide(id, status.equals("ACCEPTED") ? "REJECTED" : "ACCEPTED").conflict()).isTrue();
        assertThat(decisions.expirePending(100)).isZero();
        assertThat(decision(id)).isEqualTo(snapshot);
        assertThat(inspections.findById(id).orElseThrow().getPreliminaryStatus()).isEqualTo(PreliminaryStatus.NOT_EVALUABLE);
        verifyNoInteractions(reports, sender);
    }

    @ParameterizedTest @ValueSource(ints = {60, 61, 1000})
    void manualAtOrAfterDeadlineCommitsAutoRejectionBeforeReturningConflict(int seconds) throws Exception {
        var id = pending();
        when(clock.instant()).thenReturn(NOW.plusSeconds(seconds));
        mvc.perform(post("/api/inspections/{id}/decision", id).contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"ACCEPTED\"}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("DECISION_CONFLICT"))
                .andExpect(jsonPath("$.current.decision.status").value("AUTO_REJECTED"))
                .andExpect(jsonPath("$.current.decision.deadlineAt").value(NOW.plusSeconds(60).toString()));
        assertThat(decision(id).status()).isEqualTo(DecisionStatus.AUTO_REJECTED);
        assertThat(decision(id).decidedAt()).isEqualTo(NOW.plusSeconds(seconds));
    }

    @Test void waitingMissingAndNonexistentCyclesHaveExplicitResponses() throws Exception {
        var waiting = save();
        assertThat(decisions.decide(waiting, "REJECTED").conflict()).isTrue();
        assertThat(decision(waiting).status()).isEqualTo(DecisionStatus.WAITING_NOTIFICATION);
        var historical = inspections.saveAndFlush(new InspectionEntity("HISTORICAL", NOW, PreliminaryStatus.NOT_EVALUABLE,
                Severity.UNKNOWN, "Original", List.of(), null, null)).getId();
        mvc.perform(post("/api/inspections/{id}/decision", historical).contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"REJECTED\"}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.current.availability").value("NOT_REGISTERED"));
        mvc.perform(post("/api/inspections/{id}/decision", UUID.randomUUID()).contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"ACCEPTED\"}"))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("INSPECTION_NOT_FOUND"));
        mvc.perform(post("/api/inspections/invalid/decision").contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"ACCEPTED\"}"))
                .andExpect(status().isBadRequest());
    }

    @ParameterizedTest @ValueSource(strings = {"AUTO_REJECTED", "PENDING", "WAITING_NOTIFICATION", "accepted", "", "UNKNOWN"})
    void rejectsUnsupportedManualStatus(String requested) throws Exception {
        var id = pending();
        mvc.perform(post("/api/inspections/{id}/decision", id).contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"" + requested + "\"}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_DECISION_STATUS"));
        assertThat(decision(id).status()).isEqualTo(DecisionStatus.PENDING);
    }

    @Test void getAddsServerTimeWithoutCreatingOrMaterializingDecisions() throws Exception {
        var id = pending();
        when(clock.instant()).thenReturn(NOW.plusSeconds(100));
        mvc.perform(get("/api/inspections/{id}/decision", id)).andExpect(status().isOk())
                .andExpect(jsonPath("$.serverNow").value(NOW.plusSeconds(100).toString()))
                .andExpect(jsonPath("$.decision.status").value("PENDING"))
                .andExpect(jsonPath("$.decision.responseTimeoutSeconds").value(60));
        assertThat(decision(id).decidedAt()).isNull();
    }

    @Test void schedulerRecoversSentCyclesFrom8AUsingOriginalTimestampAndExpiresAfterRestart() {
        var id = save();
        // Reproduce una confirmación de 8A sin activar el ciclo, solo en H2.
        jdbc.update("update public.inspection_notifications set status = 'SENT', sent_at = ? where inspection_id = ?", Timestamp.from(NOW.plusSeconds(5)), id);
        when(clock.instant()).thenReturn(NOW.plusSeconds(50));
        assertThat(decisions.recoverSent(100)).isEqualTo(1);
        assertThat(decision(id).startedAt()).isEqualTo(NOW.plusSeconds(5));
        assertThat(decision(id).deadlineAt()).isEqualTo(NOW.plusSeconds(65));
        assertThat(decisions.recoverSent(100)).isZero();
        when(clock.instant()).thenReturn(NOW.plusSeconds(1000));
        var restarted = new DecisionScheduler(decisions, new DecisionProcessingProperties(1000, 100));
        restarted.process();
        assertThat(decision(id).status()).isEqualTo(DecisionStatus.AUTO_REJECTED);
        assertThat(decision(id).decidedAt()).isEqualTo(NOW.plusSeconds(1000));
        assertThat(decision(id).deadlineAt()).isEqualTo(NOW.plusSeconds(65));
        assertThat(decisions.decide(id, "ACCEPTED").conflict()).isTrue();
        restarted.process();
        assertThat(decision(id).decidedAt()).isEqualTo(NOW.plusSeconds(1000));
        verifyNoInteractions(reports, sender);
    }

    @Test void schedulerRemainsActiveWithoutEmailAndUsesSeparateExecutor() {
        var id = pending();
        when(clock.instant()).thenReturn(NOW.plusSeconds(60));
        new ApplicationContextRunner().withUserConfiguration(AlertConfiguration.class,
                DecisionSchedulingConfiguration.class, DecisionScheduler.class)
                .withBean(InspectionDecisionService.class, () -> decisions)
                .withPropertyValues("visionguard.alerts.enabled=false", "visionguard.decisions.poll-delay-ms=86400000")
                .run(context -> {
                    assertThat(context).hasNotFailed().hasBean("decisionTaskScheduler").doesNotHaveBean("notificationTaskScheduler")
                            .doesNotHaveBean(JavaMailSender.class);
                    context.getBean(DecisionScheduler.class).process();
                });
        assertThat(decision(id).status()).isEqualTo(DecisionStatus.AUTO_REJECTED);
        verifyNoInteractions(reports, sender);
    }

    @Test void twoManualRequestsOnlyOneCanWin() throws Exception {
        var id = pending();
        var start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var accepted = executor.submit(() -> { await(start); return decisions.decide(id, "ACCEPTED"); });
            var rejected = executor.submit(() -> { await(start); return decisions.decide(id, "REJECTED"); });
            start.countDown();
            assertThat(List.of(accepted.get(10, TimeUnit.SECONDS).conflict(), rejected.get(10, TimeUnit.SECONDS).conflict()))
                    .containsExactlyInAnyOrder(true, false);
        }
        assertThat(decision(id).status()).isIn(DecisionStatus.ACCEPTED, DecisionStatus.REJECTED);
    }

    @Test void manualAndTwoExpirationWorkersCannotOverwriteEachOther() throws Exception {
        var id = pending();
        when(clock.instant()).thenReturn(NOW.plusSeconds(60));
        var start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(3)) {
            var manual = executor.submit(() -> { await(start); return decisions.decide(id, "ACCEPTED"); });
            var first = executor.submit(() -> { await(start); return decisions.expirePending(100); });
            var second = executor.submit(() -> { await(start); return decisions.expirePending(100); });
            start.countDown();
            assertThat(manual.get(10, TimeUnit.SECONDS).conflict()).isTrue();
            assertThat(first.get(10, TimeUnit.SECONDS) + second.get(10, TimeUnit.SECONDS)).isBetween(0, 1);
        }
        assertThat(decision(id).status()).isEqualTo(DecisionStatus.AUTO_REJECTED);
        assertThat(decision(id).decidedAt()).isEqualTo(NOW.plusSeconds(60));
    }

    @Test void manualSamplesTimeAfterWaitingForTheRowLock() throws Exception {
        var id = pending();
        var effectiveTime = new AtomicReference<>(NOW.plusSeconds(59));
        var attempted = new CountDownLatch(1);
        var clockRead = new CountDownLatch(1);
        when(clock.instant()).thenAnswer(call -> {
            if (Thread.currentThread().getName().equals("decision-lock-test")) clockRead.countDown();
            return effectiveTime.get();
        });
        try (var executor = Executors.newSingleThreadExecutor(runnable -> new Thread(runnable, "decision-lock-test"))) {
            var result = new AtomicReference<Future<DecisionActionResult>>();
            new TransactionTemplate(transactions).executeWithoutResult(tx -> {
                jdbc.queryForObject("select id from public.inspection_decisions where inspection_id = ? for update", UUID.class, id);
                result.set(executor.submit(() -> { attempted.countDown(); return decisions.decide(id, "ACCEPTED"); }));
                await(attempted);
                try { assertThat(clockRead.await(100, TimeUnit.MILLISECONDS)).isFalse(); }
                catch (InterruptedException ex) { throw new AssertionError(ex); }
                effectiveTime.set(NOW.plusSeconds(60));
            });
            assertThat(result.get().get(10, TimeUnit.SECONDS).current().decision().status()).isEqualTo(DecisionStatus.AUTO_REJECTED);
            assertThat(clockRead.getCount()).isZero();
        }
    }

    @Test void databaseRejectsManualDecisionAtExactDeadline() {
        var id = pending();
        assertThatThrownBy(() -> jdbc.update("update public.inspection_decisions set status = 'ACCEPTED', decided_at = deadline_at where inspection_id = ?", id))
                .isInstanceOf(RuntimeException.class);
        assertThat(decision(id).status()).isEqualTo(DecisionStatus.PENDING);
    }

    private UUID save() {
        return persistence.save("CAJA-8B", NOW, new AnalysisResult(PreliminaryStatus.NOT_EVALUABLE, List.of(), Severity.UNKNOWN,
                "Resultado original", List.of("Revisión humana")), "original-model", null);
    }
    private UUID pending() {
        var id = save();
        outbox.sent(outbox.claimNext());
        return id;
    }
    private InspectionDecision decision(UUID id) { return decisions.find(id).decision(); }
    private static void await(CountDownLatch latch) {
        try { if (!latch.await(10, TimeUnit.SECONDS)) throw new AssertionError("Timeout"); }
        catch (InterruptedException ex) { Thread.currentThread().interrupt(); throw new AssertionError(ex); }
    }
}
