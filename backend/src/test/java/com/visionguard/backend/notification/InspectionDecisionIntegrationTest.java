package com.visionguard.backend.notification;

import com.visionguard.backend.controller.AlertSettingsController;
import com.visionguard.backend.controller.InspectionDecisionController;
import com.visionguard.backend.controller.InspectionExceptionHandler;
import com.visionguard.backend.decision.DecisionLookup;
import com.visionguard.backend.decision.DecisionStatus;
import com.visionguard.backend.decision.InspectionDecisionService;
import com.visionguard.backend.dto.AnalysisResult;
import com.visionguard.backend.dto.AnalysisResult.PreliminaryStatus;
import com.visionguard.backend.dto.AnalysisResult.Severity;
import com.visionguard.backend.dto.DefectDto;
import com.visionguard.backend.dto.InspectionReport;
import com.visionguard.backend.entity.InspectionEntity;
import com.visionguard.backend.repository.InspectionRepository;
import com.visionguard.backend.service.InspectionException;
import com.visionguard.backend.service.InspectionPersistenceService;
import com.visionguard.backend.service.InspectionReportService;
import com.visionguard.backend.settings.AlertSettings;
import com.visionguard.backend.settings.AlertSettingsService;
import com.visionguard.backend.settings.AlertSettingsUpdate;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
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
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.*;
import static org.hamcrest.Matchers.hasSize;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Reutiliza JPA/JDBC reales de las pruebas del outbox; SMTP y PDF están simulados. */
@SpringJUnitConfig(NotificationOutboxTest.LocalConfiguration.class)
@TestPropertySource(properties = "visionguard.alerts.enabled=true")
class InspectionDecisionIntegrationTest {
    private static final Instant NOW = Instant.parse("2026-12-04T18:00:00Z");
    @Autowired InspectionPersistenceService persistence;
    @Autowired InspectionRepository inspections;
    @Autowired NotificationOutbox outbox;
    @Autowired NotificationWorker worker;
    @Autowired AlertSettingsService settings;
    @Autowired InspectionDecisionService decisions;
    @Autowired InspectionReportService reports;
    @Autowired JavaMailSender sender;
    @Autowired Clock clock;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactions;
    private MockMvc mvc;

    @BeforeEach void setUp() {
        jdbc.update("delete from public.inspection_decisions");
        jdbc.update("delete from public.alert_settings");
        jdbc.update("delete from public.inspection_notifications");
        jdbc.update("delete from public.defects");
        jdbc.update("delete from public.inspections");
        reset(reports, sender, clock);
        when(clock.instant()).thenReturn(NOW);
        when(reports.generate(any())).thenReturn(new InspectionReport(new byte[]{1}, "safe.pdf"));
        when(sender.createMimeMessage()).thenAnswer(call -> new MimeMessage((Session) null));
        mvc = MockMvcBuilders.standaloneSetup(new AlertSettingsController(settings), new InspectionDecisionController(decisions))
                .setControllerAdvice(new InspectionExceptionHandler()).build();
    }

    @Test void defaultsComeFromEmailToAndDoNotPersistOrCreateCycles() throws Exception {
        assertThat(settings.current()).isEqualTo(new AlertSettings("reviewer@visionguard.test", 60));
        mvc.perform(get("/api/settings/alerts")).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.recipient").value("reviewer@visionguard.test"))
                .andExpect(jsonPath("$.responseTimeoutSeconds").value(60))
                .andExpect(jsonPath("$.*", hasSize(2))).andExpect(jsonPath("$.smtp").doesNotExist());
        assertThat(count("alert_settings")).isZero();
        assertThat(count("inspection_decisions")).isZero();
        verifyNoInteractions(reports, sender);
    }

    @Test void putPersistsAndUpdatesOneGlobalRowAcrossServiceInstances() throws Exception {
        mvc.perform(put("/api/settings/alerts").contentType(MediaType.APPLICATION_JSON)
                .content("{\"recipient\":\" first@visionguard.test \",\"responseTimeoutSeconds\":300}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.recipient").value("first@visionguard.test"))
                .andExpect(jsonPath("$.responseTimeoutSeconds").value(300)).andExpect(jsonPath("$.*", hasSize(2)));
        var restarted = new AlertSettingsService(jdbc, NotificationTestSupport.settings(Map.of("to", "changed-env@visionguard.test")), clock);
        assertThat(restarted.current()).isEqualTo(new AlertSettings("first@visionguard.test", 300));
        update("second@visionguard.test", 86400);
        assertThat(restarted.current()).isEqualTo(new AlertSettings("second@visionguard.test", 86400));
        assertThat(count("alert_settings")).isEqualTo(1);
        assertThat(jdbc.queryForObject("select updated_at from public.alert_settings", Timestamp.class).toInstant()).isEqualTo(NOW);
    }

