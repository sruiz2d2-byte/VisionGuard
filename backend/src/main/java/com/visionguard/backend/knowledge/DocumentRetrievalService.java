package com.visionguard.backend.knowledge;

import org.springframework.stereotype.Service;
import java.util.*;
import static com.visionguard.backend.knowledge.KnowledgeContracts.*;

@Service
public class DocumentRetrievalService {
    private static final org.slf4j.Logger LOG=org.slf4j.LoggerFactory.getLogger(DocumentRetrievalService.class);
    private final RagSettings settings; private final KnowledgeRepository repository; private final EmbeddingService embeddings;
    public DocumentRetrievalService(RagSettings settings,KnowledgeRepository repository,EmbeddingService embeddings) { this.settings=settings; this.repository=repository; this.embeddings=embeddings; }
    public List<Evidence> retrieve(String question,List<UUID> documentIds) {
        settings.requireModel();
        if (question==null || question.isBlank() || question.length()>2000 || documentIds==null || documentIds.size()>5 || documentIds.stream().anyMatch(Objects::isNull))
            throw KnowledgeErrors.error(400,"INVALID_RAG_QUERY","La pregunta o el filtro documental supera los límites permitidos.");
        try { return retrieveReady(question,documentIds); }
        catch (org.springframework.dao.DataAccessException | org.springframework.transaction.TransactionException ex) {
            throw KnowledgeErrors.error(503,"KNOWLEDGE_DATABASE_UNAVAILABLE","No se pudo consultar el índice documental. Revisa la migración 010, el esquema de pgvector y los permisos del backend.");
        }
    }
    private List<Evidence> retrieveReady(String question,List<UUID> documentIds) {
        if (!repository.hasReady(documentIds)) { counts(0,0); return List.of(); }
        var vector=embeddings.embed(List.of(question)).getFirst();
        var candidates=repository.search(vector,documentIds);
        var result=new ArrayList<Evidence>(); var seen=new HashSet<String>(); int length=question.length()+512;
        for (var e:candidates) {
            if (e.documentId()==null || e.chunkId()==null || e.pageStart()<1 || e.pageEnd()<e.pageStart() || e.text()==null || e.text().isBlank()
                    || !Double.isFinite(e.similarity()) || e.similarity()<settings.minSimilarity() || e.similarity()>1.000001) continue;
            String key=e.documentId()+":"+PdfTextProcessor.normalize(e.text());
            if (!seen.add(key)) continue;
            int chars=RagOpenRouterClient.JSON.writeValueAsString(e).length();
            if (length+chars>settings.maxContextCharacters()) continue;
            result.add(e); length+=chars;
            if (result.size()==settings.searchTopK()) break;
        }
        counts(candidates.size(),result.size());
        return List.copyOf(result);
    }
    private void counts(int candidates,int selected) {
        LOG.info("RAG_RETRIEVAL queryId={} candidateCount={} evidenceCount={}",
                org.slf4j.MDC.get(com.visionguard.backend.service.ProviderDiagnostics.QUERY_ID),candidates,selected);
    }
}
