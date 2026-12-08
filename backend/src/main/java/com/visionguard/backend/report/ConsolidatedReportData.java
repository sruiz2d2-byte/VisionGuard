package com.visionguard.backend.report;

import com.visionguard.backend.decision.DecisionStatus;
import com.visionguard.backend.dto.AnalysisResult.PreliminaryStatus;
import com.visionguard.backend.dto.AnalysisResult.Severity;
import com.visionguard.backend.dto.DefectDto.Type;
import com.visionguard.backend.product.ProductType;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Instantánea materializada de PostgreSQL; no contiene entidades, fotos ni acceso a servicios de IA. */
public record ConsolidatedReportData(List<Inspection> inspections, List<Defect> defects) {
    public ConsolidatedReportData {
        inspections = List.copyOf(inspections);
        defects = List.copyOf(defects);
    }

    public record Inspection(UUID id, String productId, ProductType productType, Instant analyzedAt,
                             PreliminaryStatus status, Severity severity, DecisionStatus decision) { }
    public record Defect(UUID inspectionId, ProductType productType, Type type) { }

    public Summary summary() {
        long clean = 0, damaged = 0, unknown = 0, accepted = 0, rejected = 0, autoRejected = 0, pending = 0, absent = 0;
        for (var row : inspections) {
            switch (row.status()) {
                case NO_VISIBLE_DEFECTS -> clean++;
                case DEFECTS_DETECTED -> damaged++;
                case NOT_EVALUABLE -> unknown++;
            }
            if (row.decision() == null) { absent++; continue; }
            switch (row.decision()) {
                case ACCEPTED -> accepted++;
                case REJECTED -> rejected++;
                case AUTO_REJECTED -> { rejected++; autoRejected++; }
                case PENDING, WAITING_NOTIFICATION -> pending++;
            }
        }
        return new Summary(inspections.size(), damaged, clean, unknown, defects.size(), accepted, rejected, autoRejected, pending, absent);
    }

    public record Summary(long total, long withDefects, long withoutDefects, long notEvaluable, long defects,
                          long accepted, long rejected, long autoRejected, long pending, long withoutDecision) { }
}
