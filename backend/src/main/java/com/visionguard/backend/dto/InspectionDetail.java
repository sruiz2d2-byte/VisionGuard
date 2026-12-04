package com.visionguard.backend.dto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record InspectionDetail(UUID inspectionId, String boxId, Instant analyzedAt,
                               AnalysisResult.PreliminaryStatus preliminaryStatus,
                               List<DefectDto> defects, AnalysisResult.Severity estimatedSeverity,
                               String description, List<String> recommendations, String imagePath, String aiModel) {
}
