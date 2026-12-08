package com.visionguard.backend.assistant;

import com.visionguard.backend.service.InspectionException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import java.time.temporal.ChronoUnit;
import static com.visionguard.backend.assistant.AssistantContracts.*;

@Component
public class AssistantValidation {
    private final AssistantProperties limits;
    public AssistantValidation(AssistantProperties limits) { this.limits = limits; }
    public void request(Request request) {
        if (request == null || request.question() == null || request.question().isBlank()
                || request.question().length() > limits.getMaxQuestionLength()) throw invalid();
        if (request.history() != null) {
            if (request.history().size() > limits.getMaxHistoryMessages()) throw invalid();
            for (var message : request.history()) {
                if (message == null || !("user".equals(message.role()) || "assistant".equals(message.role()))
                        || message.content() == null || message.content().isBlank()
                        || message.content().length() > limits.getMaxQuestionLength()) throw invalid();
            }
        }
        if (request.context() != null) {
            if (request.context().version() != 1) throw invalid();
            plan(request.context().plan());
        }
    }
    public Plan plan(Plan p) {
        if (p == null || p.intent() == null || p.filters() == null || p.dates() == null
                || p.dates().range() == null || p.presentation() == null || p.followUp() == null || p.limit() == null
                || p.limit() < 1 || p.limit() > limits.getMaxRelatedInspections()) throw invalid();
        var f = p.filters();
        if (f.boxId() != null && (f.boxId().isBlank() || f.boxId().length() > 255
                || f.boxId().chars().anyMatch(Character::isISOControl))) throw invalid();
        if (f.decisions() == null || f.decisions().size() > Decision.values().length
                || f.decisions().stream().anyMatch(java.util.Objects::isNull)
                || f.decisions().stream().distinct().count() != f.decisions().size()) throw invalid();
        if (f.productType() != null && f.defectType() != null && !f.productType().defects().contains(f.defectType())) throw invalid();
        if (p.intent() == Intent.PRODUCT_COMPARISON && f.productType() != null) throw invalid();
        var d = p.dates();
        if (d.range() == Range.LAST_DAYS) {
            if (d.days() == null || d.days() < 1 || d.days() > limits.getMaxRangeDays()) throw invalid();
        } else if (d.days() != null) throw invalid();
        if (d.range() == Range.CUSTOM) {
            if (d.from() == null || d.to() == null || d.from().getYear() < 2000 || d.to().getYear() > 2100
                    || d.from().isAfter(d.to()) || ChronoUnit.DAYS.between(d.from(), d.to()) >= limits.getMaxRangeDays()) throw invalid();
        } else if (d.from() != null || d.to() != null) throw invalid();
        if (!p.followUp() && p.intent() == Intent.INSPECTION_DETAIL && f.inspectionId() == null && f.boxId() == null) throw invalid();
        if (!p.followUp() && p.intent() == Intent.PERIOD_COMPARISON && d.range() == Range.ALL_TIME) throw invalid();
        if (p.knowledge()!=null && (p.knowledge().query()==null || p.knowledge().query().isBlank() || p.knowledge().query().length()>2000
                || p.knowledge().documentIds()==null || p.knowledge().documentIds().size()>5
                || p.knowledge().documentIds().stream().anyMatch(java.util.Objects::isNull)
                || p.knowledge().documentIds().stream().distinct().count()!=p.knowledge().documentIds().size())) throw invalid();
        return p;
    }
    public static InspectionException invalid() {
        return new InspectionException(HttpStatus.BAD_REQUEST, "ASSISTANT_INVALID_REQUEST",
                "La pregunta, el contexto o los filtros del asistente no son válidos o superan los límites permitidos.");
    }
}
