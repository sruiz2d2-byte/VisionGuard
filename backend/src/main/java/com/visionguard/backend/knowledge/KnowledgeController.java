package com.visionguard.backend.knowledge;

import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import java.util.UUID;
import static com.visionguard.backend.knowledge.KnowledgeContracts.*;

@RestController
@RequestMapping("/api/knowledge")
public class KnowledgeController {
    private final KnowledgeDocumentService service; private final RagSettings settings;
    public KnowledgeController(KnowledgeDocumentService service,RagSettings settings) { this.service=service; this.settings=settings; }
    @GetMapping("/capabilities") public ResponseEntity<Capabilities> capabilities() {
        return response(new Capabilities(settings.enabled(),settings.maxDocumentSize().toBytes(),settings.maxDocumentPages()));
    }
    @PostMapping(value="/documents",consumes=MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<Document> upload(@RequestParam("file") MultipartFile file,
            @RequestParam(defaultValue="BOX") DocumentProduct productType) {
        return ResponseEntity.status(201).cacheControl(CacheControl.noStore()).body(productType == DocumentProduct.BOX ? service.upload(file) : service.upload(file,productType));
    }
    @PatchMapping("/documents/{id}/classification") public ResponseEntity<Document> classify(@PathVariable UUID id, @RequestBody Classification classification) {
        return response(service.classify(id, classification));
    }
    @GetMapping("/documents") public ResponseEntity<DocumentPage> list(@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size) { return response(service.list(page,size)); }
    @GetMapping("/documents/{id}") public ResponseEntity<Document> detail(@PathVariable UUID id) { return response(service.detail(id)); }
    @PostMapping("/documents/{id}/retry") public ResponseEntity<Document> retry(@PathVariable UUID id) { return response(service.retry(id)); }
    @DeleteMapping("/documents/{id}") public ResponseEntity<Void> delete(@PathVariable UUID id) { service.delete(id); return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build(); }
    @GetMapping("/documents/{id}/file") public ResponseEntity<byte[]> file(@PathVariable UUID id) {
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF).cacheControl(CacheControl.noStore())
                .header(HttpHeaders.CONTENT_DISPOSITION,"inline; filename=\"VisionGuard-manual-"+id+".pdf\"")
                .header("X-Content-Type-Options","nosniff").header("Content-Security-Policy","sandbox")
                .body(service.file(id));
    }
    private <T>ResponseEntity<T> response(T value) { return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(value); }
}
