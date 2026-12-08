package com.visionguard.backend.assistant;

import org.springframework.stereotype.Service;
import com.visionguard.backend.product.ProductType;
import java.time.Clock;
import java.util.List;
import static com.visionguard.backend.assistant.AssistantContracts.*;

@Service
public class AssistantService {
    private static final org.slf4j.Logger LOG=org.slf4j.LoggerFactory.getLogger(AssistantService.class);
    private final AssistantValidation validation;
    private final AssistantInterpreter interpreter;
    private final AssistantDataService data;
    private final AssistantAnswerService answers;
    private final Clock clock;
    private final org.springframework.beans.factory.ObjectProvider<com.visionguard.backend.knowledge.RagAssistantService> rag;
    public AssistantService(AssistantValidation validation, AssistantInterpreter interpreter, AssistantDataService data,
                            AssistantAnswerService answers, Clock clock, org.springframework.beans.factory.ObjectProvider<com.visionguard.backend.knowledge.RagAssistantService> rag) {
        this.validation = validation; this.interpreter = interpreter; this.data = data; this.answers = answers; this.clock = clock;
        this.rag=rag;
    }
    public Response query(Request request) {
        long started=System.nanoTime();
        String queryId=java.util.UUID.randomUUID().toString();
        try (var ignored=org.slf4j.MDC.putCloseable(com.visionguard.backend.service.ProviderDiagnostics.QUERY_ID,queryId)) {
            return executeQuery(request);
        } finally {
            LOG.info("ASSISTANT_QUERY_END queryId={} elapsedMs={}",queryId,
                    com.visionguard.backend.service.ProviderDiagnostics.elapsedMillis(started));
        }
    }
    private Response executeQuery(Request request) {
        validation.request(request);
        Plan plan = interpreter.interpret(request);
        if (Boolean.TRUE.equals(plan.followUp())) {
            if (request.context() == null) plan = new Plan(Intent.CLARIFICATION, Filters.empty(), Dates.all(), 1, Presentation.SUMMARY);
            else plan = followUp(plan, request.context().plan(), request.question());
        }
        validation.plan(plan);
        if ((plan.intent() == Intent.INSPECTION_DETAIL && plan.filters().boxId() == null && plan.filters().inspectionId() == null)
                || (plan.intent() == Intent.PERIOD_COMPARISON && plan.dates().range() == Range.ALL_TIME))
            plan = new Plan(Intent.CLARIFICATION, Filters.empty(), Dates.all(), 1, Presentation.SUMMARY);
        if (plan.intent() == Intent.CLARIFICATION || plan.intent() == Intent.OUT_OF_SCOPE) {
            return new Response(plan.intent() == Intent.CLARIFICATION
                    ? "Indica el producto, el periodo o los filtros a los que te refieres para consultar los registros correctos."
                    : "Puedo consultar inspecciones, defectos, decisiones y manuales cargados en VisionGuard. El asistente es de solo lectura; no modifica decisiones ni analiza fotografías.",
                    plan.intent(), null, List.of(), List.of(), Filters.empty(), null, request.context(), List.of(), null, clock.instant());
        }
        if (plan.intent()==Intent.DOCUMENT_QUERY || plan.intent()==Intent.HYBRID_QUERY) {
            // An exclusive defect category is also an unambiguous product reference.
            // This preserves legacy BOX manual questions such as "manual sobre roturas".
            var f = plan.filters();
            if (f.productType() == null && f.defectType() != null) {
                var owners = java.util.Arrays.stream(ProductType.values()).filter(product -> product.defects().contains(f.defectType())).toList();
                if (owners.size() == 1) {
                    var scoped = new Filters(f.boxId(),f.inspectionId(),f.status(),f.severity(),f.defectType(),f.defectSeverity(),f.decisions(),f.expired(),owners.getFirst());
                    plan = validation.plan(new Plan(plan.intent(),scoped,plan.dates(),plan.limit(),plan.presentation(),plan.followUp(),plan.knowledge()));
                }
            }
            var service=rag.getIfAvailable();
            if (service==null) throw com.visionguard.backend.knowledge.KnowledgeErrors.error(503,"RAG_DISABLED","RAG no está disponible en este entorno.");
            return service.query(request.question(),plan);
        }
        return answers.explain(plan, data.execute(plan));
    }
    public Response overview() {
        var plan = new Plan(Intent.QUALITY_OVERVIEW, Filters.empty(), new Dates(Range.LAST_DAYS, 7, null, null), 1, Presentation.SUMMARY);
        return answers.explain(plan, data.execute(plan));
    }
    private Plan followUp(Plan next, Plan previous, String question) {
        var n = next.filters(); var p = previous.filters();
        boolean changedProduct = n.productType() != null && n.productType() != p.productType();
        var filters = new Filters(n.boxId() == null ? (n.inspectionId() == null ? p.boxId() : null) : n.boxId(),
                n.inspectionId() == null ? (n.boxId() == null ? p.inspectionId() : null) : n.inspectionId(), n.status() == null ? p.status() : n.status(),
                n.severity() == null ? p.severity() : n.severity(), n.defectType() == null ? (changedProduct ? null : p.defectType()) : n.defectType(),
                n.defectSeverity() == null ? p.defectSeverity() : n.defectSeverity(),
                n.decisions().isEmpty() ? p.decisions() : n.decisions(), n.expired() == null ? p.expired() : n.expired(), n.productType() == null ? p.productType() : n.productType());
        Knowledge knowledge=next.knowledge();
        if (knowledge==null && (next.intent()==Intent.DOCUMENT_QUERY || next.intent()==Intent.HYBRID_QUERY))
            // Preserve explicit document scope, but do not search using an obsolete question.
            knowledge=new Knowledge(question,changedProduct || previous.knowledge()==null?List.of():previous.knowledge().documentIds());
        return validation.plan(new Plan(next.intent(), filters, next.dates().range() == Range.ALL_TIME ? previous.dates() : next.dates(),
                next.limit(), next.presentation(), true,knowledge));
    }
}
