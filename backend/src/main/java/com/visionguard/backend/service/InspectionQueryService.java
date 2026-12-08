package com.visionguard.backend.service;

import com.visionguard.backend.product.ProductType;

import com.visionguard.backend.dto.*;
import com.visionguard.backend.dto.AnalysisResult.PreliminaryStatus;
import com.visionguard.backend.dto.AnalysisResult.Severity;
import com.visionguard.backend.entity.InspectionEntity;
import com.visionguard.backend.decision.DecisionLookup;
import com.visionguard.backend.decision.DecisionStatus;
import com.visionguard.backend.notification.NotificationPolicy;
import com.visionguard.backend.repository.DefectRepository;
import com.visionguard.backend.repository.InspectionRepository;
import jakarta.persistence.criteria.Predicate;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.UUID;
import java.util.Map;
import java.util.stream.Collectors;

@Service
@Transactional(readOnly = true)
public class InspectionQueryService {
    private final InspectionRepository inspections;
    private final DefectRepository defects;
    private final NotificationPolicy notificationPolicy;

    public InspectionQueryService(InspectionRepository inspections, DefectRepository defects, NotificationPolicy notificationPolicy) {
        this.inspections = inspections;
        this.defects = defects;
        this.notificationPolicy = notificationPolicy;
    }

