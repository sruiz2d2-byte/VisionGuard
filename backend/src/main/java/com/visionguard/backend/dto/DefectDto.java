package com.visionguard.backend.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record DefectDto(
        @NotNull Type type,
        @NotNull AnalysisResult.Severity estimatedSeverity,
        @NotBlank @Size(max = 300) String approximateLocation,
        @NotBlank @Size(max = 1500) String description) {

    public enum Type {
        DENT, TEAR, DEFORMATION, OPEN_PACKAGING, LABEL_ISSUE,
        INSULATION_DAMAGE, EXPOSED_WIRES, CONNECTOR_DAMAGE, STRAIN_RELIEF_DAMAGE, VISIBLE_CORROSION, CABLE_CUT
    }
}
