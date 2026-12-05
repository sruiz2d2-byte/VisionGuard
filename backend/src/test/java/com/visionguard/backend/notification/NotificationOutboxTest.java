package com.visionguard.backend.notification;

import com.visionguard.backend.dto.AnalysisResult;
import com.visionguard.backend.dto.AnalysisResult.PreliminaryStatus;
import com.visionguard.backend.dto.AnalysisResult.Severity;
import com.visionguard.backend.dto.InspectionReport;
import com.visionguard.backend.entity.InspectionEntity;
import com.visionguard.backend.decision.InspectionDecisionService;
import com.visionguard.backend.settings.AlertSettingsService;
import com.visionguard.backend.report.ReportSettings;
import com.visionguard.backend.repository.InspectionRepository;
import com.visionguard.backend.service.*;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.embedded.*;
import org.springframework.mail.MailAuthenticationException;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** JPA y JDBC reales sobre H2, sin scheduler activo, SMTP ni conexiones externas. */
@SpringJUnitConfig(NotificationOutboxTest.LocalConfiguration.class)
@TestPropertySource(properties = "visionguard.alerts.enabled=true")
class NotificationOutboxTest {
    private static final Instant NOW = Instant.parse("2026-12-04T18:00:00Z");
    @Autowired InspectionPersistenceService persistence;
    @Autowired InspectionRepository inspections;
    @Autowired NotificationOutbox outbox;
    @Autowired NotificationWorker worker;
    @Autowired InspectionReportService reports;
    @Autowired JavaMailSender sender;
    @Autowired Clock clock;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactionManager;
    @Autowired AlertSettingsService alertSettings;
    @Autowired InspectionDecisionService decisions;

