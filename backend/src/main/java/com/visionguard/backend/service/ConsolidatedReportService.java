package com.visionguard.backend.service;

import com.visionguard.backend.dto.InspectionReport;
import com.visionguard.backend.report.ConsolidatedPdfRenderer;
import com.visionguard.backend.report.ConsolidatedReportRepository;
import com.visionguard.backend.report.ConsolidatedReportRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.time.Clock;

@Service
public class ConsolidatedReportService {
    private final ConsolidatedReportRepository repository;
    private final ConsolidatedPdfRenderer renderer;
    private final Clock clock;

    public ConsolidatedReportService(ConsolidatedReportRepository repository, ConsolidatedPdfRenderer renderer, Clock clock) {
        this.repository = repository;
        this.renderer = renderer;
        this.clock = clock;
    }

    @Transactional(propagation = Propagation.NEVER)
    public InspectionReport generate(ConsolidatedReportRequest request) {
        var now = clock.instant();
        var selection = request.selection(now);
        var data = repository.read(selection); // Cierra la instantánea antes de renderizar el documento.
        try {
            var bytes = renderer.render(data, selection, now);
            var product = selection.productType() == null ? "TODOS" : selection.productType().name();
            return new InspectionReport(bytes, "VisionGuard_Reporte_" + product + "_"
                    + now.atZone(ConsolidatedReportRequest.ZONE).toLocalDate() + ".pdf");
        } catch (IOException | RuntimeException ex) {
            throw new InspectionException(HttpStatus.INTERNAL_SERVER_ERROR, "REPORT_GENERATION_ERROR",
                    "No se pudo generar el reporte consolidado PDF. Inténtalo más tarde.");
        }
    }
}
