package com.visionguard.backend.assistant;

import org.springframework.stereotype.Service;
import java.time.Clock;
import java.util.List;
import static com.visionguard.backend.assistant.AssistantContracts.*;

@Service
public class AssistantService {
    private final AssistantValidation validation;
    private final AssistantInterpreter interpreter;
    private final AssistantDataService data;
    private final AssistantAnswerService answers;
    private final Clock clock;
    public AssistantService(AssistantValidation validation, AssistantInterpreter interpreter, AssistantDataService data,
                            AssistantAnswerService answers, Clock clock) {
        this.validation = validation; this.interpreter = interpreter; this.data = data; this.answers = answers; this.clock = clock;
    }
    public Response query(Request request) {
        validation.request(request);
        Plan plan = interpreter.interpret(request);
        if (Boolean.TRUE.equals(plan.followUp())) {
            if (request.context() == null) plan = new Plan(Intent.CLARIFICATION, Filters.empty(), Dates.all(), 1, Presentation.SUMMARY);
            else plan = followUp(plan, request.context().plan());
        }
        if ((plan.intent() == Intent.INSPECTION_DETAIL && plan.filters().boxId() == null && plan.filters().inspectionId() == null)
                || (plan.intent() == Intent.PERIOD_COMPARISON && plan.dates().range() == Range.ALL_TIME))
            plan = new Plan(Intent.CLARIFICATION, Filters.empty(), Dates.all(), 1, Presentation.SUMMARY);
        if (plan.intent() == Intent.CLARIFICATION || plan.intent() == Intent.OUT_OF_SCOPE) {
            return new Response(plan.intent() == Intent.CLARIFICATION
                    ? "Indica la caja, el periodo o los filtros a los que te refieres para consultar los registros correctos."
                    : "Puedo consultar inspecciones, defectos y decisiones de VisionGuard. El asistente es de solo lectura y no modifica decisiones ni consulta documentos o fotografías.",
                    plan.intent(), null, List.of(), List.of(), Filters.empty(), null, request.context(), List.of(), null, clock.instant());
        }
        return answers.explain(plan, data.execute(plan));
    }
    public Response overview() {
        var plan = new Plan(Intent.QUALITY_OVERVIEW, Filters.empty(), new Dates(Range.LAST_DAYS, 7, null, null), 1, Presentation.SUMMARY);
        return answers.explain(plan, data.execute(plan));
    }
    private Plan followUp(Plan next, Plan previous) {
        var n = next.filters(); var p = previous.filters();
        var filters = new Filters(n.boxId() == null ? (n.inspectionId() == null ? p.boxId() : null) : n.boxId(),
                n.inspectionId() == null ? (n.boxId() == null ? p.inspectionId() : null) : n.inspectionId(), n.status() == null ? p.status() : n.status(),
                n.severity() == null ? p.severity() : n.severity(), n.defectType() == null ? p.defectType() : n.defectType(),
                n.defectSeverity() == null ? p.defectSeverity() : n.defectSeverity(),
                n.decisions().isEmpty() ? p.decisions() : n.decisions(), n.expired() == null ? p.expired() : n.expired());
        return validation.plan(new Plan(next.intent(), filters, next.dates().range() == Range.ALL_TIME ? previous.dates() : next.dates(),
                next.limit(), next.presentation(), true));
    }
}
