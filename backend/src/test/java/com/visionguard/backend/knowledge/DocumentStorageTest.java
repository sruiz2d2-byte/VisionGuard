package com.visionguard.backend.knowledge;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.*;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import java.time.Instant;
import java.util.*;
import static com.visionguard.backend.knowledge.KnowledgeContracts.*;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

class DocumentStorageTest {
    private MockRestServiceServer server; private DocumentStorage storage; private StoredDocument doc; private byte[] pdf;
    @BeforeEach void setup() throws Exception {
        var builder=RestClient.builder().baseUrl("https://storage.test/storage/v1"); server=MockRestServiceServer.bindTo(builder).build();
        storage=new DocumentStorage(builder.build(),RagTestSupport.settings()); pdf=RagTestSupport.pdf(RagTestSupport.text());
        var id=UUID.randomUUID(); String hash=HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(pdf));
        doc=new StoredDocument(new Document(id,"manual.pdf","application/pdf",pdf.length,1,Status.READY,"model",3,Instant.now(),Instant.now(),null,true,true),"quality-manuals",KnowledgeRepository.path(id),hash);
    }
    @Test void uploadUsesOnlyGeneratedPrivatePathAndNeverOverwrites() {
        server.expect(requestTo("https://storage.test/storage/v1/object/quality-manuals/visionguard/"+doc.metadata().id()+".pdf"))
                .andExpect(header("x-upsert","false")).andExpect(content().contentType(MediaType.APPLICATION_PDF)).andRespond(withSuccess());
        storage.upload(doc,pdf); server.verify();
    }
    @Test void controlledDownloadChecksHashAndByteCount() {
        server.expect(requestTo("https://storage.test/storage/v1/object/authenticated/quality-manuals/visionguard/"+doc.metadata().id()+".pdf"))
                .andRespond(withSuccess(pdf,MediaType.APPLICATION_PDF));
        assertThat(storage.download(doc)).isEqualTo(pdf); server.verify();
    }
    @Test void changedOriginalAndMissingOriginalAreNotAccepted() {
        server.expect(requestTo("https://storage.test/storage/v1/object/authenticated/quality-manuals/visionguard/"+doc.metadata().id()+".pdf"))
                .andRespond(withSuccess("%PDF-1.7 fake",MediaType.APPLICATION_PDF));
        assertThatThrownBy(()->storage.download(doc)).isInstanceOf(com.visionguard.backend.service.InspectionException.class); server.verify();
    }
    @Test void deleteTargetsExactManagedPathAndIsIdempotentForMissingObjects() {
        server.expect(requestTo("https://storage.test/storage/v1/object/quality-manuals"))
                .andExpect(method(HttpMethod.DELETE)).andExpect(jsonPath("$.prefixes[0]").value(doc.storagePath())).andRespond(withResourceNotFound());
        storage.delete(doc); server.verify();
    }
    @Test void foreignPathsAndTraversalAreRejectedBeforeHttp() {
        for (String path:List.of("../other.pdf","manual.pdf","visionguard/"+UUID.randomUUID()+".pdf")) {
            var foreign=new StoredDocument(doc.metadata(),doc.storageBucket(),path,doc.hash());
            assertThatThrownBy(()->storage.delete(foreign)).isInstanceOf(com.visionguard.backend.service.InspectionException.class);
            assertThatThrownBy(()->storage.download(foreign)).isInstanceOf(com.visionguard.backend.service.InspectionException.class);
        }
        server.verify();
    }
    @Test void storageErrorNeverExposesBody() {
        server.expect(requestTo("https://storage.test/storage/v1/object/quality-manuals/visionguard/"+doc.metadata().id()+".pdf"))
                .andRespond(withServerError().body("PRIVATE_KEY"));
        assertThatThrownBy(()->storage.upload(doc,pdf)).hasMessageNotContaining("PRIVATE_KEY"); server.verify();
    }
}
