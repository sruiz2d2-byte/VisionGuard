package com.visionguard.backend.service;

import com.visionguard.backend.dto.AnalysisResult.PreliminaryStatus;
import com.visionguard.backend.dto.AnalysisResult.Severity;
import com.visionguard.backend.dto.InspectionDetail;
import com.visionguard.backend.dto.InspectionImage;
import com.visionguard.backend.report.InspectionPdfRenderer;
import com.visionguard.backend.report.ReportSettings;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.io.IOException;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.UUID;

import static com.visionguard.backend.support.ReportTestData.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class InspectionReportServiceTest {
    private final InspectionQueryService queries = mock(InspectionQueryService.class);
    private final SupabaseStorageService storage = mock(SupabaseStorageService.class);
    private final InspectionPdfRenderer renderer = mock(InspectionPdfRenderer.class);
    private final ReportSettings settings = new ReportSettings("America/Mexico_City");
    private final InspectionReportService service = new InspectionReportService(queries, storage, renderer, settings, Clock.fixed(GENERATED, ZoneOffset.UTC));

    @BeforeEach
    void setUp() throws Exception {
        when(queries.detail(ID)).thenReturn(inspection(PreliminaryStatus.DEFECTS_DETECTED, Severity.HIGH, null));
        when(renderer.render(any(), any(), any(), any())).thenReturn(new byte[]{37, 80, 68, 70});
    }

    @Test
    void returnsPdfBytesAndSafeUniqueFilenameFromStoredValues() {
        var first = service.generate(ID);
        assertThat(first.bytes()).isEqualTo(new byte[]{37, 80, 68, 70});
        assertThat(first.filename()).isEqualTo("VisionGuard_CAJA-N-001_2026-12-03_" + ID + ".pdf");
        verifyNoInteractions(storage);
    }

    @Test
    void retrievesTheStoredPhotoBeforeRendering() throws Exception {
        var data = inspection(PreliminaryStatus.DEFECTS_DETECTED, Severity.HIGH, "photo.png");
        when(queries.detail(ID)).thenReturn(data);
        var image = new InspectionImage(new byte[]{1}, "image/png");
        when(storage.download("photo.png")).thenReturn(image);
        service.generate(ID);
        var order = inOrder(queries, storage, renderer);
        order.verify(queries).detail(ID); order.verify(storage).download("photo.png");
        order.verify(renderer).render(data, image, GENERATED, settings.zone());
    }

    @Test
    void unknownInspectionKeeps404AndDoesNotDownloadOrRender() {
        when(queries.detail(ID)).thenThrow(new InspectionException(HttpStatus.NOT_FOUND, "INSPECTION_NOT_FOUND", "La inspección no existe."));
        assertThatThrownBy(() -> service.generate(ID)).isInstanceOfSatisfying(InspectionException.class,
                error -> assertThat(error.status()).isEqualTo(HttpStatus.NOT_FOUND));
        verifyNoInteractions(storage, renderer);
    }

    @Test
    void distinguishesMissingStoredObjectFromOldInspectionWithoutPhoto() {
        when(queries.detail(ID)).thenReturn(inspection(PreliminaryStatus.NO_VISIBLE_DEFECTS, Severity.NONE, "photo.png"));
        when(storage.download("photo.png")).thenThrow(new InspectionException(HttpStatus.NOT_FOUND, "IMAGE_NOT_FOUND", "provider-private-path"));
        assertThatThrownBy(() -> service.generate(ID)).isInstanceOfSatisfying(InspectionException.class, error -> {
            assertThat(error.status()).isEqualTo(HttpStatus.BAD_GATEWAY);
            assertThat(error.code()).isEqualTo("REPORT_IMAGE_UNAVAILABLE");
            assertThat(error.getMessage()).contains("fotografía guardada").doesNotContain("provider-private-path");
        });
        verifyNoInteractions(renderer);
    }

    @Test
    void preservesRateLimitAndRetryAfterWhileSanitizingStorageError() {
        when(queries.detail(ID)).thenReturn(inspection(PreliminaryStatus.DEFECTS_DETECTED, Severity.UNKNOWN, "photo.png"));
        when(storage.download("photo.png")).thenThrow(new InspectionException(HttpStatus.TOO_MANY_REQUESTS, "STORAGE_RATE_LIMITED", "private-provider-body", "60"));
        assertThatThrownBy(() -> service.generate(ID)).isInstanceOfSatisfying(InspectionException.class, error -> {
            assertThat(error.status()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
            assertThat(error.retryAfter()).isEqualTo("60");
            assertThat(error.getMessage()).doesNotContain("private-provider-body");
        });
    }

    @Test
    void generationFailureHasControlledMessage() throws Exception {
        when(renderer.render(any(), any(), any(), any())).thenThrow(new IOException("internal-resource-path"));
        assertThatThrownBy(() -> service.generate(ID)).isInstanceOfSatisfying(InspectionException.class, error -> {
            assertThat(error.code()).isEqualTo("REPORT_GENERATION_ERROR");
            assertThat(error.status()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
            assertThat(error.getMessage()).doesNotContain("internal-resource-path");
        });
    }

    @Test
    void hostileBoxNamesCannotInjectHeadersOrPathsAndUuidDisambiguatesSameBox() {
        var original = inspection(PreliminaryStatus.NO_VISIBLE_DEFECTS, Severity.NONE, null);
        var data = new InspectionDetail(ID, "../../Caja ñ\r\n\"/x;\\", original.analyzedAt(), original.preliminaryStatus(), original.defects(),
                original.estimatedSeverity(), original.description(), original.recommendations(), null, null);
        when(queries.detail(any())).thenReturn(data);
        var first = service.generate(ID);
        var second = service.generate(UUID.fromString("00000000-0000-4000-8000-000000000002"));
        assertThat(first.filename()).matches("[A-Za-z0-9_-]+[.]pdf");
        assertThat(first.filename()).isNotEqualTo(second.filename());
    }

    @Test void productionReportIncludesExistingDecisionWithoutWritingOrReanalyzing() throws Exception {
        var decisions=mock(com.visionguard.backend.decision.InspectionDecisionService.class);
        var snapshot=new com.visionguard.backend.decision.DecisionLookup(com.visionguard.backend.decision.DecisionLookup.Availability.NOT_REGISTERED,null,GENERATED);
        service.decisionService(decisions);
        when(decisions.find(ID)).thenReturn(snapshot);
        when(renderer.render(any(),any(),any(),any(),eq(snapshot))).thenReturn(new byte[]{37,80,68,70});
        assertThat(service.generate(ID).bytes()).isEqualTo(new byte[]{37,80,68,70});
        verify(decisions).find(ID);
        verifyNoMoreInteractions(decisions);
        verify(renderer).render(any(),isNull(),eq(GENERATED),eq(settings.zone()),eq(snapshot));
        verifyNoInteractions(storage);
    }
}
