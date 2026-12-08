package com.visionguard.backend.knowledge;

import com.visionguard.backend.assistant.*;
import org.springframework.stereotype.Service;
import java.time.Clock;
import java.util.*;
import java.util.concurrent.Semaphore;
import static com.visionguard.backend.assistant.AssistantContracts.*;

@Service
public class RagAssistantService {
    private final RagSettings settings; private final DocumentRetrievalService retrieval; private final GroundedAnswerService grounded;
    private final AssistantDataService data; private final AssistantAnswerService answers; private final Clock clock; private final Semaphore permits;
    public RagAssistantService(RagSettings settings,DocumentRetrievalService retrieval,GroundedAnswerService grounded,
            AssistantDataService data,AssistantAnswerService answers,Clock clock) {
        this.settings=settings; this.retrieval=retrieval; this.grounded=grounded; this.data=data; this.answers=answers; this.clock=clock;
        permits=new Semaphore(settings.maxConcurrentQueries());
    }
    public Response query(String question,Plan plan) {
        settings.requireModel();
        if (!permits.tryAcquire()) throw KnowledgeErrors.busy();
        try {
            String query=plan.knowledge()==null?question:plan.knowledge().query();
            var documents=plan.knowledge()==null?List.<UUID>of():plan.knowledge().documentIds();
            Response inspections=null;
            if (plan.intent()==Intent.HYBRID_QUERY) {
                var safe=new Plan(Intent.INSPECTION_SEARCH,plan.filters(),plan.dates(),plan.limit(),Presentation.SUMMARY);
                inspections=answers.explainHybrid(safe,data.execute(safe));
            }
            var scope=retrieval.retrieveScoped(query,documents,plan.filters().productType());
            var evidence=scope.evidence();
            var result=grounded.answer(query,evidence);
            if (!scope.hasCompatibleManual() && plan.filters().productType() != null)
                result = new KnowledgeContracts.GroundedAnswer(GroundedAnswerService.NO_EVIDENCE + " No hay un manual cargado y compatible de "
                        + plan.filters().productType().label() + " disponible en el índice para esta consulta.",
                        List.of(), result.warnings());
            if (plan.filters().productType() == null)
                result = new KnowledgeContracts.GroundedAnswer("Alcance documental: documentación GENERAL aplicable a ambos productos. " + result.answer(), result.sources(), result.warnings());
            var warnings=new ArrayList<>(result.warnings());
            if (inspections!=null) {
                warnings.addAll(inspections.warnings());
                warnings.add("Las inspecciones son posibles casos para revisión humana. No se ha determinado incumplimiento documental ni se ha cambiado ninguna decisión de calidad.");
                String answer=inspections.answer()+"\n\n"+result.answer();
                if (!result.sources().isEmpty()) answer+="\n\nEstos conteos no determinan el cumplimiento de los criterios del manual.";
                return new Response(answer,plan.intent(),
                        inspections.visualization(),inspections.metrics(),inspections.relatedInspections(),plan.filters(),inspections.period(),new Context(1,plan),
                        List.copyOf(warnings),inspections.comparison(),clock.instant(),result.sources(),SourceKind.HYBRID);
            }
            return new Response(result.answer(),plan.intent(),null,List.of(),List.of(),plan.filters(),null,new Context(1,plan),
                    List.copyOf(warnings),null,clock.instant(),result.sources(),SourceKind.DOCUMENTS);
        } finally { permits.release(); }
    }
}