    public InspectionPageResponse history(int page, int size, String boxId, String status, String severity,
                                           String from, String to) {
        return history(page, size, boxId, status, severity, from, to, null);
    }
    public InspectionPageResponse history(int page, int size, String boxId, String status, String severity,
                                         String from, String to, String productType) {
        var product = ProductType.parse(productType);
        var filter = InspectionQueryParameters.history(page, size, boxId, status, severity, from, to);
        var pageable = PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "analyzedAt", "id"));
        var spec = specification(filter);
        if (product != null) spec = spec.and((root, query, builder) -> builder.equal(root.get("productType"), product));
        var result = inspections.findAll(spec, pageable);
        // Una consulta adicional para toda la página; no se accede a defects ni hay consultas por fila.
        Map<UUID, DecisionStatus> decisions = result.isEmpty() ? Map.of()
                : inspections.findDecisionStates(result.getContent().stream().map(InspectionEntity::getId).toList()).stream()
                .collect(Collectors.toMap(state -> UUID.fromString(state.getInspectionId()),
                        state -> DecisionStatus.valueOf(state.getStatus())));
        var content = result.getContent().stream().map(i -> new InspectionSummary(i.getId(), i.getBoxId(),
                i.getAnalyzedAt(), i.getPreliminaryStatus(), i.getEstimatedSeverity(), i.getImagePath(), i.getAiModel(),
                decisions.containsKey(i.getId()) ? DecisionLookup.Availability.REGISTERED
                        : notificationPolicy.requiresAlert(i.getPreliminaryStatus(), i.getEstimatedSeverity())
                        ? DecisionLookup.Availability.NOT_REGISTERED : DecisionLookup.Availability.NOT_REQUIRED,
                decisions.get(i.getId()), i.getProductType())).toList();
        return new InspectionPageResponse(content, page, size, result.getTotalElements(), result.getTotalPages(),
                result.isFirst(), result.isLast());
    }

    public InspectionDetail detail(UUID id) {
        var inspection = inspections.findDetailById(id).orElseThrow(this::notFound);
        var defectDtos = inspection.getDefects().stream().sorted(Comparator.comparing(d -> d.getId()))
                .map(d -> new DefectDto(d.getType(), d.getEstimatedSeverity(), d.getApproximateLocation(), d.getDescription()))
                .toList();
        return new InspectionDetail(inspection.getId(), inspection.getBoxId(), inspection.getAnalyzedAt(),
                inspection.getPreliminaryStatus(), defectDtos, inspection.getEstimatedSeverity(),
                inspection.getDescription(), List.copyOf(inspection.getRecommendations()),
                inspection.getImagePath(), inspection.getAiModel(), inspection.getProductType());
    }

    /** Devuelve un valor independiente de JPA antes de llamar a Storage. */
    public String imagePath(UUID id) {
        var inspection = inspections.findById(id).orElseThrow(this::notFound);
        if (inspection.getImagePath() == null || inspection.getImagePath().isBlank()) {
            throw new InspectionException(HttpStatus.NOT_FOUND, "IMAGE_NOT_FOUND",
                    "La inspección no tiene una fotografía asociada.");
        }
        return inspection.getImagePath();
    }

    // Las tres agregaciones observan la misma instantánea sin bloquear la escritura de inspecciones.
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public InspectionStatsResponse stats(String from, String to) {
        return stats(from, to, null);
    }
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public InspectionStatsResponse stats(String from, String to, String productType) {
        var product = ProductType.parse(productType);
        var range = InspectionQueryParameters.dates(from, to);
        var byStatus = new EnumMap<PreliminaryStatus, Long>(PreliminaryStatus.class);
        var bySeverity = new EnumMap<Severity, Long>(Severity.class);
        var byType = new EnumMap<DefectDto.Type, Long>(DefectDto.Type.class);
        for (var status : PreliminaryStatus.values()) { byStatus.put(status, 0L); }
        for (var severity : Severity.values()) { bySeverity.put(severity, 0L); }
        for (var type : DefectDto.Type.values()) { if (product == null || product.defects().contains(type)) byType.put(type, 0L); }
        for (var count : (product == null ? inspections.countByStatusAndSeverity(range.from(), range.to()) : inspections.countByStatusAndSeverity(range.from(), range.to(), product.name()))) {
            byStatus.merge(PreliminaryStatus.valueOf(count.getPreliminaryStatus()), count.getTotal(), Long::sum);
            bySeverity.merge(Severity.valueOf(count.getEstimatedSeverity()), count.getTotal(), Long::sum);
        }
        for (var count : (product == null ? defects.countByType(range.from(), range.to()) : defects.countByType(range.from(), range.to(), product.name()))) {
            byType.put(DefectDto.Type.valueOf(count.getType()), count.getTotal());
        }
        long clean = byStatus.get(PreliminaryStatus.NO_VISIBLE_DEFECTS);
        long damaged = byStatus.get(PreliminaryStatus.DEFECTS_DETECTED);
        long unknown = byStatus.get(PreliminaryStatus.NOT_EVALUABLE);
        long evaluable = clean + damaged;
        var percentage = evaluable == 0 ? BigDecimal.ZERO.setScale(2)
                : BigDecimal.valueOf(damaged).multiply(BigDecimal.valueOf(100))
                .divide(BigDecimal.valueOf(evaluable), 2, RoundingMode.HALF_UP);
        var daily = (product == null ? inspections.countDaily(range.from(), range.to()) : inspections.countDaily(range.from(), range.to(), product.name())).stream()
                // ISO evita que un JDBC DATE sea reinterpretado con la zona horaria de la JVM.
                .map(count -> new InspectionStatsResponse.DailyCount(LocalDate.parse(count.getDay()), count.getTotal())).toList();
        return new InspectionStatsResponse(clean + damaged + unknown, clean, damaged, unknown,
                byType.values().stream().mapToLong(Long::longValue).sum(), bySeverity, byType, percentage, daily);
    }

    private Specification<InspectionEntity> specification(InspectionQueryParameters.Filter filter) {
        return (root, query, builder) -> {
            var predicates = new ArrayList<Predicate>();
            if (filter.boxId() != null) { predicates.add(builder.equal(root.get("boxId"), filter.boxId())); }
            if (filter.preliminaryStatus() != null) {
                predicates.add(builder.equal(root.get("preliminaryStatus"), filter.preliminaryStatus()));
            }
            if (filter.estimatedSeverity() != null) {
                predicates.add(builder.equal(root.get("estimatedSeverity"), filter.estimatedSeverity()));
            }
            if (filter.dates().from() != null) {
                predicates.add(builder.greaterThanOrEqualTo(root.get("analyzedAt"), filter.dates().from()));
            }
            if (filter.dates().to() != null) {
                predicates.add(builder.lessThanOrEqualTo(root.get("analyzedAt"), filter.dates().to()));
            }
            return builder.and(predicates.toArray(Predicate[]::new));
        };
    }

    private InspectionException notFound() {
        return new InspectionException(HttpStatus.NOT_FOUND, "INSPECTION_NOT_FOUND", "La inspección no existe.");
    }
}
