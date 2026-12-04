package com.visionguard.backend.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;

/** Solo contiene datos inferidos de la fotografía; el servidor añade el ID y la fecha. */
public record AnalysisResult(
        @NotNull PreliminaryStatus preliminaryStatus,
        @NotNull @Size(max = 30) List<@NotNull @Valid DefectDto> defects,
        @NotNull Severity estimatedSeverity,
        @NotBlank @Size(max = 3000) String description,
        @NotEmpty @Size(max = 15) List<@NotBlank @Size(max = 1000) String> recommendations) {

    public enum PreliminaryStatus {
        NO_VISIBLE_DEFECTS, DEFECTS_DETECTED, NOT_EVALUABLE
    }

    // El orden permite comprobar que la gravedad global coincide con el defecto más grave.
    public enum Severity {
        NONE, LOW, MEDIUM, HIGH, UNKNOWN
    }
}
