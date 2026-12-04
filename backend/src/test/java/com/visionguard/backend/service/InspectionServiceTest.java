package com.visionguard.backend.service;

import com.visionguard.backend.dto.AnalysisResult;
import com.visionguard.backend.dto.OpenRouterAnalysis;
import com.visionguard.backend.support.TestImages;
import jakarta.persistence.PersistenceException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.TransactionSystemException;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class InspectionServiceTest {
    private final OpenRouterService openRouter = mock(OpenRouterService.class);
    private final InspectionPersistenceService persistence = mock(InspectionPersistenceService.class);
    private final SupabaseStorageService storage = mock(SupabaseStorageService.class);
    private final String imagePath = "dd696f27-0263-4b5a-9002-e12fbd17cac1.png";
    private final Instant now = Instant.parse("2026-12-03T18:00:00Z");
    private InspectionService service;

    @BeforeEach
    void setUp() {
        service = new InspectionService(new ImageValidationService(), openRouter,
                Clock.fixed(now, ZoneOffset.UTC), persistence, storage);
        when(storage.upload(any())).thenReturn(imagePath);
    }

    @ParameterizedTest
    @EnumSource(AnalysisResult.PreliminaryStatus.class)
    void persistsEverySuccessfulStatusAndReturnsStoredIdentifier(AnalysisResult.PreliminaryStatus status)
            throws Exception {
        var analysis = analysis(status);
        var id = UUID.randomUUID();
        when(openRouter.analyze(any())).thenReturn(new OpenRouterAnalysis(analysis, "provider/vision"));
        when(persistence.save(any(), any(), any(), any(), any())).thenReturn(id);

        var response = service.analyze(" BOX-123 ", TestImages.image("png"));

        assertThat(response.inspectionId()).isEqualTo(id);
        assertThat(response.boxId()).isEqualTo("BOX-123");
        assertThat(response.analyzedAt()).isEqualTo(now);
        assertThat(response.preliminaryStatus()).isEqualTo(status);
        assertThat(response.imagePath()).isEqualTo(imagePath);
        var order = inOrder(openRouter, storage, persistence);
        order.verify(openRouter).analyze(any());
        order.verify(storage).upload(any());
        order.verify(persistence).save("BOX-123", now, analysis, "provider/vision", imagePath);
        verify(storage, never()).delete(any());
    }

    @Test
    void savesNullModelWhenProviderDoesNotReportIt() throws Exception {
        var analysis = analysis(AnalysisResult.PreliminaryStatus.NO_VISIBLE_DEFECTS);
        when(openRouter.analyze(any())).thenReturn(new OpenRouterAnalysis(analysis, null));
        when(persistence.save(any(), any(), any(), any(), any())).thenReturn(UUID.randomUUID());
        service.analyze("BOX-123", TestImages.image("png"));
        verify(persistence).save("BOX-123", now, analysis, null, imagePath);
    }

    @Test
    void neverPersistsFailedAiCalls() throws Exception {
        when(openRouter.analyze(any())).thenThrow(new InspectionException(HttpStatus.BAD_GATEWAY,
                "AI_INVALID_RESPONSE", "Respuesta de IA inválida."));
        assertThatThrownBy(() -> service.analyze("BOX-123", TestImages.image("png")))
                .isInstanceOf(InspectionException.class);
        verifyNoInteractions(storage, persistence);
    }

    @Test
    void neverCallsAiOrPersistenceForInvalidInput() {
        assertThatThrownBy(() -> service.analyze(" ", TestImages.image("png")))
                .isInstanceOf(InspectionException.class);
        assertThatThrownBy(() -> service.analyze("BOX-123", null))
                .isInstanceOf(InspectionException.class);
        verifyNoInteractions(openRouter, storage, persistence);
    }

    @ParameterizedTest
    @MethodSource("databaseErrors")
    void sanitizesConnectionConstraintRlsAndCommitErrors(RuntimeException failure) throws Exception {
        when(openRouter.analyze(any())).thenReturn(new OpenRouterAnalysis(
                analysis(AnalysisResult.PreliminaryStatus.NO_VISIBLE_DEFECTS), null));
        when(persistence.save(any(), any(), any(), any(), any())).thenThrow(failure);
        assertThatThrownBy(() -> service.analyze("BOX-123", TestImages.image("png")))
                .isInstanceOfSatisfying(InspectionException.class, ex -> {
                    assertThat(ex.code()).isEqualTo("INSPECTION_PERSISTENCE_ERROR");
                    assertThat(ex.status()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
                    assertThat(ex.getMessage()).doesNotContain("private-database-details");
                    assertThat(ex.getCause()).isNull();
                });
        var order = inOrder(persistence, storage);
        order.verify(storage).upload(any());
        order.verify(persistence).save(any(), any(), any(), any(), eq(imagePath));
        order.verify(storage).delete(imagePath);
        verify(persistence, times(1)).save(any(), any(), any(), any(), any());
    }

    @Test
    void neverPersistsOrDeletesWhenUploadFails() throws Exception {
        when(openRouter.analyze(any())).thenReturn(new OpenRouterAnalysis(
                analysis(AnalysisResult.PreliminaryStatus.NOT_EVALUABLE), null));
        var failure = new InspectionException(HttpStatus.GATEWAY_TIMEOUT, "STORAGE_TIMEOUT", "Tiempo agotado.");
        when(storage.upload(any())).thenThrow(failure);
        assertThatThrownBy(() -> service.analyze("BOX-123", TestImages.image("png"))).isSameAs(failure);
        verifyNoInteractions(persistence);
        verify(storage, never()).delete(any());
    }

    @Test
    void reusesExactlyTheSameValidatedImageForAiAndStorage() throws Exception {
        when(openRouter.analyze(any())).thenReturn(new OpenRouterAnalysis(
                analysis(AnalysisResult.PreliminaryStatus.NO_VISIBLE_DEFECTS), null));
        when(persistence.save(any(), any(), any(), any(), any())).thenReturn(UUID.randomUUID());
        service.analyze("BOX-123", TestImages.image("png"));
        var captor = org.mockito.ArgumentCaptor.forClass(ImageValidationService.ValidatedImage.class);
        verify(openRouter).analyze(captor.capture());
        verify(storage).upload(same(captor.getValue()));
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void logsCleanupFailureWithoutSecretsAndPreservesOriginalError(CapturedOutput output) throws Exception {
        when(openRouter.analyze(any())).thenReturn(new OpenRouterAnalysis(
                analysis(AnalysisResult.PreliminaryStatus.NO_VISIBLE_DEFECTS), null));
        when(persistence.save(any(), any(), any(), any(), any())).thenThrow(
                new TransactionSystemException("private-database-details"));
        doThrow(new RuntimeException("private-secret-key-and-provider-body")).when(storage).delete(imagePath);
        assertThatThrownBy(() -> service.analyze("BOX-123", TestImages.image("png")))
                .isInstanceOfSatisfying(InspectionException.class,
                        ex -> assertThat(ex.code()).isEqualTo("INSPECTION_PERSISTENCE_ERROR"));
        assertThat(output.getAll()).contains("STORAGE_CLEANUP_FAILED", imagePath)
                .doesNotContain("private-secret-key-and-provider-body", "private-database-details");
        verify(storage).delete(imagePath);
    }

    static Stream<RuntimeException> databaseErrors() {
        return Stream.of(new DataAccessResourceFailureException("private-database-details"),
                new DataIntegrityViolationException("private-database-details"),
                new org.springframework.dao.InvalidDataAccessResourceUsageException("private-database-details"),
                new CannotCreateTransactionException("private-database-details"),
                new TransactionSystemException("private-database-details"),
                new PersistenceException("private-database-details"));
    }

    private AnalysisResult analysis(AnalysisResult.PreliminaryStatus status) {
        var defects = status == AnalysisResult.PreliminaryStatus.DEFECTS_DETECTED
                ? List.of(new com.visionguard.backend.dto.DefectDto(
                        com.visionguard.backend.dto.DefectDto.Type.DENT,
                        AnalysisResult.Severity.LOW, "Frente", "Abolladura visible."))
                : List.<com.visionguard.backend.dto.DefectDto>of();
        var severity = switch (status) {
            case NO_VISIBLE_DEFECTS -> AnalysisResult.Severity.NONE;
            case DEFECTS_DETECTED -> AnalysisResult.Severity.LOW;
            case NOT_EVALUABLE -> AnalysisResult.Severity.UNKNOWN;
        };
        return new AnalysisResult(status, defects, severity, "Inspección preliminar.",
                List.of("Revisar manualmente la caja."));
    }
}
