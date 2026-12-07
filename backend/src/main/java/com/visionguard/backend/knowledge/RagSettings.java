package com.visionguard.backend.knowledge;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.context.annotation.PropertySource;
import org.springframework.stereotype.Component;
import org.springframework.util.unit.DataSize;
import java.time.Duration;

@ConfigurationProperties("visionguard.rag")
public record RagSettings(@DefaultValue("false") boolean enabled,
        @DefaultValue("openai/text-embedding-3-small") String embeddingModel,
        @DefaultValue("1536") int embeddingDimensions,
        @DefaultValue("5MB") DataSize maxDocumentSize, @DefaultValue("150") int maxDocumentPages,
        @DefaultValue("1200") int chunkSize, @DefaultValue("180") int chunkOverlap,
        @DefaultValue("500") int maxChunks, @DefaultValue("500000") int maxExtractedCharacters,
        @DefaultValue("8") int embeddingBatchSize, @DefaultValue("5") int searchTopK,
        @DefaultValue("0.4") double minSimilarity, @DefaultValue("9000") int maxContextCharacters,
        @DefaultValue("20s") Duration extractionTimeout, @DefaultValue("120s") Duration processingTimeout,
        @DefaultValue("15s") Duration providerTimeout, @DefaultValue("2") int maxConcurrentProcessing,
        @DefaultValue("4") int maxConcurrentQueries, @DefaultValue("quality-manuals") String bucket,
        @DefaultValue("35s") Duration groundingTimeout) {
    public RagSettings {
        if (embeddingDimensions < 1 || embeddingDimensions > 4096 || maxDocumentSize.toBytes() < 1
                || maxDocumentSize.toBytes() > 25 * 1024 * 1024 || maxDocumentPages < 1 || maxDocumentPages > 500
                || chunkSize < 200 || chunkSize > 4000 || chunkOverlap < 0 || chunkOverlap >= chunkSize / 2
                || maxChunks < 1 || maxChunks > 1000 || maxExtractedCharacters < chunkSize || maxExtractedCharacters > 1000000
                || embeddingBatchSize < 1 || embeddingBatchSize > 16 || searchTopK < 1 || searchTopK > 10
                || !Double.isFinite(minSimilarity) || minSimilarity < 0 || minSimilarity > 1
                || maxContextCharacters < chunkSize || maxContextCharacters > 20000
                || !duration(extractionTimeout, 60) || !duration(processingTimeout, 300) || !duration(providerTimeout, 60) || !duration(groundingTimeout, 60)
                || maxConcurrentProcessing < 1 || maxConcurrentProcessing > 4 || maxConcurrentQueries < 1 || maxConcurrentQueries > 8
                || bucket == null || !bucket.matches("[A-Za-z0-9][A-Za-z0-9_-]{0,62}"))
            throw new IllegalArgumentException("Configuración de RAG inválida: revisa sus límites.");
    }
    private static boolean duration(Duration d, int max) { return d != null && d.toMillis() >= 100 && d.compareTo(Duration.ofSeconds(max)) <= 0; }
    public void requireEnabled() {
        if (!enabled) throw KnowledgeErrors.error(503, "RAG_DISABLED", "RAG está deshabilitado. Configura los manuales siguiendo backend/RAG.md.");
    }
    public void requireModel() {
        requireEnabled();
        if (embeddingModel == null || embeddingModel.isBlank() || embeddingModel.length() > 200)
            throw KnowledgeErrors.error(503, "RAG_MODEL_NOT_CONFIGURED", "Falta configurar un modelo real de embeddings para RAG.");
    }
}
