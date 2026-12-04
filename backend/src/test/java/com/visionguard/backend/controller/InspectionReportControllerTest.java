package com.visionguard.backend.controller;

import com.visionguard.backend.dto.AnalysisResult.PreliminaryStatus;
import com.visionguard.backend.dto.AnalysisResult.Severity;
import com.visionguard.backend.report.InspectionPdfRenderer;
import com.visionguard.backend.report.ReportSettings;
import com.visionguard.backend.service.*;
import org.apache.pdfbox.Loader;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.io.IOException;
import java.time.Clock;
import java.time.ZoneOffset;

import static com.visionguard.backend.support.ReportTestData.*;
import static org.assertj.core.api.Assertions.*;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class InspectionReportControllerTest {
    private final InspectionQueryService queries = mock(InspectionQueryService.class);
    private final SupabaseStorageService storage = mock(SupabaseStorageService.class);
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        when(queries.detail(ID)).thenReturn(inspection(PreliminaryStatus.DEFECTS_DETECTED, Severity.HIGH, null));
        mvc = mvc(new InspectionPdfRenderer());
    }

    private MockMvc mvc(InspectionPdfRenderer renderer) {
        var service = new InspectionReportService(queries, storage, renderer, new ReportSettings("America/Mexico_City"), Clock.fixed(GENERATED, ZoneOffset.UTC));
        return MockMvcBuilders.standaloneSetup(new InspectionReportController(service)).setControllerAdvice(new InspectionExceptionHandler()).build();
    }

    @Test
    void returnsValidPdfAsAttachmentWithSafeFilenameAndNoCache() throws Exception {
        var result = mvc.perform(get("/api/inspections/{id}/report", ID).accept(MediaType.APPLICATION_PDF))
                .andExpect(status().isOk()).andExpect(content().contentType(MediaType.APPLICATION_PDF))
                .andExpect(header().string("Content-Disposition", "attachment; filename=\"VisionGuard_CAJA-N-001_2026-12-03_" + ID + ".pdf\""))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andReturn();
        var bytes = result.getResponse().getContentAsByteArray();
        assertThat(result.getResponse().getHeader("Content-Length")).isEqualTo(Integer.toString(bytes.length));
        try (var document = Loader.loadPDF(bytes)) { assertThat(document.getNumberOfPages()).isGreaterThan(0); }
        verifyNoInteractions(storage);
    }

    @Test
    void nonexistentInspectionReturns404JsonEvenWhenClientAcceptsPdf() throws Exception {
        when(queries.detail(ID)).thenThrow(new InspectionException(HttpStatus.NOT_FOUND, "INSPECTION_NOT_FOUND", "La inspección no existe."));
        mvc.perform(get("/api/inspections/{id}/report", ID).accept(MediaType.APPLICATION_PDF))
                .andExpect(status().isNotFound()).andExpect(content().contentType(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.code").value("INSPECTION_NOT_FOUND")).andExpect(jsonPath("$.timestamp").isString())
                .andExpect(header().doesNotExist("Content-Disposition"));
        verifyNoInteractions(storage);
    }

    @Test
    void invalidUuidUsesExistingErrorContract() throws Exception {
        mvc.perform(get("/api/inspections/not-a-uuid/report").accept(MediaType.APPLICATION_PDF))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_INSPECTION_ID"));
        verifyNoInteractions(queries, storage);
    }

    @Test
    void failedPhotoRetrievalIsAnExplicitErrorRatherThanAnIncompletePdf() throws Exception {
        when(queries.detail(ID)).thenReturn(inspection(PreliminaryStatus.NOT_EVALUABLE, Severity.UNKNOWN, "photo.png"));
        when(storage.download("photo.png")).thenThrow(new InspectionException(HttpStatus.NOT_FOUND, "IMAGE_NOT_FOUND", "private-path"));
        mvc.perform(get("/api/inspections/{id}/report", ID).accept(MediaType.APPLICATION_PDF))
                .andExpect(status().isBadGateway()).andExpect(content().contentType(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.code").value("REPORT_IMAGE_UNAVAILABLE"))
                .andExpect(jsonPath("$.message", containsString("fotografía guardada")))
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("private-path"))));
    }

    @Test
    void generationErrorReturnsSanitizedJson() throws Exception {
        var renderer = mock(InspectionPdfRenderer.class);
        when(renderer.render(any(), any(), any(), any())).thenThrow(new IOException("private-font-path"));
        mvc(renderer).perform(get("/api/inspections/{id}/report", ID).accept(MediaType.APPLICATION_PDF))
                .andExpect(status().isInternalServerError()).andExpect(jsonPath("$.code").value("REPORT_GENERATION_ERROR"))
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("private-font-path"))));
    }

    @Test
    void databaseErrorKeepsExistingSanitizedContract() throws Exception {
        when(queries.detail(ID)).thenThrow(new DataAccessResourceFailureException("private-database-details"));
        mvc.perform(get("/api/inspections/{id}/report", ID).accept(MediaType.APPLICATION_PDF))
                .andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.code").value("INSPECTION_QUERY_ERROR"))
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("private-database-details"))));
    }
}
