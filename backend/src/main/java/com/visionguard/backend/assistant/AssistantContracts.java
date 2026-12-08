package com.visionguard.backend.assistant;

import com.visionguard.backend.product.ProductType;

import com.visionguard.backend.dto.AnalysisResult.PreliminaryStatus;
import com.visionguard.backend.dto.AnalysisResult.Severity;
import com.visionguard.backend.dto.DefectDto.Type;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Closed, versionable contract. There is deliberately no SQL, URL or tool field. */
public final class AssistantContracts {
    private AssistantContracts() { }
    public enum Intent {
        INSPECTION_COUNT, INSPECTION_SEARCH, INSPECTION_DETAIL, INSPECTION_STATUS_BREAKDOWN,
        SEVERITY_BREAKDOWN, DEFECT_COUNT, DEFECT_TYPE_BREAKDOWN, DEFECT_SEARCH,
        DECISION_COUNT, DECISION_BREAKDOWN, DECISION_SEARCH, PERIOD_COMPARISON, QUALITY_OVERVIEW,
        CLARIFICATION, OUT_OF_SCOPE, DOCUMENT_QUERY, HYBRID_QUERY, PRODUCT_COMPARISON
    }
    public enum Decision { WAITING_NOTIFICATION, PENDING, ACCEPTED, REJECTED, AUTO_REJECTED, NOT_REQUIRED, NOT_REGISTERED }
    public enum Range { ALL_TIME, TODAY, YESTERDAY, THIS_WEEK, LAST_WEEK, THIS_MONTH, LAST_MONTH, LAST_DAYS, CUSTOM }
    public enum Presentation { SUMMARY, TREND, RECOMMENDATIONS }
    public record Filters(String boxId, UUID inspectionId, PreliminaryStatus status, Severity severity,
                          Type defectType, Severity defectSeverity, List<Decision> decisions, Boolean expired, ProductType productType) {
        public Filters(String boxId, UUID inspectionId, PreliminaryStatus status, Severity severity,
                       Type defectType, Severity defectSeverity, List<Decision> decisions, Boolean expired) {
            this(boxId, inspectionId, status, severity, defectType, defectSeverity, decisions, expired, null);
        }
        public static Filters empty() { return new Filters(null, null, null, null, null, null, List.of(), null); }
    }
    public record Dates(Range range, Integer days, LocalDate from, LocalDate to) {
        public static Dates all() { return new Dates(Range.ALL_TIME, null, null, null); }
    }
    public record Knowledge(String query, List<UUID> documentIds) { }
    public record Plan(Intent intent, Filters filters, Dates dates, Integer limit, Presentation presentation, Boolean followUp, Knowledge knowledge) {
        public Plan(Intent intent, Filters filters, Dates dates, Integer limit, Presentation presentation, Boolean followUp) {
            this(intent, filters, dates, limit, presentation, followUp, null);
        }
        public Plan(Intent intent, Filters filters, Dates dates, Integer limit, Presentation presentation) {
            this(intent, filters, dates, limit, presentation, false);
        }
    }
    public record Context(int version, Plan plan) { }
    public record Message(String role, String content) { }
    public record Request(String question, Context context, List<Message> history) { }
    public record Period(Instant from, Instant toExclusive, String label, String timeZone) { }
    public record Metric(String key, String label, BigDecimal value, String unit) { }
    public record Point(String key, String label, long value) { }
    public record Visualization(String type, String title, List<Point> points) { }
    public record RelatedInspection(UUID inspectionId, String boxId, Instant analyzedAt, PreliminaryStatus preliminaryStatus,
                                    Severity estimatedSeverity, Decision decision, List<Type> defectTypes,
                                    String description, List<String> recommendations, ProductType productType) {
        public RelatedInspection(UUID inspectionId, String boxId, Instant analyzedAt, PreliminaryStatus preliminaryStatus,
                Severity estimatedSeverity, Decision decision, List<Type> defectTypes, String description, List<String> recommendations) {
            this(inspectionId, boxId, analyzedAt, preliminaryStatus, estimatedSeverity, decision, defectTypes, description, recommendations,
                    ProductType.BOX);
        }
    }
    public record Comparison(Period period, Map<String, BigDecimal> metrics, Map<String, Long> defects,
                             BigDecimal defectChangePercentage) { }
    public enum SourceKind { INSPECTIONS, DOCUMENTS, HYBRID, NONE }
    public record Response(String answer, Intent intent, Visualization visualization, List<Metric> metrics,
                           List<RelatedInspection> relatedInspections, Filters appliedFilters, Period period,
                           Context context, List<String> warnings, Comparison comparison, Instant generatedAt,
                           List<com.visionguard.backend.knowledge.KnowledgeContracts.Source> sources, SourceKind sourceKind) {
        public Response(String answer, Intent intent, Visualization visualization, List<Metric> metrics,
                        List<RelatedInspection> relatedInspections, Filters appliedFilters, Period period,
                        Context context, List<String> warnings, Comparison comparison, Instant generatedAt) {
            this(answer,intent,visualization,metrics,relatedInspections,appliedFilters,period,context,warnings,comparison,generatedAt,
                    List.of(),intent==Intent.CLARIFICATION || intent==Intent.OUT_OF_SCOPE?SourceKind.NONE:SourceKind.INSPECTIONS);
        }
    }
}
