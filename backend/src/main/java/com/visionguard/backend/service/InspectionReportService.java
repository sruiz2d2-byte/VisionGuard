package com.visionguard.backend.service;

import com.visionguard.backend.dto.InspectionImage;
import com.visionguard.backend.dto.InspectionReport;
import com.visionguard.backend.report.InspectionPdfRenderer;
import com.visionguard.backend.report.ReportSettings;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.text.Normalizer;
import java.time.Clock;
import java.time.format.DateTimeFormatter;
import java.util.UUID;

@Service
public class InspectionReportService {
    private final InspectionQueryService queries;
    private final SupabaseStorageService storage;
    private final InspectionPdfRenderer renderer;
    private final ReportSettings settings;
    private final Clock clock;
    private com.visionguard.backend.decision.InspectionDecisionService decisions;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void decisionService(com.visionguard.backend.decision.InspectionDecisionService decisions) { this.decisions = decisions; }

    public InspectionReportService(InspectionQueryService queries, SupabaseStorageService storage,
                                   InspectionPdfRenderer renderer, ReportSettings settings, Clock clock) {
        this.queries = queries;
        this.storage = storage;
        this.renderer = renderer;
        this.settings = settings;
        this.clock = clock;
    }

    @Transactional(propagation = Propagation.NEVER)
    public InspectionReport generate(UUID id) {
        // El servicio de consulta materializa un DTO y cierra su propia transacción.
        var inspection = queries.detail(id);
        InspectionImage image = null;
        if (inspection.imagePath() != null && !inspection.imagePath().isBlank()) {
            try {
                image = storage.download(inspection.imagePath());
                if (image == null || image.bytes() == null || image.bytes().length == 0) {
                    throw new InspectionException(HttpStatus.BAD_GATEWAY, "REPORT_IMAGE_UNAVAILABLE", "Fotografía guardada no disponible.");
                }
            } catch (InspectionException ex) {
                var status = ex.status().is4xxClientError() && ex.status() != HttpStatus.TOO_MANY_REQUESTS
                        ? HttpStatus.BAD_GATEWAY : ex.status();
                throw new InspectionException(status, "REPORT_IMAGE_UNAVAILABLE",
                        "La inspección existe, pero no se pudo recuperar su fotografía guardada. Intenta generar el reporte más tarde.", ex.retryAfter());
            } catch (RuntimeException ex) {
                throw new InspectionException(HttpStatus.BAD_GATEWAY, "REPORT_IMAGE_UNAVAILABLE",
                        "No se pudo recuperar la fotografía guardada para el reporte. Inténtalo más tarde.");
            }
        }
        try {
            var bytes = decisions == null ? renderer.render(inspection, image, clock.instant(), settings.zone())
                    : renderer.render(inspection, image, clock.instant(), settings.zone(), decisions.find(id));
            var date = DateTimeFormatter.ISO_LOCAL_DATE.format(inspection.analyzedAt().atZone(settings.zone()));
            return new InspectionReport(bytes, "VisionGuard_" + safeBoxId(inspection.boxId()) + "_" + date + "_" + id + ".pdf");
        } catch (InspectionException ex) {
            throw ex;
        } catch (IOException | RuntimeException ex) {
            throw new InspectionException(HttpStatus.INTERNAL_SERVER_ERROR, "REPORT_GENERATION_ERROR",
                    "No se pudo generar el reporte PDF. Inténtalo más tarde.");
        }
    }

    private String safeBoxId(String boxId) {
        var normalized = Normalizer.normalize(boxId, Normalizer.Form.NFKD).replaceAll("\\p{M}", "")
                .replaceAll("[^A-Za-z0-9_-]+", "-").replaceAll("^-+|-+$", "");
        if (normalized.isBlank()) return "caja";
        return normalized.substring(0, Math.min(normalized.length(), 40));
    }
}
