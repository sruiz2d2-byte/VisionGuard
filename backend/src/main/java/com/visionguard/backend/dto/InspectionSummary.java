package com.visionguard.backend.dto;

import java.time.Instant;
import java.util.UUID;

public record InspectionSummary(UUID inspectionId, String boxId, Instant analyzedAt,
                                AnalysisResult.PreliminaryStatus preliminaryStatus,
                                AnalysisResult.Severity estimatedSeverity, String imagePath, String aiModel) {
}
