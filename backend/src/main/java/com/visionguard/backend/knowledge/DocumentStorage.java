package com.visionguard.backend.knowledge;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.*;
import org.springframework.stereotype.Service;
import org.springframework.web.client.*;
import java.util.*;
import static com.visionguard.backend.knowledge.KnowledgeContracts.*;

@Service
public class DocumentStorage {
    private final RestClient client; private final RagSettings settings;
    public DocumentStorage(@Qualifier("supabaseStorageRestClient") RestClient client,RagSettings settings) { this.client=client; this.settings=settings; }
    public void upload(StoredDocument document,byte[] bytes) {
        validatePath(document);
        call(()->client.post().uri("/object/{bucket}/visionguard/{file}",document.storageBucket(),document.metadata().id()+".pdf")
                .contentType(MediaType.APPLICATION_PDF).header("x-upsert","false").body(bytes).exchange((req,res)-> {
                    if (!res.getStatusCode().is2xxSuccessful()) throw failure(); return null;
                }));
    }
    public byte[] download(StoredDocument document) {
        validatePath(document);
        return call(()->client.get().uri("/object/authenticated/{bucket}/visionguard/{file}",document.storageBucket(),document.metadata().id()+".pdf")
                .exchange((req,res)-> {
                    if (res.getStatusCode().value()==404) throw KnowledgeErrors.error(404,"DOCUMENT_ORIGINAL_MISSING","El PDF original ya no está disponible en Storage.");
                    if (!res.getStatusCode().is2xxSuccessful()) throw failure();
                    var bytes=res.getBody().readNBytes((int)settings.maxDocumentSize().toBytes()+1);
                    if (bytes.length!=document.metadata().sizeBytes() || bytes.length>settings.maxDocumentSize().toBytes()
                            || bytes.length<5 || bytes[0]!='%' || bytes[1]!='P' || bytes[2]!='D' || bytes[3]!='F') throw failure();
                    try {
                        String hash=HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(bytes));
                        if (!hash.equals(document.hash())) throw failure();
                    } catch (java.security.NoSuchAlgorithmException ex) { throw failure(); }
                    return bytes;
                }));
    }
    public void delete(StoredDocument document) {
        validatePath(document);
        call(()->client.method(HttpMethod.DELETE).uri("/object/{bucket}",document.storageBucket()).contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("prefixes",List.of(document.storagePath()))).exchange((req,res)-> {
                    if (!res.getStatusCode().is2xxSuccessful() && res.getStatusCode().value()!=404) throw failure(); return null;
                }));
    }
    private void validatePath(StoredDocument d) {
        if (d==null || !KnowledgeRepository.path(d.metadata().id()).equals(d.storagePath())
                || d.storageBucket()==null || !d.storageBucket().matches("[A-Za-z0-9][A-Za-z0-9_-]{0,62}"))
            throw KnowledgeErrors.error(502,"INVALID_DOCUMENT_PATH","El documento no tiene una ruta privada gestionada válida.");
    }
    private <T>T call(java.util.function.Supplier<T> action) {
        try { return action.get(); }
        catch (ResourceAccessException ex) { throw KnowledgeErrors.error(504,"DOCUMENT_STORAGE_TIMEOUT","Storage no respondió dentro del tiempo permitido."); }
        catch (RestClientException ex) { throw failure(); }
    }
    private com.visionguard.backend.service.InspectionException failure() { return KnowledgeErrors.error(502,"DOCUMENT_STORAGE_ERROR","No se pudo completar la operación privada del PDF en Storage."); }
}
