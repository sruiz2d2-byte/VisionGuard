package com.visionguard.backend.dto;

import java.time.Instant;
import com.visionguard.backend.product.ProductType;
import java.util.List;
import java.util.UUID;

public record InspectionDetail(UUID inspectionId, String boxId, Instant analyzedAt,
                               AnalysisResult.PreliminaryStatus preliminaryStatus,
                               List<DefectDto> defects, AnalysisResult.Severity estimatedSeverity,
                               String description, List<String> recommendations, String imagePath, String aiModel, ProductType productType) {
    public InspectionDetail(UUID inspectionId, String boxId, Instant analyzedAt,
                               AnalysisResult.PreliminaryStatus preliminaryStatus,
                               List<DefectDto> defects, AnalysisResult.Severity estimatedSeverity,
                               String description, List<String> recommendations, String imagePath, String aiModel) {
        this(inspectionId, boxId, analyzedAt, preliminaryStatus, defects, estimatedSeverity, description, recommendations, imagePath, aiModel, ProductType.BOX);
    }
    @com.fasterxml.jackson.annotation.JsonProperty("productId")
    public String productId() { return boxId; }
}
