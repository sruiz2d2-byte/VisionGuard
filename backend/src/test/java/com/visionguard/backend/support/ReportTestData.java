package com.visionguard.backend.support;

import com.visionguard.backend.dto.AnalysisResult.PreliminaryStatus;
import com.visionguard.backend.dto.AnalysisResult.Severity;
import com.visionguard.backend.dto.DefectDto;
import com.visionguard.backend.dto.InspectionDetail;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class ReportTestData {
    public static final UUID ID = UUID.fromString("00000000-0000-4000-8000-000000000001");
    public static final Instant GENERATED = Instant.parse("2026-12-04T14:30:00Z");
    private ReportTestData() { }

    public static InspectionDetail inspection(PreliminaryStatus status, Severity severity, String imagePath) {
        var defects = status == PreliminaryStatus.DEFECTS_DETECTED ? List.of(defect(severity)) : List.<DefectDto>of();
        return new InspectionDetail(ID, "CAJA-Ñ-001", Instant.parse("2026-12-04T02:00:00Z"), status,
                defects, severity, "Descripción: cartón húmedo; revisar la unión y el embalaje.",
                List.of("Revisión humana del empaque y su contenido."), imagePath, "proveedor/modelo-de-prueba");
    }

    public static DefectDto defect(Severity severity) {
        return new DefectDto(DefectDto.Type.TEAR, severity, "Esquina superior derecha", "Rotura visible en la unión del cartón.");
    }
}
