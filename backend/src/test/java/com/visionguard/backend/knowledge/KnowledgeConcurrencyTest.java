package com.visionguard.backend.knowledge;

import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import static com.visionguard.backend.knowledge.KnowledgeContracts.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class KnowledgeConcurrencyTest {
    @Test void limitsConcurrentProcessingWithoutAnUnboundedQueueOrDuplicateEmbeddingCalls() throws Exception {
        var settings=RagTestSupport.settings(Map.of("max-concurrent-processing",1));
        var repository=mock(KnowledgeRepository.class); var pdf=mock(PdfTextProcessor.class); var storage=mock(DocumentStorage.class); var embeddings=mock(EmbeddingService.class);
        var service=new KnowledgeDocumentService(settings,repository,pdf,storage,embeddings);
        var id=UUID.randomUUID(); var token=UUID.randomUUID();
        var doc=new StoredDocument(new Document(id,"manual.pdf","application/pdf",20,1,Status.READY,"model",3,Instant.now(),Instant.now(),null,true,true),"quality-manuals",KnowledgeRepository.path(id),"a".repeat(64));
        when(repository.claim(id,false)).thenReturn(token); when(repository.find(id)).thenReturn(doc);
        when(pdf.extract(any())).thenReturn(new ExtractedPdf(1,List.of(new Chunk(0,1,1,RagTestSupport.text()))));
        when(embeddings.embed(anyList())).thenReturn(List.of(new float[]{1,0,0}));
        var started=new CountDownLatch(1); var release=new CountDownLatch(1);
        when(storage.download(any())).thenAnswer(inv->{ started.countDown(); release.await(5,TimeUnit.SECONDS); return new byte[20]; });
        var worker=Executors.newSingleThreadExecutor();
        try {
            var running=worker.submit(()->service.retry(id)); assertThat(started.await(3,TimeUnit.SECONDS)).isTrue();
            assertThatThrownBy(()->service.retry(id)).isInstanceOfSatisfying(com.visionguard.backend.service.InspectionException.class,e->assertThat(e.code()).isEqualTo("RAG_BUSY"));
            verify(repository,times(1)).claim(id,false); verifyNoInteractions(embeddings);
            release.countDown(); assertThat(running.get(3,TimeUnit.SECONDS).status()).isEqualTo(Status.READY);
            verify(embeddings,times(1)).embed(anyList());
        } finally { release.countDown(); worker.shutdownNow(); }
    }
}
