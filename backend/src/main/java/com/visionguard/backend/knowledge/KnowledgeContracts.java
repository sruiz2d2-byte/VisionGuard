package com.visionguard.backend.knowledge;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class KnowledgeContracts {
    private KnowledgeContracts() { }
    public enum Status { PROCESSING, READY, FAILED, DELETING }
    public record Document(UUID id, String originalName, String mimeType, long sizeBytes, int pageCount,
            Status status, String embeddingModel, int embeddingDimensions, Instant uploadedAt, Instant updatedAt,
            String errorCode, boolean originalAvailable, boolean indexCompatible) { }
    /** Internal storage identifiers are never part of public document metadata. */
    public record StoredDocument(Document metadata, String storageBucket, String storagePath, String hash) { }
    public record DocumentPage(List<Document> content, int page, int size, long totalElements) { }
    public record Capabilities(boolean enabled, long maxDocumentSize, int maxDocumentPages) { }
    public record Chunk(int number, int pageStart, int pageEnd, String text) { }
    public record ExtractedPdf(int pageCount, List<Chunk> chunks) { }
    public record Evidence(UUID documentId, String documentName, UUID chunkId, int pageStart, int pageEnd,
                           String text, double similarity) { }
    public record Source(UUID documentId, String documentName, UUID chunkId, int pageStart, int pageEnd,
                         String excerpt, String sourceType) { }
    public record GroundedAnswer(String answer, List<Source> sources, List<String> warnings) { }
}