    @ParameterizedTest
    @ValueSource(ints = {60, 300, 1800, 3600, 86400, 259200})
    void allAndOnlySupportedTimeoutsCanBeCaptured(int timeout) {
        update("configured@visionguard.test", timeout);
        var id = save(PreliminaryStatus.DEFECTS_DETECTED, Severity.LOW);
        assertThat(decisions.find(id).decision().responseTimeoutSeconds()).isEqualTo(timeout);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "invalid", "one@visionguard.test,two@visionguard.test", "Name <one@visionguard.test>",
            "group:one@visionguard.test;", "one@visionguard.test\r\nBcc:two@visionguard.test"})
    void rejectsInvalidOrMultipleEmailsWithoutReplacingSavedConfiguration(String email) {
        update("valid@visionguard.test", 60);
        assertThatThrownBy(() -> settings.update(new AlertSettingsUpdate(email, BigDecimal.valueOf(300))))
                .isInstanceOfSatisfying(InspectionException.class, ex -> assertThat(ex.code()).isEqualTo("INVALID_ALERT_SETTINGS"));
        assertThat(settings.current()).isEqualTo(new AlertSettings("valid@visionguard.test", 60));
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-60", "61", "600", "60.5", "999999999999999999999999999"})
    void invalidTimeoutDoesNotWriteConfiguration(String timeout) throws Exception {
        mvc.perform(put("/api/settings/alerts").contentType(MediaType.APPLICATION_JSON)
                .content("{\"recipient\":\"valid@visionguard.test\",\"responseTimeoutSeconds\":" + timeout + "}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_ALERT_SETTINGS"));
        assertThat(count("alert_settings")).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"recipient\":null,\"responseTimeoutSeconds\":60}",
            "{\"recipient\":\"valid@visionguard.test\"}", "{\"recipient\":\"valid@visionguard.test\",\"responseTimeoutSeconds\":null}"})
    void missingOrNullFieldsAreRejected(String json) throws Exception {
        mvc.perform(put("/api/settings/alerts").contentType(MediaType.APPLICATION_JSON).content(json))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_ALERT_SETTINGS"));
    }

    @Test void malformedJsonUsesSanitizedErrorContract() throws Exception {
        mvc.perform(put("/api/settings/alerts").contentType(MediaType.APPLICATION_JSON).content("{private-invalid-json"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST_BODY"))
                .andExpect(jsonPath("$.timestamp").exists()).andExpect(jsonPath("$.message").value("El cuerpo JSON falta o tiene un formato no válido."));
    }

    @Test void missingFallbackFailsBeforeWritingAnIncompleteInspectionCycle() {
        var defaults = new AlertSettingsService(jdbc, NotificationTestSupport.settings(Map.of("to", "")), clock);
        assertThat(defaults.current()).isEqualTo(new AlertSettings("", 60));
        assertThatThrownBy(defaults::forNewInspection).isInstanceOfSatisfying(InspectionException.class,
                ex -> assertThat(ex.code()).isEqualTo("ALERT_SETTINGS_NOT_CONFIGURED"));
        update("persisted@visionguard.test", 300);
        assertThat(defaults.forNewInspection()).isEqualTo(new AlertSettings("persisted@visionguard.test", 300));
    }

    @ParameterizedTest
    @CsvSource({"DEFECTS_DETECTED,LOW,1", "DEFECTS_DETECTED,MEDIUM,1", "DEFECTS_DETECTED,HIGH,1",
            "NOT_EVALUABLE,LOW,1", "NOT_EVALUABLE,UNKNOWN,1", "NO_VISIBLE_DEFECTS,UNKNOWN,1", "DEFECTS_DETECTED,UNKNOWN,1",
            "NO_VISIBLE_DEFECTS,NONE,0", "NO_VISIBLE_DEFECTS,LOW,0", "NO_VISIBLE_DEFECTS,MEDIUM,0", "NO_VISIBLE_DEFECTS,HIGH,0"})
    void policyCreatesExactlyOneMatchingNotificationAndDecision(PreliminaryStatus status, Severity severity, int expected) {
        var id = save(status, severity);
        assertThat(count("inspection_notifications")).isEqualTo(expected);
        assertThat(count("inspection_decisions")).isEqualTo(expected);
        var lookup = decisions.find(id);
        if (expected == 1) {
            assertThat(lookup.availability()).isEqualTo(DecisionLookup.Availability.REGISTERED);
            var decision = lookup.decision();
            assertThat(decision.status()).isEqualTo(DecisionStatus.WAITING_NOTIFICATION);
            assertThat(decision.inspectionId()).isEqualTo(id);
            assertThat(decision.responseTimeoutSeconds()).isEqualTo(60);
            assertThat(decision.createdAt()).isEqualTo(NOW);
            assertThat(decision.startedAt()).isNull();
            assertThat(decision.deadlineAt()).isNull();
            assertThat(decision.decidedAt()).isNull();
            assertThat(jdbc.queryForObject("select inspection_id from public.inspection_notifications where id = ?", UUID.class,
                    decision.notificationId())).isEqualTo(id);
        } else {
            assertThat(lookup.availability()).isEqualTo(DecisionLookup.Availability.NOT_REQUIRED);
            assertThat(lookup.decision()).isNull();
        }
        verifyNoInteractions(reports, sender);
    }

    @Test void settingsChangesOnlyAffectNewInspectionsAndSendingStartsCapturedDeadline() throws Exception {
        var first = save(PreliminaryStatus.DEFECTS_DETECTED, Severity.LOW);
        update("configured@visionguard.test", 300);
        var second = save(PreliminaryStatus.NOT_EVALUABLE, Severity.UNKNOWN);
        update("next@visionguard.test", 259200);
        assertThat(recipient(first)).isEqualTo("reviewer@visionguard.test");
        assertThat(recipient(second)).isEqualTo("configured@visionguard.test");
        assertThat(decisions.find(first).decision().responseTimeoutSeconds()).isEqualTo(60);
        assertThat(decisions.find(second).decision().responseTimeoutSeconds()).isEqualTo(300);
        var firstSnapshot = decisions.find(first);
        var secondSnapshot = decisions.find(second);
        worker.processPending();
        assertThat(outbox.status(first).status()).isEqualTo(NotificationStatus.SENT);
        assertThat(outbox.status(second).status()).isEqualTo(NotificationStatus.SENT);
        assertThat(decisions.find(first).decision().status()).isEqualTo(DecisionStatus.PENDING);
        assertThat(decisions.find(first).decision().startedAt()).isEqualTo(NOW);
        assertThat(decisions.find(first).decision().deadlineAt()).isEqualTo(NOW.plusSeconds(firstSnapshot.decision().responseTimeoutSeconds()));
        assertThat(decisions.find(second).decision().status()).isEqualTo(DecisionStatus.PENDING);
        assertThat(decisions.find(second).decision().startedAt()).isEqualTo(NOW);
        assertThat(decisions.find(second).decision().deadlineAt()).isEqualTo(NOW.plusSeconds(secondSnapshot.decision().responseTimeoutSeconds()));
        var messages = ArgumentCaptor.forClass(MimeMessage.class);
        verify(sender, times(2)).send(messages.capture());
        var recipients = messages.getAllValues().stream().map(message -> {
            try { return message.getAllRecipients()[0].toString(); }
            catch (Exception ex) { throw new AssertionError(ex); }
        }).toList();
        assertThat(recipients).containsExactlyInAnyOrder("reviewer@visionguard.test", "configured@visionguard.test");
    }

    @Test void disabledAlertsDoNotReadConfigurationOrCreateAutomaticCycles() {
        var disabled = new NotificationOutbox(jdbc, NotificationTestSupport.settings(Map.of("enabled", false)),
                new NotificationPolicy(), inspections, clock, mock(AlertSettingsService.class), mock(InspectionDecisionService.class));
        var id = inspections.saveAndFlush(entity(PreliminaryStatus.DEFECTS_DETECTED, Severity.HIGH)).getId();
        new TransactionTemplate(transactions).executeWithoutResult(tx -> disabled.enqueue(inspections.findById(id).orElseThrow()));
        assertThat(count("inspection_decisions")).isZero();
        assertThat(count("inspection_notifications")).isZero();
        assertThat(decisions.find(id).availability()).isEqualTo(DecisionLookup.Availability.NOT_REGISTERED);
    }

    @Test void failureCreatingDecisionRollsBackInspectionDefectsAndNotificationTogether() {
        jdbc.execute("alter table public.inspection_decisions add constraint reject_waiting_test check (status <> 'WAITING_NOTIFICATION')");
        try {
            assertThatThrownBy(() -> save(PreliminaryStatus.DEFECTS_DETECTED, Severity.HIGH)).isInstanceOf(RuntimeException.class);
            assertThat(inspections.count()).isZero();
            assertThat(count("defects")).isZero();
            assertThat(count("inspection_notifications")).isZero();
            assertThat(count("inspection_decisions")).isZero();
        } finally {
            jdbc.execute("alter table public.inspection_decisions drop constraint reject_waiting_test");
        }
    }

    @Test void duplicateDecisionAndMismatchedNotificationAreRejectedByDatabase() {
        var first = save(PreliminaryStatus.DEFECTS_DETECTED, Severity.HIGH);
        var second = save(PreliminaryStatus.NOT_EVALUABLE, Severity.UNKNOWN);
        var firstDecision = decisions.find(first).decision();
        assertThatThrownBy(() -> new TransactionTemplate(transactions).executeWithoutResult(tx ->
                decisions.createWaiting(first, firstDecision.notificationId(), 60, NOW))).isInstanceOf(RuntimeException.class);
        var historical = inspections.saveAndFlush(entity(PreliminaryStatus.NOT_EVALUABLE, Severity.UNKNOWN)).getId();
        // La notificación aún no está usada por una decisión: el fallo solo puede ser la FK compuesta.
        var orphanNotification = UUID.randomUUID();
        jdbc.update("insert into public.inspection_notifications (id, inspection_id, recipient, status, created_at, attempts) values (?, ?, ?, 'PENDING', ?, 0)",
                orphanNotification, historical, "reviewer@visionguard.test", Timestamp.from(NOW));
        jdbc.update("delete from public.inspection_decisions where inspection_id = ?", second);
        assertThatThrownBy(() -> new TransactionTemplate(transactions).executeWithoutResult(tx ->
                decisions.createWaiting(second, orphanNotification, 60, NOW))).isInstanceOf(RuntimeException.class);
        assertThat(inspections.count()).isEqualTo(3);
        assertThat(count("inspection_decisions")).isEqualTo(1);
    }

    @Test void historicalInspectionsAndNotificationsArePreservedWithoutBackfill() throws Exception {
        var historical = inspections.saveAndFlush(entity(PreliminaryStatus.DEFECTS_DETECTED, Severity.HIGH)).getId();
        var clean = inspections.saveAndFlush(entity(PreliminaryStatus.NO_VISIBLE_DEFECTS, Severity.NONE)).getId();
        var oldNotification = UUID.randomUUID();
        jdbc.update("insert into public.inspection_notifications (id, inspection_id, recipient, status, created_at, attempts) values (?, ?, ?, 'PENDING', ?, 0)",
                oldNotification, historical, "old@visionguard.test", Timestamp.from(NOW));
        update("new@visionguard.test", 3600);
        worker.processPending();
        mvc.perform(get("/api/inspections/{id}/decision", historical)).andExpect(status().isOk())
                .andExpect(jsonPath("$.availability").value("NOT_REGISTERED")).andExpect(jsonPath("$.decision").isEmpty());
        mvc.perform(get("/api/inspections/{id}/decision", clean)).andExpect(status().isOk())
                .andExpect(jsonPath("$.availability").value("NOT_REQUIRED"));
        assertThat(count("inspection_decisions")).isZero();
        assertThat(inspections.findById(historical).orElseThrow().getEstimatedSeverity()).isEqualTo(Severity.HIGH);
        assertThat(recipient(historical)).isEqualTo("old@visionguard.test");
        assertThat(outbox.status(historical).status()).isEqualTo(NotificationStatus.SENT);
    }

    @Test void decisionApiReturnsRegisteredCycleAndExistingErrorContract() throws Exception {
        var id = save(PreliminaryStatus.NOT_EVALUABLE, Severity.UNKNOWN);
        mvc.perform(get("/api/inspections/{id}/decision", id)).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.availability").value("REGISTERED"))
                .andExpect(jsonPath("$.decision.inspectionId").value(id.toString()))
                .andExpect(jsonPath("$.decision.notificationId").isString())
                .andExpect(jsonPath("$.decision.status").value("WAITING_NOTIFICATION"))
                .andExpect(jsonPath("$.decision.responseTimeoutSeconds").value(60))
                .andExpect(jsonPath("$.decision.createdAt").value(NOW.toString()))
                .andExpect(jsonPath("$.decision.startedAt").isEmpty()).andExpect(jsonPath("$.decision.deadlineAt").isEmpty())
                .andExpect(jsonPath("$.decision.decidedAt").isEmpty()).andExpect(jsonPath("$.decision.recipient").doesNotExist());
        mvc.perform(get("/api/inspections/{id}/decision", UUID.randomUUID())).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("INSPECTION_NOT_FOUND"));
        mvc.perform(get("/api/inspections/invalid/decision")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_INSPECTION_ID"));
        assertThat(count("inspection_decisions")).isEqualTo(1);
    }

    @Test void simultaneousInitialSettingsUpdatesKeepOneValidSingleton() throws Exception {
        var start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var one = executor.submit(() -> { await(start); update("one@visionguard.test", 300); });
            var two = executor.submit(() -> { await(start); update("two@visionguard.test", 1800); });
            start.countDown();
            one.get(10, TimeUnit.SECONDS);
            two.get(10, TimeUnit.SECONDS);
        }
        assertThat(count("alert_settings")).isEqualTo(1);
        assertThat(settings.current()).isIn(new AlertSettings("one@visionguard.test", 300), new AlertSettings("two@visionguard.test", 1800));
    }

    @ParameterizedTest
    @CsvSource({"WAITING_NOTIFICATION,0,60,", "PENDING,,,", "PENDING,0,,", "PENDING,-1,59,", "PENDING,0,61,",
            "PENDING,0,60,30", "ACCEPTED,,,", "REJECTED,0,60,-1", "AUTO_REJECTED,0,60,59", "INVALID,,,"})
    void databaseRejectsIncoherentStateAndDates(String state, Integer start, Integer deadline, Integer decided) {
        var id = save(PreliminaryStatus.NOT_EVALUABLE, Severity.UNKNOWN);
        assertThatThrownBy(() -> jdbc.update("""
                update public.inspection_decisions set status = ?, started_at = ?, deadline_at = ?, decided_at = ?
                where inspection_id = ?
                """, state, offset(start), offset(deadline), offset(decided), id)).isInstanceOf(RuntimeException.class);
        assertThat(decisions.find(id).decision().status()).isEqualTo(DecisionStatus.WAITING_NOTIFICATION);
    }

    @ParameterizedTest
    @CsvSource({"WAITING_NOTIFICATION,,,", "PENDING,0,60,", "ACCEPTED,0,60,30", "REJECTED,0,60,45", "AUTO_REJECTED,0,60,60"})
    void futureStatesHaveConsistentSchemaWithoutAddingApplicationTransitions(DecisionStatus state, Integer start, Integer deadline, Integer decided) {
        var id = save(PreliminaryStatus.NOT_EVALUABLE, Severity.UNKNOWN);
        // Fixtures SQL exclusivamente locales: la aplicación 8A no expone estas transiciones.
        jdbc.update("""
                update public.inspection_decisions set status = ?, started_at = ?, deadline_at = ?, decided_at = ?
                where inspection_id = ?
                """, state.name(), offset(start), offset(deadline), offset(decided), id);
        var decision = decisions.find(id).decision();
        assertThat(decision.status()).isEqualTo(state);
        assertThat(decision.status().isTerminal()).isEqualTo(decided != null);
        assertThat(decision.startedAt()).isEqualTo(start == null ? null : NOW.plusSeconds(start));
        assertThat(decision.deadlineAt()).isEqualTo(deadline == null ? null : NOW.plusSeconds(deadline));
        assertThat(decision.decidedAt()).isEqualTo(decided == null ? null : NOW.plusSeconds(decided));
    }

    @Test void databaseEnforcesSingletonAndAllowedTimeouts() {
        assertThatThrownBy(() -> jdbc.update("insert into public.alert_settings (id, recipient, response_timeout_seconds, updated_at) values (2, ?, 60, ?)",
                "valid@visionguard.test", Timestamp.from(NOW))).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> jdbc.update("insert into public.alert_settings (id, recipient, response_timeout_seconds, updated_at) values (1, ?, 61, ?)",
                "valid@visionguard.test", Timestamp.from(NOW))).isInstanceOf(RuntimeException.class);
        var id = save(PreliminaryStatus.NOT_EVALUABLE, Severity.UNKNOWN);
        assertThatThrownBy(() -> jdbc.update("update public.inspection_decisions set response_timeout_seconds = 61 where inspection_id = ?", id))
                .isInstanceOf(RuntimeException.class);
        assertThat(count("alert_settings")).isZero();
    }

    private void update(String email, int timeout) {
        settings.update(new AlertSettingsUpdate(email, BigDecimal.valueOf(timeout)));
    }
    private UUID save(PreliminaryStatus status, Severity severity) {
        var defects = status == PreliminaryStatus.DEFECTS_DETECTED
                ? List.of(new DefectDto(DefectDto.Type.DENT, severity, "Esquina", "Resultado de prueba")) : List.<DefectDto>of();
        return persistence.save("CAJA-DECISION", NOW, new AnalysisResult(status, defects, severity, "Resultado preliminar", List.of()), null, null);
    }
    private static InspectionEntity entity(PreliminaryStatus status, Severity severity) {
        return new InspectionEntity("HISTORICAL", NOW, status, severity, "Resultado preliminar", List.of(), null, null);
    }
    private int count(String table) { return jdbc.queryForObject("select count(*) from public." + table, Integer.class); }
    private String recipient(UUID inspection) {
        return jdbc.queryForObject("select recipient from public.inspection_notifications where inspection_id = ?", String.class, inspection);
    }
    private static Timestamp offset(Integer seconds) { return seconds == null ? null : Timestamp.from(NOW.plusSeconds(seconds)); }
    private static void await(CountDownLatch latch) {
        try { if (!latch.await(10, TimeUnit.SECONDS)) throw new AssertionError("Timeout"); }
        catch (InterruptedException ex) { Thread.currentThread().interrupt(); throw new AssertionError(ex); }
    }

    @ParameterizedTest @ValueSource(strings={"ACCEPTED","REJECTED","AUTO_REJECTED"})
    void usbSharesOutboxAndDecisionCycleWithoutDuplicateDelivery(String finalState) throws Exception {
        var usb = new AnalysisResult(PreliminaryStatus.DEFECTS_DETECTED,
                List.of(new DefectDto(DefectDto.Type.EXPOSED_WIRES,Severity.HIGH,"Cable","Conductores visibles")),
                Severity.HIGH,"Daño físico visible",List.of("Separar para revisión"));
        var id = persistence.save("USB-ALERT",NOW,usb,"mock/vision",null,com.visionguard.backend.product.ProductType.USB_CABLE);
        assertThat(count("inspection_decisions")).isEqualTo(1);
        assertThat(count("inspection_notifications")).isEqualTo(1);
        worker.processPending(); worker.processPending();
        var pending=decisions.find(id).decision();
        assertThat(pending.status()).isEqualTo(DecisionStatus.PENDING);
        assertThat(pending.deadlineAt()).isEqualTo(NOW.plusSeconds(60));
        if (finalState.equals("AUTO_REJECTED")) {
            jdbc.update("update public.inspection_decisions set created_at=?,started_at=?,deadline_at=? where inspection_id=?",
                    Timestamp.from(NOW.minusSeconds(120)),Timestamp.from(NOW.minusSeconds(120)),Timestamp.from(NOW.minusSeconds(60)),id);
            assertThat(decisions.expirePending(10)).isEqualTo(1);
            assertThat(decisions.expirePending(10)).isZero();
        } else decisions.decide(id,finalState);
        assertThat(decisions.find(id).decision().status().name()).isEqualTo(finalState);
        var message=ArgumentCaptor.forClass(MimeMessage.class);
        verify(sender,times(1)).send(message.capture());
        assertThat(message.getValue().getSubject()).contains("Cable USB","USB-ALERT");
        assertThat(count("inspection_decisions")).isEqualTo(1);
    }

}
