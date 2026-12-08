package com.visionguard.backend.dto;

import com.visionguard.backend.decision.DecisionLookup;
import com.visionguard.backend.decision.DecisionStatus;

import java.time.Instant;
import com.visionguard.backend.product.ProductType;
import java.util.UUID;

public record InspectionSummary(UUID inspectionId, String boxId, Instant analyzedAt,
                                AnalysisResult.PreliminaryStatus preliminaryStatus,
                                AnalysisResult.Severity estimatedSeverity, String imagePath, String aiModel,
                                DecisionLookup.Availability decisionAvailability, DecisionStatus decisionStatus, ProductType productType) {
    public InspectionSummary(UUID inspectionId, String boxId, Instant analyzedAt,
                                AnalysisResult.PreliminaryStatus preliminaryStatus,
                                AnalysisResult.Severity estimatedSeverity, String imagePath, String aiModel,
                                DecisionLookup.Availability decisionAvailability, DecisionStatus decisionStatus) {
        this(inspectionId, boxId, analyzedAt, preliminaryStatus, estimatedSeverity, imagePath, aiModel, decisionAvailability, decisionStatus, ProductType.BOX);
    }
    @com.fasterxml.jackson.annotation.JsonProperty("productId")
    public String productId() { return boxId; }
}
