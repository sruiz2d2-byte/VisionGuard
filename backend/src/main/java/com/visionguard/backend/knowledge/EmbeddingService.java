package com.visionguard.backend.knowledge;

import org.springframework.stereotype.Service;
import java.nio.charset.StandardCharsets;
import java.util.*;

@Service
public class EmbeddingService {
    private static final org.slf4j.Logger LOG=org.slf4j.LoggerFactory.getLogger(EmbeddingService.class);
    private final RagSettings settings; private final RagOpenRouterClient provider;
    public EmbeddingService(RagSettings settings,RagOpenRouterClient provider) { this.settings=settings; this.provider=provider; }
    public List<float[]> embed(List<String> inputs) {
        settings.requireModel();
        if (inputs==null || inputs.isEmpty() || inputs.size()>settings.embeddingBatchSize()
                || inputs.stream().anyMatch(s->s==null || s.isBlank() || s.length()>4000 || s.getBytes(StandardCharsets.UTF_8).length>8000)
                || inputs.stream().mapToInt(s->s.getBytes(StandardCharsets.UTF_8).length).sum()>32000)
            throw KnowledgeErrors.error(400,"EMBEDDING_INPUT_LIMIT","El lote de texto supera los límites del servicio de embeddings.");
        var root=provider.embeddings(Map.of("model",settings.embeddingModel(),"dimensions",settings.embeddingDimensions(),
                "input",inputs,"encoding_format","float"));
        if (root.hasNonNull("model")) {
            var model=root.path("model");
            // OpenAI can report its native ID instead of the OpenRouter namespaced ID.
            String configured=settings.embeddingModel();
            if (!model.isString() || !(configured.equals(model.asString())
                    || configured.startsWith("openai/") && configured.substring("openai/".length()).equals(model.asString())))
                throw RagOpenRouterClient.invalid("EMBEDDING_MODEL_MISMATCH");
        }
        var rows=root.path("data");
        if (!rows.isArray() || rows.size()!=inputs.size()) throw RagOpenRouterClient.invalid("EMBEDDING_BATCH_MISMATCH");
        var result=new float[inputs.size()][];
        for (var row:rows) {
            var index=row.path("index"); var vector=row.path("embedding");
            if (!index.isIntegralNumber() || !index.toString().matches("0|[1-9][0-9]?") || index.asInt()<0 || index.asInt()>=inputs.size() || result[index.asInt()]!=null)
                throw RagOpenRouterClient.invalid("EMBEDDING_INDEX_INVALID");
            if (!vector.isArray()) throw RagOpenRouterClient.invalid("EMBEDDING_VECTOR_MISSING");
            if (vector.size()!=settings.embeddingDimensions()) {
                LOG.warn("RAG_EMBEDDING_DIMENSIONS expected={} actual={}",settings.embeddingDimensions(),vector.size());
                throw RagOpenRouterClient.invalid("EMBEDDING_DIMENSION_MISMATCH");
            }
            float[] values=new float[vector.size()]; double norm=0;
            for (int i=0;i<values.length;i++) {
                if (!vector.path(i).isNumber()) throw RagOpenRouterClient.invalid("EMBEDDING_VALUE_NOT_NUMERIC");
                values[i]=(float)vector.path(i).asDouble();
                if (!Float.isFinite(values[i])) throw RagOpenRouterClient.invalid("EMBEDDING_VALUE_NOT_FINITE");
                norm+=(double)values[i]*values[i];
            }
            if (!(norm>0) || !Double.isFinite(norm)) throw RagOpenRouterClient.invalid("EMBEDDING_NORM_INVALID");
            result[index.asInt()]=values;
        }
        return List.copyOf(Arrays.asList(result));
    }
    static String vectorLiteral(float[] values,int dimensions) {
        if (values==null || values.length!=dimensions) throw RagOpenRouterClient.invalid();
        var text=new StringJoiner(",","[","]"); double norm=0;
        for (float v:values) { if (!Float.isFinite(v)) throw RagOpenRouterClient.invalid(); text.add(Float.toString(v)); norm+=(double)v*v; }
        if (!(norm>0)) throw RagOpenRouterClient.invalid();
        return text.toString();
    }
}
