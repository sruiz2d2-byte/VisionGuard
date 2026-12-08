package com.visionguard.backend.dto;

import java.time.Instant;
import com.visionguard.backend.product.ProductType;
import java.util.List;
import java.util.UUID;

public record InspectionResponse(
        UUID inspectionId,
        String boxId,
        Instant analyzedAt,
        AnalysisResult.PreliminaryStatus preliminaryStatus,
        List<DefectDto> defects,
        AnalysisResult.Severity estimatedSeverity,
        String description,
        List<String> recommendations,
        String imagePath, ProductType productType) {
    public InspectionResponse(
        UUID inspectionId,
        String boxId,
        Instant analyzedAt,
        AnalysisResult.PreliminaryStatus preliminaryStatus,
        List<DefectDto> defects,
        AnalysisResult.Severity estimatedSeverity,
        String description,
        List<String> recommendations,
        String imagePath) {
        this(inspectionId, boxId, analyzedAt, preliminaryStatus, defects, estimatedSeverity, description, recommendations, imagePath, ProductType.BOX);
    }
    @com.fasterxml.jackson.annotation.JsonProperty("productId")
    public String productId() { return boxId; }
}
