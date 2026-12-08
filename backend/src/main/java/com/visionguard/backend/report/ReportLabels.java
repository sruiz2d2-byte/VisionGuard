package com.visionguard.backend.report;

import com.visionguard.backend.dto.AnalysisResult.PreliminaryStatus;
import com.visionguard.backend.dto.AnalysisResult.Severity;
import com.visionguard.backend.dto.DefectDto.Type;

import java.awt.Color;

final class ReportLabels {
    private ReportLabels() { }

    static String status(PreliminaryStatus status) {
        return switch (status) {
            case NO_VISIBLE_DEFECTS -> "Sin defectos visibles";
            case DEFECTS_DETECTED -> "Defectos detectados";
            case NOT_EVALUABLE -> "No evaluable";
        };
    }

    static String severity(Severity severity) {
        return switch (severity) {
            case NONE -> "Sin gravedad";
            case LOW -> "Baja";
            case MEDIUM -> "Media";
            case HIGH -> "Alta";
            case UNKNOWN -> "No determinada";
        };
    }

    static String defect(Type type) {
        return switch (type) {
            case DENT -> "Abolladura";
            case TEAR -> "Rotura";
            case DEFORMATION -> "Deformación";
            case OPEN_PACKAGING -> "Embalaje abierto";
            case LABEL_ISSUE -> "Problema de etiqueta";
            case INSULATION_DAMAGE -> "Aislamiento dañado";
            case EXPOSED_WIRES -> "Conductores expuestos";
            case CONNECTOR_DAMAGE -> "Conector dañado";
            case STRAIN_RELIEF_DAMAGE -> "Unión cable-conector dañada";
            case VISIBLE_CORROSION -> "Corrosión visible";
            case CABLE_CUT -> "Cable cortado";
        };
    }

    static Color severityColor(Severity severity) {
        return switch (severity) {
            case NONE -> new Color(21, 128, 61);
            case LOW -> new Color(37, 99, 235);
            case MEDIUM -> new Color(161, 98, 7);
            case HIGH -> new Color(185, 28, 28);
            case UNKNOWN -> new Color(71, 85, 105);
        };
    }
}
