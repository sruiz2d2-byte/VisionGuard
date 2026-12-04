package com.visionguard.backend.controller;

import com.visionguard.backend.dto.AnalysisResult;
import com.visionguard.backend.dto.OpenRouterAnalysis;
import com.visionguard.backend.service.ImageValidationService;
import com.visionguard.backend.service.InspectionException;
import com.visionguard.backend.service.InspectionService;
import com.visionguard.backend.service.InspectionPersistenceService;
import com.visionguard.backend.service.OpenRouterService;
import com.visionguard.backend.service.SupabaseStorageService;
import com.visionguard.backend.support.TestImages;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class InspectionControllerTest {
    private MockMvc mvc;
    private OpenRouterService openRouter;
    private InspectionPersistenceService persistence;
    private SupabaseStorageService storage;
    private final String imagePath = "dd696f27-0263-4b5a-9002-e12fbd17cac1.png";
    private final UUID inspectionId = UUID.fromString("599dfe5c-1189-4c60-bf16-97c754c07576");

    @BeforeEach
    void setUp() {
        openRouter = mock(OpenRouterService.class);
        persistence = mock(InspectionPersistenceService.class);
        storage = mock(SupabaseStorageService.class);
        when(storage.upload(any())).thenReturn(imagePath);
        when(persistence.save(any(), any(), any(), any(), any())).thenReturn(inspectionId);
        var clock = Clock.fixed(Instant.parse("2026-12-03T18:00:00Z"), ZoneOffset.UTC);
        var service = new InspectionService(new ImageValidationService(), openRouter, clock, persistence, storage);
        mvc = MockMvcBuilders.standaloneSetup(new InspectionController(service))
                .setControllerAdvice(new InspectionExceptionHandler()).build();
    }

    @ParameterizedTest
    @ValueSource(strings = {"png", "jpeg"})
    void returnsStructuredAnalysisWithServerAssignedIdAndTimestamp(String format) throws Exception {
        when(openRouter.analyze(any())).thenReturn(new OpenRouterAnalysis(new AnalysisResult(
                AnalysisResult.PreliminaryStatus.NO_VISIBLE_DEFECTS, List.of(), AnalysisResult.Severity.NONE,
                "Sin defectos visibles en la fotografía.", List.of("Revisar otras caras de la caja.")), null));
        mvc.perform(multipart("/api/inspections/analyze").file(TestImages.image(format)).param("boxId", " BOX-123 "))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.inspectionId").value(inspectionId.toString()))
                .andExpect(jsonPath("$.imagePath").value(imagePath))
                .andExpect(jsonPath("$.boxId").value("BOX-123"))
                .andExpect(jsonPath("$.analyzedAt").value("2026-12-03T18:00:00Z"))
                .andExpect(jsonPath("$.preliminaryStatus").value("NO_VISIBLE_DEFECTS"))
                .andExpect(jsonPath("$.defects").isArray())
                .andExpect(jsonPath("$.estimatedSeverity").value("NONE"))
                .andExpect(jsonPath("$.description").isString())
                .andExpect(jsonPath("$.recommendations[0]").isString());
        verify(openRouter).analyze(any());
        verify(persistence).save(eq("BOX-123"), eq(Instant.parse("2026-12-03T18:00:00Z")), any(), isNull(), eq(imagePath));
    }

    @Test
    void rejectsMissingBoxIdBeforeCallingAi() throws Exception {
        mvc.perform(multipart("/api/inspections/analyze").file(TestImages.image("png")))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_MULTIPART"));
        verifyNoInteractions(openRouter);
    }

    @Test
    void rejectsMissingImageBeforeCallingAi() throws Exception {
        mvc.perform(multipart("/api/inspections/analyze").param("boxId", "BOX-123"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_MULTIPART"));
        verifyNoInteractions(openRouter);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "  ", "BOX\n123"})
    void rejectsInvalidIdentifiers(String boxId) throws Exception {
        mvc.perform(multipart("/api/inspections/analyze").file(TestImages.image("png")).param("boxId", boxId))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_BOX_ID"));
        verifyNoInteractions(openRouter);
    }

    @Test
    void rejectsLongIdentifier() throws Exception {
        mvc.perform(multipart("/api/inspections/analyze").file(TestImages.image("png"))
                        .param("boxId", "X".repeat(101)))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_BOX_ID"));
        verifyNoInteractions(openRouter);
    }

    @Test
    void rejectsCorruptedImageBeforeCallingAi() throws Exception {
        mvc.perform(multipart("/api/inspections/analyze")
                        .file(new MockMultipartFile("image", "box.jpg", "image/jpeg", new byte[]{1, 2, 3}))
                        .param("boxId", "BOX-123"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_IMAGE"));
        verifyNoInteractions(openRouter);
    }

    @Test
    void rejectsUnsupportedImageType() throws Exception {
        mvc.perform(multipart("/api/inspections/analyze")
                        .file(new MockMultipartFile("image", "box.gif", "image/gif", new byte[]{1}))
                        .param("boxId", "BOX-123"))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(jsonPath("$.code").value("UNSUPPORTED_IMAGE_TYPE"));
        verifyNoInteractions(openRouter);
    }

    @Test
    void rejectsEmptyAndOversizedImages() throws Exception {
        mvc.perform(multipart("/api/inspections/analyze")
                        .file(new MockMultipartFile("image", "box.png", "image/png", new byte[0]))
                        .param("boxId", "BOX-123"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_IMAGE"));
        mvc.perform(multipart("/api/inspections/analyze")
                        .file(new MockMultipartFile("image", "box.png", "image/png",
                                new byte[ImageValidationService.MAX_IMAGE_BYTES + 1]))
                        .param("boxId", "BOX-123"))
                .andExpect(status().isPayloadTooLarge()).andExpect(jsonPath("$.code").value("IMAGE_TOO_LARGE"));
        verifyNoInteractions(openRouter);
    }

    @Test
    void rejectsNonMultipartRequest() throws Exception {
        mvc.perform(post("/api/inspections/analyze").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(jsonPath("$.code").value("UNSUPPORTED_MEDIA_TYPE"));
        verifyNoInteractions(openRouter);
    }

    @Test
    void returnsRateLimitWithRetryAfterAndStructuredError() throws Exception {
        when(openRouter.analyze(any())).thenThrow(new InspectionException(HttpStatus.TOO_MANY_REQUESTS,
                "AI_RATE_LIMITED", "Límite de solicitudes de IA alcanzado.", "30"));
        mvc.perform(multipart("/api/inspections/analyze").file(TestImages.image("png")).param("boxId", "BOX-123"))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "30"))
                .andExpect(jsonPath("$.code").value("AI_RATE_LIMITED"))
                .andExpect(jsonPath("$.message").isString())
                .andExpect(jsonPath("$.timestamp").isString())
                .andExpect(jsonPath("$.stackTrace").doesNotExist());
    }

    @Test
    void handlesServletMultipartLimit() throws Exception {
        // MockMvc no aplica límites del contenedor; aquí se simula su excepción.
        when(openRouter.analyze(any())).thenThrow(new MaxUploadSizeExceededException(5 * 1024 * 1024));
        mvc.perform(multipart("/api/inspections/analyze").file(TestImages.image("png")).param("boxId", "BOX-123"))
                .andExpect(status().isPayloadTooLarge()).andExpect(jsonPath("$.code").value("IMAGE_TOO_LARGE"));
    }

    @Test
    void returnsControlledPersistenceErrorWithoutLeakingDatabaseDetails() throws Exception {
        when(openRouter.analyze(any())).thenReturn(new OpenRouterAnalysis(new AnalysisResult(
                AnalysisResult.PreliminaryStatus.NOT_EVALUABLE, List.of(), AnalysisResult.Severity.UNKNOWN,
                "Imagen insuficiente.", List.of("Enviar otra fotografía.")), null));
        when(persistence.save(any(), any(), any(), any(), any())).thenThrow(
                new DataAccessResourceFailureException("private-database-connection-details"));
        mvc.perform(multipart("/api/inspections/analyze").file(TestImages.image("png")).param("boxId", "BOX-123"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("INSPECTION_PERSISTENCE_ERROR"))
                .andExpect(jsonPath("$.inspectionId").doesNotExist())
                .andExpect(content().string(org.hamcrest.Matchers.not(
                        org.hamcrest.Matchers.containsString("private-database-connection-details"))));
        verify(storage).delete(imagePath);
    }

    @Test
    void returnsStorageErrorWithoutSuccessfulInspection() throws Exception {
        when(openRouter.analyze(any())).thenReturn(new OpenRouterAnalysis(new AnalysisResult(
                AnalysisResult.PreliminaryStatus.NOT_EVALUABLE, List.of(), AnalysisResult.Severity.UNKNOWN,
                "Imagen insuficiente.", List.of("Enviar otra fotografía.")), null));
        when(storage.upload(any())).thenThrow(new com.visionguard.backend.service.InspectionException(
                HttpStatus.GATEWAY_TIMEOUT, "STORAGE_TIMEOUT", "Storage tardó demasiado."));
        mvc.perform(multipart("/api/inspections/analyze").file(TestImages.image("png")).param("boxId", "BOX-123"))
                .andExpect(status().isGatewayTimeout()).andExpect(jsonPath("$.code").value("STORAGE_TIMEOUT"))
                .andExpect(jsonPath("$.inspectionId").doesNotExist());
        verifyNoInteractions(persistence);
    }
}
