package com.visionguard.backend.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

public record InspectionStatsResponse(long totalInspections, long noVisibleDefects, long defectsDetected,
                                      long notEvaluable, long totalDefects,
                                      Map<AnalysisResult.Severity, Long> inspectionsBySeverity,
                                      Map<DefectDto.Type, Long> defectsByType,
                                      BigDecimal defectivePercentage, List<DailyCount> dailyEvolution) {
    public record DailyCount(LocalDate date, long totalInspections) { }
}
