package com.visionguard.backend.service;

import com.visionguard.backend.dto.AnalysisResult.PreliminaryStatus;
import com.visionguard.backend.dto.AnalysisResult.Severity;
import com.visionguard.backend.dto.InspectionImage;
import com.visionguard.backend.entity.InspectionEntity;
import com.visionguard.backend.report.InspectionPdfRenderer;
import com.visionguard.backend.report.ReportSettings;
import com.visionguard.backend.repository.InspectionRepository;
import com.visionguard.backend.support.TestImages;
import org.apache.pdfbox.Loader;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static com.visionguard.backend.support.ReportTestData.GENERATED;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Consulta JPA real en H2; ninguna transacción llega al almacenamiento o al renderizador. */
@SpringJUnitConfig({InspectionQueriesTest.LocalConfiguration.class, InspectionReportTransactionsTest.Configuration.class})
class InspectionReportTransactionsTest {
    @Autowired private InspectionReportService reports;
    @Autowired private InspectionRepository repository;
    @Autowired private SupabaseStorageService storage;
    @Autowired private InspectionPdfRenderer renderer;
    @Autowired private PlatformTransactionManager transactions;

    @BeforeEach
    void setUp() throws Exception {
        reset(storage, renderer);
        when(storage.download("photo.png")).thenAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            var file = TestImages.image("png");
            return new InspectionImage(file.getBytes(), file.getContentType());
        });
        when(renderer.render(any(), any(), any(), any())).thenAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            return new InspectionPdfRenderer().render(invocation.getArgument(0), invocation.getArgument(1), invocation.getArgument(2), invocation.getArgument(3));
        });
    }

    @Test
    void databaseTransactionEndsBeforeStorageAndPdfGeneration() throws Exception {
        var id = repository.saveAndFlush(new InspectionEntity("CAJA-TX", Instant.parse("2026-12-04T10:00:00Z"),
                PreliminaryStatus.NO_VISIBLE_DEFECTS, Severity.NONE, "Sin daños visibles.", List.of("Revisión humana."), "modelo", "photo.png")).getId();
        var report = reports.generate(id);
        try (var document = Loader.loadPDF(report.bytes())) { assertThat(document.getNumberOfPages()).isGreaterThan(0); }
        verify(storage).download("photo.png");
        verify(renderer).render(any(), any(), eq(GENERATED), any());
    }

    @Test
    void refusesToGenerateInsideAnOuterTransaction() {
        new TransactionTemplate(transactions).executeWithoutResult(status ->
                assertThatThrownBy(() -> reports.generate(java.util.UUID.randomUUID())).isInstanceOf(IllegalTransactionStateException.class));
        verifyNoInteractions(storage, renderer);
    }

    @TestConfiguration(proxyBeanMethods = false)
    @Import(InspectionReportService.class)
    static class Configuration {
        @Bean ReportSettings reportSettings() { return new ReportSettings("America/Mexico_City"); }
        @Bean Clock reportClock() { return Clock.fixed(GENERATED, ZoneOffset.UTC); }
        @Bean InspectionPdfRenderer reportRenderer() { return mock(InspectionPdfRenderer.class); }
    }
}
