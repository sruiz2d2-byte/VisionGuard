package com.visionguard.backend.knowledge;

import com.visionguard.backend.controller.InspectionExceptionHandler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.jdbc.datasource.embedded.*;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import javax.sql.DataSource;
import java.util.*;
import static com.visionguard.backend.knowledge.KnowledgeContracts.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** H2 validates metadata, transactions and cascade only. Retrieval operators require PostgreSQL/pgvector. */
@SpringJUnitConfig(KnowledgeLifecycleTest.Config.class)
class KnowledgeLifecycleTest {
    @Autowired KnowledgeDocumentService service; @Autowired KnowledgeRepository repository;
    @Autowired DocumentStorage storage; @Autowired EmbeddingService embeddings; @Autowired DataSource source; @Autowired RagSettings settings;
    private byte[] bytes; private MockMultipartFile file; private JdbcTemplate jdbc; private MockMvc mvc;
    @BeforeEach void setup() throws Exception {
        reset(storage,embeddings); jdbc=new JdbcTemplate(source);
        jdbc.update("delete from public.quality_document_chunks"); jdbc.update("delete from public.quality_documents");
        bytes=RagTestSupport.pdf(RagTestSupport.text()); file=new MockMultipartFile("file","Manual técnico.pdf","application/pdf",bytes);
        when(embeddings.embed(anyList())).thenAnswer(inv->{ List<String> input=inv.getArgument(0); return input.stream().map(s->new float[]{1,0,0}).toList(); });
        when(storage.download(any())).thenAnswer(inv->bytes);
        mvc=MockMvcBuilders.standaloneSetup(new KnowledgeController(service,settings)).setControllerAdvice(new KnowledgeExceptionHandler(),new InspectionExceptionHandler()).build();
    }
    @Test void uploadStoresMetadataAndPublishesChunksAtomically() throws Exception {
        var doc=service.upload(file);
        assertThat(doc.status()).isEqualTo(Status.READY); assertThat(doc.originalAvailable()).isTrue(); assertThat(doc.indexCompatible()).isTrue();
        assertThat(doc.pageCount()).isEqualTo(1); assertThat(doc.embeddingDimensions()).isEqualTo(3);
        assertThat(jdbc.queryForObject("select count(*) from public.quality_document_chunks where document_id=?",Integer.class,doc.id())).isEqualTo(1);
        verify(storage).upload(argThat(d->d.storagePath().equals(KnowledgeRepository.path(doc.id()))),eq(bytes));
        mvc.perform(get("/api/knowledge/documents")).andExpect(status().isOk()).andExpect(jsonPath("$.content[0].id").value(doc.id().toString()))
                .andExpect(jsonPath("$.content[0].status").value("READY")).andExpect(jsonPath("$.content[0].storagePath").doesNotExist())
                .andExpect(jsonPath("$.content[0].storageBucket").doesNotExist()).andExpect(jsonPath("$.totalElements").value(1));
    }
    @Test void multipartEndpointAndPrivateFileReturnControlledContent() throws Exception {
        mvc.perform(multipart("/api/knowledge/documents").file(file)).andExpect(status().isCreated()).andExpect(header().string("Cache-Control","no-store"))
                .andExpect(jsonPath("$.mimeType").value("application/pdf")).andExpect(jsonPath("$.embeddingDimensions").value(3));
        var doc=repository.list(0,20).content().getFirst();
        mvc.perform(get("/api/knowledge/documents/{id}/file",doc.id())).andExpect(status().isOk())
                .andExpect(content().contentType("application/pdf")).andExpect(header().string("X-Content-Type-Options","nosniff"))
                .andExpect(content().bytes(bytes));
        mvc.perform(get("/api/knowledge/documents/{id}",doc.id())).andExpect(status().isOk()).andExpect(jsonPath("$.id").value(doc.id().toString()));
    }
    @Test void duplicateHashPreventsSecondUploadAndEmbeddings() {
        service.upload(file); clearInvocations(storage,embeddings);
        assertThatThrownBy(()->service.upload(file)).isInstanceOfSatisfying(com.visionguard.backend.service.InspectionException.class,e->assertThat(e.code()).isEqualTo("DUPLICATE_DOCUMENT"));
        assertThat(repository.list(0,20).totalElements()).isEqualTo(1); verifyNoInteractions(storage,embeddings);
    }
    @Test void storageFailureRetainsFailedRecordAndNoVectors() {
        doThrow(KnowledgeErrors.error(502,"DOCUMENT_STORAGE_ERROR","Storage falló")).when(storage).upload(any(),any());
        assertThatThrownBy(()->service.upload(file)).hasMessageContaining("Storage");
        var doc=repository.list(0,20).content().getFirst(); assertThat(doc.status()).isEqualTo(Status.FAILED);
        assertThat(doc.errorCode()).isEqualTo("DOCUMENT_STORAGE_ERROR"); assertThat(doc.originalAvailable()).isFalse();
        assertThat(jdbc.queryForObject("select count(*) from public.quality_document_chunks",Integer.class)).isZero(); verifyNoInteractions(embeddings);
    }
    @Test void embeddingFailureConservesOriginalAndCanBeRetried() throws Exception {
        when(embeddings.embed(anyList())).thenThrow(KnowledgeErrors.error(503,"RAG_PROVIDER_UNAVAILABLE","Proveedor no disponible"));
        assertThatThrownBy(()->service.upload(file)).hasMessageContaining("Proveedor");
        var failed=repository.list(0,20).content().getFirst(); assertThat(failed.status()).isEqualTo(Status.FAILED); assertThat(failed.originalAvailable()).isTrue();
        assertThat(repository.hasReady(List.of())).isFalse();
        doReturn(List.of(new float[]{1,0,0})).when(embeddings).embed(anyList());
        mvc.perform(post("/api/knowledge/documents/{id}/retry",failed.id())).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("READY"));
        assertThat(repository.hasReady(List.of(failed.id()))).isTrue();
    }
    @Test void invalidEmbeddingRetainsOriginalAndRetryAcceptsNativeModelId() throws Exception {
        var builder=org.springframework.web.client.RestClient.builder().baseUrl("https://openrouter.test/api/v1");
        var provider=org.springframework.test.web.client.MockRestServiceServer.bindTo(builder).build();
        var actualEmbeddings=new EmbeddingService(settings,new RagOpenRouterClient(builder.build()));
        when(embeddings.embed(anyList())).thenAnswer(inv->actualEmbeddings.embed(inv.getArgument(0)));
        provider.expect(org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo("https://openrouter.test/api/v1/embeddings"))
                .andRespond(org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess(
                        "{\"model\":\"text-embedding-3-small\",\"data\":[{\"index\":0,\"embedding\":[1,2]}]}",org.springframework.http.MediaType.APPLICATION_JSON));
        provider.expect(org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo("https://openrouter.test/api/v1/embeddings"))
                .andRespond(org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess(
                        "{\"model\":\"text-embedding-3-small\",\"data\":[{\"index\":0,\"embedding\":[1,2,3]}]}",org.springframework.http.MediaType.APPLICATION_JSON));
        mvc.perform(multipart("/api/knowledge/documents").file(file)).andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.code").value("RAG_INVALID_RESPONSE"));
        var failed=repository.list(0,20).content().getFirst();
        assertThat(failed.status()).isEqualTo(Status.FAILED);
        assertThat(failed.originalAvailable()).isTrue();
        assertThat(failed.errorCode()).isEqualTo("RAG_INVALID_RESPONSE");
        assertThat(jdbc.queryForObject("select count(*) from public.quality_document_chunks",Integer.class)).isZero();
        mvc.perform(post("/api/knowledge/documents/{id}/retry",failed.id())).andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(failed.id().toString())).andExpect(jsonPath("$.status").value("READY"));
        assertThat(repository.find(failed.id()).metadata().errorCode()).isNull();
        assertThat(jdbc.queryForObject("select count(*) from public.quality_document_chunks",Integer.class)).isEqualTo(1);
        verify(storage,times(1)).upload(any(),any());
        verify(storage,times(1)).download(any());
        provider.verify();
    }
    @Test void deleteFailureRetainsRecoverableStateThenCascadesAfterStorageSuccess() throws Exception {
        var doc=service.upload(file);
        doThrow(KnowledgeErrors.error(502,"DOCUMENT_STORAGE_ERROR","Storage falló")).doNothing().when(storage).delete(any());
        mvc.perform(delete("/api/knowledge/documents/{id}",doc.id())).andExpect(status().isBadGateway());
        assertThat(repository.find(doc.id()).metadata().status()).isEqualTo(Status.DELETING); assertThat(repository.hasReady(List.of())).isFalse();
        mvc.perform(delete("/api/knowledge/documents/{id}",doc.id())).andExpect(status().isNoContent());
        assertThat(jdbc.queryForObject("select count(*) from public.quality_documents",Integer.class)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from public.quality_document_chunks",Integer.class)).isZero();
    }
    @Test void reindexingInvalidVectorsRollsBackChunkReplacement() {
        var doc=service.upload(file); var original=jdbc.queryForList("select id from public.quality_document_chunks");
        when(embeddings.embed(anyList())).thenReturn(List.of(new float[]{1,2}));
        assertThatThrownBy(()->service.retry(doc.id())).isInstanceOf(com.visionguard.backend.service.InspectionException.class);
        assertThat(repository.find(doc.id()).metadata().status()).isEqualTo(Status.FAILED);
        assertThat(jdbc.queryForList("select id from public.quality_document_chunks")).isEqualTo(original);
        when(embeddings.embed(anyList())).thenReturn(List.of(new float[]{1,0,0})); assertThat(service.retry(doc.id()).status()).isEqualTo(Status.READY);
    }
    @Test void activeClaimsRejectDuplicateRequestsAndStaleClaimsCanRecover() {
        var doc=service.upload(file); var token=repository.claim(doc.id(),false);
        assertThatThrownBy(()->service.retry(doc.id())).hasMessageContaining("procesado");
        assertThatThrownBy(()->service.delete(doc.id())).hasMessageContaining("procesado");
        jdbc.update("update public.quality_documents set updated_at=TIMESTAMP WITH TIME ZONE '2001-01-01 00:00:00+00' where id=?",doc.id());
        var next=repository.claim(doc.id(),false); assertThat(next).isNotEqualTo(token);
        assertThatThrownBy(()->repository.publish(doc.id(),token,new ExtractedPdf(1,List.of(new Chunk(0,1,1,RagTestSupport.text()))),List.of(new float[]{1,0,0})))
                .isInstanceOf(com.visionguard.backend.service.InspectionException.class);
    }
    @Test void incompatibleModelIsExcludedUntilExplicitReindex() {
        var doc=service.upload(file); jdbc.update("update public.quality_documents set embedding_model='old/model' where id=?",doc.id());
        assertThat(repository.find(doc.id()).metadata().indexCompatible()).isFalse(); assertThat(repository.hasReady(List.of())).isFalse();
        assertThat(service.retry(doc.id()).indexCompatible()).isTrue();
    }
    @Test void invalidPdfNeverCallsStorageAndMissingDocumentsAndPaginationAreControlled() throws Exception {
        mvc.perform(multipart("/api/knowledge/documents").file(new MockMultipartFile("file","fake.pdf","application/pdf","not pdf".getBytes()))).andExpect(status().isBadRequest());
        mvc.perform(get("/api/knowledge/documents/{id}",UUID.randomUUID())).andExpect(status().isNotFound());
        mvc.perform(get("/api/knowledge/documents").param("size","1000")).andExpect(status().isBadRequest());
        verifyNoInteractions(storage,embeddings);
    }
    @Test void capabilitiesDoNotNeedCatalogAndNoInspectionTablesExistInTestDatabase() throws Exception {
        mvc.perform(get("/api/knowledge/capabilities")).andExpect(status().isOk()).andExpect(jsonPath("$.enabled").value(true));
        service.upload(file);
        assertThat(jdbc.queryForObject("select count(*) from information_schema.tables where table_name in ('inspections','inspection_decisions')",Integer.class)).isZero();
    }
    @Configuration(proxyBeanMethods=false) @EnableTransactionManagement
    @Import({KnowledgeRepository.class,KnowledgeDocumentService.class,PdfTextProcessor.class})
    static class Config {
        @Bean RagSettings ragSettings() { return RagTestSupport.settings(); }
        @Bean(destroyMethod="shutdown") EmbeddedDatabase dataSource() { return new EmbeddedDatabaseBuilder().setType(EmbeddedDatabaseType.H2)
                .setName("knowledge-"+UUID.randomUUID()+";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE").addScript("classpath:quality-rag-metadata-test.sql").build(); }
        @Bean PlatformTransactionManager transactionManager(DataSource source) { return new DataSourceTransactionManager(source); }
        @Bean DocumentStorage storage() { return mock(DocumentStorage.class); }
        @Bean EmbeddingService embeddings() { return mock(EmbeddingService.class); }
    }

    @Test void classificationLimitsReadyManualsWithoutChangingChunksOrReferences() throws Exception {
        var box=service.upload(file);
        assertThat(box.productType()).isEqualTo(DocumentProduct.BOX);
        var ids=List.of(box.id());
        var original=jdbc.queryForList("select * from public.quality_document_chunks where document_id=?",box.id());
        assertThat(repository.hasReady(ids,com.visionguard.backend.product.ProductType.BOX)).isTrue();
        assertThat(repository.hasReady(ids,com.visionguard.backend.product.ProductType.USB_CABLE)).isFalse();
        assertThat(repository.hasReady(ids,null)).isFalse();
        mvc.perform(patch("/api/knowledge/documents/{id}/classification",box.id()).contentType("application/json").content("{\"productType\":\"USB_CABLE\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.productType").value("USB_CABLE"));
        assertThat(repository.hasReady(ids,com.visionguard.backend.product.ProductType.USB_CABLE)).isTrue();
        assertThat(repository.hasReady(ids,com.visionguard.backend.product.ProductType.BOX)).isFalse();
        service.classify(box.id(),new Classification(DocumentProduct.GENERAL));
        assertThat(repository.hasReady(ids,com.visionguard.backend.product.ProductType.BOX)).isTrue();
        assertThat(repository.hasReady(ids,com.visionguard.backend.product.ProductType.USB_CABLE)).isTrue();
        assertThat(repository.hasReady(ids,null)).isTrue();
        jdbc.update("update public.quality_documents set product_type=null where id=?",box.id());
        assertThat(repository.hasReady(ids,com.visionguard.backend.product.ProductType.BOX)).isFalse();
        assertThat(repository.hasReady(ids,com.visionguard.backend.product.ProductType.USB_CABLE)).isFalse();
        assertThat(repository.hasReady(ids,null)).isFalse();
        assertThat(jdbc.queryForList("select * from public.quality_document_chunks where document_id=?",box.id())).isEqualTo(original);
        mvc.perform(patch("/api/knowledge/documents/{id}/classification",box.id()).contentType("application/json").content("{\"productType\":null}"))
                .andExpect(status().isBadRequest());
    }
    @Test void usbManualUploadKeepsScopeThroughRetryWithoutChangingPdf() {
        var doc=service.upload(file,DocumentProduct.USB_CABLE);
        assertThat(doc.productType()).isEqualTo(DocumentProduct.USB_CABLE);
        assertThat(service.retry(doc.id()).productType()).isEqualTo(DocumentProduct.USB_CABLE);
        assertThat(repository.find(doc.id()).hash()).isEqualTo(new PdfTextProcessor(settings).validate(file).hash());
    }

}
