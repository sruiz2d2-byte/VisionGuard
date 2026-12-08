package com.visionguard.backend.knowledge;

import com.visionguard.backend.service.InspectionException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import java.util.*;
import java.util.concurrent.Semaphore;
import static com.visionguard.backend.knowledge.KnowledgeContracts.*;

@Service
public class KnowledgeDocumentService {
    private static final org.slf4j.Logger LOG=org.slf4j.LoggerFactory.getLogger(KnowledgeDocumentService.class);
    private final RagSettings settings; private final KnowledgeRepository repository; private final PdfTextProcessor pdf;
    private final DocumentStorage storage; private final EmbeddingService embeddings; private final Semaphore permits;
    public KnowledgeDocumentService(RagSettings settings,KnowledgeRepository repository,PdfTextProcessor pdf,DocumentStorage storage,EmbeddingService embeddings) {
        this.settings=settings; this.repository=repository; this.pdf=pdf; this.storage=storage; this.embeddings=embeddings;
        permits=new Semaphore(settings.maxConcurrentProcessing());
    }
    public Document upload(MultipartFile file) { return upload(file, DocumentProduct.BOX); }
    public Document upload(MultipartFile file, DocumentProduct product) {
        if (product == null) throw KnowledgeErrors.error(400,"INVALID_DOCUMENT_PRODUCT","Selecciona el producto del manual.");
        settings.requireModel(); acquire();
        UUID id=null,token=null;
        try {
            long deadline=System.nanoTime()+settings.processingTimeout().toNanos();
            var input=pdf.validate(file);
            if (repository.duplicate(input.hash())) throw duplicate();
            // Reject corrupt/encrypted/scanned files before allocating private Storage objects.
            var extracted=pdf.extract(input.bytes()); checkDeadline(deadline);
            id=UUID.randomUUID(); token=UUID.randomUUID();
            try {
                if (product == DocumentProduct.BOX) repository.create(id,token,input,extracted.pageCount());
                else repository.create(id,token,input,extracted.pageCount(),product);
            }
            catch (DuplicateKeyException ex) { throw duplicate(); }
            var document=repository.find(id);
            storage.upload(document,input.bytes()); repository.originalAvailable(id,token);
            index(id,token,extracted,deadline);
            return repository.find(id).metadata();
        } catch (RuntimeException ex) {
            if (id!=null && token!=null) recordFailure(id,token,ex,false);
            throw controlled(ex);
        } finally { permits.release(); }
    }
    public Document classify(UUID id, Classification classification) {
        settings.requireEnabled();
        if (classification == null || classification.productType() == null)
            throw KnowledgeErrors.error(400,"INVALID_DOCUMENT_PRODUCT","Selecciona BOX, USB_CABLE o GENERAL.");
        repository.classify(id, classification.productType());
        return repository.find(id).metadata();
    }
    public Document retry(UUID id) {
        settings.requireModel(); acquire(); UUID token=null;
        try {
            long deadline=System.nanoTime()+settings.processingTimeout().toNanos();
            token=repository.claim(id,false);
            var document=repository.find(id);
            byte[] bytes=storage.download(document); repository.originalAvailable(id,token);
            var extracted=pdf.extract(bytes); checkDeadline(deadline);
            index(id,token,extracted,deadline);
            return repository.find(id).metadata();
        } catch (RuntimeException ex) {
            if (token!=null) recordFailure(id,token,ex,false);
            throw controlled(ex);
        } finally { permits.release(); }
    }
    public void delete(UUID id) {
        settings.requireEnabled(); acquire(); UUID token=null;
        try {
            token=repository.claim(id,true);
            var document=repository.find(id);
            // Retain the DELETING row until Storage confirms deletion, including uncertain uploads.
            storage.delete(document); repository.remove(id,token);
        } catch (RuntimeException ex) {
            if (token!=null) recordFailure(id,token,ex,true);
            throw controlled(ex);
        } finally { permits.release(); }
    }
    public DocumentPage list(int page,int size) { settings.requireEnabled(); return repository.list(page,size); }
    public Document detail(UUID id) { settings.requireEnabled(); return repository.find(id).metadata(); }
    public byte[] file(UUID id) {
        settings.requireEnabled(); acquire();
        try {
            var document=repository.find(id);
            if (document.metadata().status()==Status.DELETING) throw KnowledgeErrors.conflict();
            return storage.download(document);
        } finally { permits.release(); }
    }
    private void index(UUID id,UUID token,ExtractedPdf extracted,long deadline) {
        var vectors=new ArrayList<float[]>();
        for (int start=0;start<extracted.chunks().size();) {
            checkDeadline(deadline);
            int end=start,bytes=0;
            while (end<extracted.chunks().size() && end-start<settings.embeddingBatchSize()) {
                int length=extracted.chunks().get(end).text().getBytes(java.nio.charset.StandardCharsets.UTF_8).length;
                if (bytes+length>32000) break;
                bytes+=length; end++;
            }
            if (end==start) throw KnowledgeErrors.error(400,"EMBEDDING_INPUT_LIMIT","Reduce el tamaño de fragmento para indexar este documento.");
            var batch=extracted.chunks().subList(start,end);
            vectors.addAll(embeddings.embed(batch.stream().map(Chunk::text).toList()));
            start=end;
        }
        checkDeadline(deadline); repository.publish(id,token,extracted,vectors);
    }
    private void checkDeadline(long deadline) {
        if (System.nanoTime()>deadline || Thread.currentThread().isInterrupted())
            throw KnowledgeErrors.error(504,"DOCUMENT_PROCESSING_TIMEOUT","La indexación superó el tiempo permitido. El original se conserva si su carga terminó; puedes reintentar.");
    }
    private void recordFailure(UUID id,UUID token,RuntimeException ex,boolean deleting) {
        try { repository.failed(id,token,ex instanceof InspectionException e?e.code():"DOCUMENT_PROCESSING_FAILED",deleting); }
        catch (RuntimeException ignored) { LOG.error("DOCUMENT_FAILURE_STATE_NOT_SAVED documentId={}",id); }
    }
    private InspectionException controlled(RuntimeException ex) {
        if (ex instanceof InspectionException known) return known;
        return KnowledgeErrors.error(503,"DOCUMENT_PROCESSING_FAILED","No se pudo completar la operación documental. Actualiza la lista para consultar su estado y reintentar.");
    }
    private void acquire() { if (!permits.tryAcquire()) throw KnowledgeErrors.busy(); }
    private InspectionException duplicate() { return KnowledgeErrors.error(409,"DUPLICATE_DOCUMENT","Ya existe un documento con el mismo contenido. Consulta su estado o reintenta su indexación."); }
}