    @BeforeEach
    void resetDatabaseAndExternalMocks() {
        jdbc.update("delete from public.inspection_decisions");
        jdbc.update("delete from public.alert_settings");
        jdbc.update("delete from public.inspection_notifications");
        jdbc.update("delete from public.defects");
        jdbc.update("delete from public.inspections");
        reset(reports, sender, clock);
        when(clock.instant()).thenReturn(NOW);
        when(reports.generate(any())).thenAnswer(call -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            return new InspectionReport("%PDF-test".getBytes(java.nio.charset.StandardCharsets.UTF_8), "VisionGuard_safe.pdf");
        });
        when(sender.createMimeMessage()).thenAnswer(call -> new MimeMessage((Session) null));
        doAnswer(call -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            return null;
        }).when(sender).send(any(MimeMessage.class));
    }

    @ParameterizedTest
    @CsvSource({"NO_VISIBLE_DEFECTS,NONE,0", "NO_VISIBLE_DEFECTS,LOW,0", "DEFECTS_DETECTED,LOW,1",
            "DEFECTS_DETECTED,MEDIUM,1", "DEFECTS_DETECTED,HIGH,1", "NOT_EVALUABLE,LOW,1",
            "NOT_EVALUABLE,UNKNOWN,1", "NO_VISIBLE_DEFECTS,UNKNOWN,1", "DEFECTS_DETECTED,UNKNOWN,1"})
    void enqueuesExactlyOneInitialAlertForOrConditions(PreliminaryStatus status, Severity severity, int count) {
        var id = save(status, severity);
        assertThat(jdbc.queryForObject("select count(*) from public.inspection_notifications", Integer.class)).isEqualTo(count);
        assertThat(outbox.status(id).status()).isEqualTo(count == 0 ? NotificationStatus.NONE : NotificationStatus.PENDING);
        verifyNoInteractions(reports, sender);
    }

    @Test
    void outboxAndInspectionCommitOrRollbackTogether() {
        var transaction = new TransactionTemplate(transactionManager);
        transaction.executeWithoutResult(status -> {
            save(PreliminaryStatus.DEFECTS_DETECTED, Severity.HIGH);
            assertThat(jdbc.queryForObject("select count(*) from public.inspection_notifications", Integer.class)).isEqualTo(1);
            status.setRollbackOnly();
        });
        assertThat(inspections.count()).isZero();
        assertThat(jdbc.queryForObject("select count(*) from public.inspection_notifications", Integer.class)).isZero();
        jdbc.execute("alter table public.inspection_notifications add constraint reject_test_recipient check (recipient <> 'reviewer@visionguard.test')");
        try {
            assertThatThrownBy(() -> save(PreliminaryStatus.DEFECTS_DETECTED, Severity.HIGH)).isInstanceOf(RuntimeException.class);
            assertThat(inspections.count()).isZero();
        } finally {
            jdbc.execute("alter table public.inspection_notifications drop constraint reject_test_recipient");
        }
    }

    @Test
    void disabledAlertsNeverAccessOutboxAndDoNotBackfillOldInspections() {
        var disabled = new NotificationOutbox(jdbc, NotificationTestSupport.settings(Map.of("enabled", false)),
                new NotificationPolicy(), inspections, clock, alertSettings, decisions);
        UUID id = inspections.saveAndFlush(entity()).getId();
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> disabled.enqueue(inspections.findById(id).orElseThrow()));
        assertThat(disabled.status(id).status()).isEqualTo(NotificationStatus.NONE);
        worker.processPending();
        assertThat(outbox.status(id).status()).isEqualTo(NotificationStatus.NONE);
        verifyNoInteractions(reports, sender);
        // La consulta también funciona antes de la migración manual y con alertas desactivadas.
        jdbc.execute("alter table public.inspection_notifications rename to inspection_notifications_test_hidden");
        try { assertThat(disabled.status(id).status()).isEqualTo(NotificationStatus.NONE); }
        finally { jdbc.execute("alter table public.inspection_notifications_test_hidden rename to inspection_notifications"); }
    }

    @Test
    void uniqueConstraintPreventsDuplicateInitialAlert() {
        UUID id = save(PreliminaryStatus.NOT_EVALUABLE, Severity.UNKNOWN);
        assertThatThrownBy(() -> new TransactionTemplate(transactionManager).executeWithoutResult(status ->
                outbox.enqueue(inspections.findById(id).orElseThrow()))).isInstanceOf(RuntimeException.class);
        assertThat(jdbc.queryForObject("select count(*) from public.inspection_notifications", Integer.class)).isEqualTo(1);
        assertThat(inspections.existsById(id)).isTrue();
    }

    @Test
    void recordsAcceptedSmtpTimestampAndNeverResendsSentOrReadInspection() {
        UUID id = save(PreliminaryStatus.DEFECTS_DETECTED, Severity.HIGH);
        worker.processPending();
        assertThat(outbox.status(id)).isEqualTo(new NotificationView(NotificationStatus.SENT, NOW));
        // El estado continúa visible aunque después se desactiven las alertas.
        var disabled = new NotificationOutbox(jdbc, NotificationTestSupport.settings(Map.of("enabled", false)),
                new NotificationPolicy(), inspections, clock, alertSettings, decisions);
        assertThat(disabled.status(id).status()).isEqualTo(NotificationStatus.SENT);
        worker.processPending();
        outbox.status(id);
        assertThat(outbox.claimNext()).isNull();
        verify(reports).generate(id);
        verify(sender).send(any(MimeMessage.class));
    }

    @Test
    void failedPdfDoesNotSendIncompleteMessageAndRetriesAreBounded() {
        UUID id = save(PreliminaryStatus.NOT_EVALUABLE, Severity.UNKNOWN);
        when(reports.generate(id)).thenThrow(new InspectionException(HttpStatus.SERVICE_UNAVAILABLE, "REPORT_IMAGE_UNAVAILABLE", "private secret"));
        worker.processPending();
        assertThat(outbox.status(id)).isEqualTo(new NotificationView(NotificationStatus.FAILED, null));
        assertThat(error()).isEqualTo("PDF_TEMPORARY");
        assertThat(outbox.claimNext()).isNull();
        when(clock.instant()).thenReturn(NOW.plusSeconds(60));
        worker.processPending();
        when(clock.instant()).thenReturn(NOW.plusSeconds(180));
        worker.processPending();
        assertThat(jdbc.queryForObject("select attempts from public.inspection_notifications", Integer.class)).isEqualTo(3);
        when(clock.instant()).thenReturn(NOW.plusSeconds(10000));
        assertThat(outbox.claimNext()).isNull();
        assertThat(inspections.findById(id).orElseThrow().getEstimatedSeverity()).isEqualTo(Severity.UNKNOWN);
        verifyNoInteractions(sender);
    }

    @Test
    void unambiguouslyFailedConnectionCanRetryAndEventuallySucceed() {
        UUID id = save(PreliminaryStatus.DEFECTS_DETECTED, Severity.LOW);
        doThrow(new MailSendException("private SMTP detail", new ConnectException("private host")))
                .doNothing().when(sender).send(any(MimeMessage.class));
        worker.processPending();
        assertThat(error()).isEqualTo("SMTP_CONNECT_FAILED");
        assertThat(outbox.status(id).sentAt()).isNull();
        assertThat(outbox.claimNext()).isNull();
        when(clock.instant()).thenReturn(NOW.plusSeconds(60));
        worker.processPending();
        assertThat(outbox.status(id)).isEqualTo(new NotificationView(NotificationStatus.SENT, NOW.plusSeconds(60)));
    }

    @Test
    void authenticationFailureIsTerminalAndSanitized() {
        UUID id = save(PreliminaryStatus.DEFECTS_DETECTED, Severity.HIGH);
        doThrow(new MailAuthenticationException("password=private password")).when(sender).send(any(MimeMessage.class));
        worker.processPending();
        assertThat(outbox.status(id)).isEqualTo(new NotificationView(NotificationStatus.FAILED, null));
        assertThat(error()).isEqualTo("SMTP_AUTH_FAILED");
        when(clock.instant()).thenReturn(NOW.plusSeconds(10000));
        assertThat(outbox.claimNext()).isNull();
        assertThat(inspections.existsById(id)).isTrue();
    }

    @Test
    void smtpTimeoutIsUncertainWithoutTimestampOrAutomaticRetry() {
        UUID id = save(PreliminaryStatus.DEFECTS_DETECTED, Severity.MEDIUM);
        doThrow(new MailSendException("private result", new SocketTimeoutException("possibly sent"))).when(sender).send(any(MimeMessage.class));
        worker.processPending();
        assertThat(outbox.status(id)).isEqualTo(new NotificationView(NotificationStatus.UNCERTAIN, null));
        assertThat(error()).isEqualTo("SMTP_UNCERTAIN");
        when(clock.instant()).thenReturn(NOW.plusSeconds(10000));
        worker.processPending();
        verify(sender).send(any(MimeMessage.class));
        assertThat(inspections.findById(id).orElseThrow().getPreliminaryStatus()).isEqualTo(PreliminaryStatus.DEFECTS_DETECTED);
    }

    @Test
    void interruptedClaimRecoversToUncertainAndStaleWorkerCannotSendOrFinalize() {
        UUID id = save(PreliminaryStatus.NOT_EVALUABLE, Severity.UNKNOWN);
        var stale = outbox.claimNext();
        assertThat(outbox.recoverInterrupted()).isZero();
        when(clock.instant()).thenReturn(NOW.plusSeconds(601));
        assertThat(outbox.recoverInterrupted()).isEqualTo(1);
        assertThat(outbox.status(id)).isEqualTo(new NotificationView(NotificationStatus.UNCERTAIN, null));
        assertThat(outbox.authorizeSend(stale)).isFalse();
        outbox.sent(stale);
        assertThat(outbox.status(id).sentAt()).isNull();
        assertThat(outbox.claimNext()).isNull();
    }

    @Test
    void acceptedSmtpWithFailedDatabaseConfirmationBecomesUncertainWithoutResend() {
        UUID id = save(PreliminaryStatus.DEFECTS_DETECTED, Severity.HIGH);
        jdbc.execute("alter table public.inspection_notifications add constraint reject_sent_test check (status <> 'SENT')");
        try {
            worker.processPending();
            assertThat(outbox.status(id)).isEqualTo(new NotificationView(NotificationStatus.SENDING, null));
        } finally {
            jdbc.execute("alter table public.inspection_notifications drop constraint reject_sent_test");
        }
        when(clock.instant()).thenReturn(NOW.plusSeconds(601));
        worker.processPending();
        assertThat(outbox.status(id)).isEqualTo(new NotificationView(NotificationStatus.UNCERTAIN, null));
        verify(sender).send(any(MimeMessage.class));
        assertThat(inspections.existsById(id)).isTrue();
    }

    @Test
    void twoConcurrentWorkersOnlySendOnce() throws Exception {
        var id = save(PreliminaryStatus.DEFECTS_DETECTED, Severity.HIGH);
        var start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() -> { await(start); worker.processPending(); });
            var second = executor.submit(() -> { await(start); worker.processPending(); });
            start.countDown();
            first.get(10, TimeUnit.SECONDS);
            second.get(10, TimeUnit.SECONDS);
        }
        assertThat(outbox.status(id).status()).isEqualTo(NotificationStatus.SENT);
        verify(reports).generate(id);
        verify(sender).send(any(MimeMessage.class));
        assertThat(jdbc.queryForObject("select attempts from public.inspection_notifications", Integer.class)).isEqualTo(1);
    }

    @Test
    void rejectsOpenTransactionBeforeAnyExternalCalls() {
        save(PreliminaryStatus.DEFECTS_DETECTED, Severity.HIGH);
        assertThatThrownBy(() -> new TransactionTemplate(transactionManager).executeWithoutResult(status -> worker.processPending()))
                .isInstanceOf(IllegalTransactionStateException.class);
        verifyNoInteractions(reports, sender);
    }

    private UUID save(PreliminaryStatus status, Severity severity) {
        return persistence.save("CAJA-TEST", NOW, new AnalysisResult(status, List.of(), severity,
                "Evaluación preliminar de prueba", List.of("Revisión humana")), "model-test", null);
    }

    private static InspectionEntity entity() {
        return new InspectionEntity("OLD-BOX", NOW, PreliminaryStatus.DEFECTS_DETECTED, Severity.HIGH, "Preexistente", List.of(), null, null);
    }

    private String error() { return jdbc.queryForObject("select error_code from public.inspection_notifications", String.class); }
    private static void await(CountDownLatch latch) {
        try { if (!latch.await(10, TimeUnit.SECONDS)) throw new AssertionError("Timeout"); }
        catch (InterruptedException ex) { Thread.currentThread().interrupt(); throw new AssertionError(ex); }
    }

    @Configuration(proxyBeanMethods = false)
    @EnableTransactionManagement
    @EnableJpaRepositories(basePackageClasses = InspectionRepository.class)
    @Import({InspectionPersistenceService.class, InspectionQueryService.class, NotificationPolicy.class,
            NotificationOutbox.class, NotificationMailService.class, NotificationWorker.class,
            AlertSettingsService.class, InspectionDecisionService.class})
    static class LocalConfiguration {
        @Bean(destroyMethod = "shutdown")
        EmbeddedDatabase dataSource() throws Exception {
            var database = new EmbeddedDatabaseBuilder().setType(EmbeddedDatabaseType.H2)
                    .setName("visionguard-alerts-" + UUID.randomUUID() + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE")
                    .addScript("classpath:inspection-persistence-test.sql").build();
            // Verifica las restricciones reales de la migración; RLS e índices parciales son específicos de PostgreSQL.
            var sql = Files.readString(Path.of("sql/007_inspection_notifications.sql"));
            new JdbcTemplate(database).execute(sql.substring(sql.indexOf("CREATE TABLE"), sql.indexOf("CREATE INDEX")).strip());
            var decisionSql = Files.readString(Path.of("sql/008_inspection_decisions.sql"));
            var tableDefinitions = decisionSql.substring(decisionSql.indexOf("CREATE TABLE"), decisionSql.indexOf("CREATE INDEX"));
            new org.springframework.jdbc.datasource.init.ResourceDatabasePopulator(
                    new org.springframework.core.io.ByteArrayResource(tableDefinitions.getBytes(java.nio.charset.StandardCharsets.UTF_8)))
                    .execute(database);
            var transitions = Files.readString(Path.of("sql/009_inspection_decision_transitions.sql"));
            new JdbcTemplate(database).execute(transitions.substring(transitions.indexOf("ALTER TABLE"), transitions.indexOf("-- RLS")).strip());
            return database;
        }
        @Bean LocalContainerEntityManagerFactoryBean entityManagerFactory(DataSource source) {
            var factory = new LocalContainerEntityManagerFactoryBean();
            factory.setDataSource(source);
            factory.setPackagesToScan(InspectionEntity.class.getPackageName());
            factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
            factory.setJpaPropertyMap(Map.of("hibernate.hbm2ddl.auto", "none"));
            return factory;
        }
        @Bean PlatformTransactionManager transactionManager(EntityManagerFactory factory) { return new JpaTransactionManager(factory); }
        @Bean JdbcTemplate jdbcTemplate(DataSource source) { return new JdbcTemplate(source); }
        @Bean AlertProperties settings() { return NotificationTestSupport.settings(); }
        @Bean ReportSettings reportSettings() { return new ReportSettings("America/Mexico_City"); }
        @Bean Clock clock() { return mock(Clock.class); }
        @Bean com.visionguard.backend.decision.DecisionDatabaseClock decisionDatabaseClock(Clock clock) {
            return new com.visionguard.backend.decision.DecisionDatabaseClock(null) {
                @Override public Instant now() { return clock.instant(); }
            };
        }
        @Bean InspectionReportService reports() { return mock(InspectionReportService.class); }
        @Bean JavaMailSender sender() { return mock(JavaMailSender.class); }
    }
}
