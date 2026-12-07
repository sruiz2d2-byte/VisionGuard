package com.visionguard.backend.knowledge;

import jakarta.annotation.PreDestroy;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;
import org.apache.pdfbox.text.PDFTextStripper;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import static com.visionguard.backend.knowledge.KnowledgeContracts.*;

@Service
public class PdfTextProcessor {
    public record ValidatedPdf(String name, byte[] bytes, String hash) { }
    private final RagSettings settings;
    private final ThreadPoolExecutor workers;
    public PdfTextProcessor(RagSettings settings) {
        this.settings = settings;
        workers = new ThreadPoolExecutor(settings.maxConcurrentProcessing(), settings.maxConcurrentProcessing(),
                0, TimeUnit.SECONDS, new SynchronousQueue<>(), r -> { var t = new Thread(r, "quality-pdf-extraction"); t.setDaemon(true); return t; },
                new ThreadPoolExecutor.AbortPolicy());
    }
    public ValidatedPdf validate(MultipartFile file) {
        String name = file == null ? null : file.getOriginalFilename();
        if (file == null || file.isEmpty() || name == null || name.isBlank() || name.length()>255
                || name.contains("/") || name.contains("\\") || name.chars().anyMatch(Character::isISOControl)
                || !name.toLowerCase(Locale.ROOT).endsWith(".pdf")) throw KnowledgeErrors.invalidPdf("Selecciona un archivo PDF con nombre válido y contenido no vacío.");
        if (file.getSize()>settings.maxDocumentSize().toBytes()) throw KnowledgeErrors.error(413, "QUALITY_PDF_TOO_LARGE", "El PDF supera el tamaño máximo permitido.");
        try (var input = file.getInputStream()) {
            byte[] bytes = input.readNBytes((int) settings.maxDocumentSize().toBytes()+1);
            if (bytes.length>settings.maxDocumentSize().toBytes()) throw KnowledgeErrors.error(413, "QUALITY_PDF_TOO_LARGE", "El PDF supera el tamaño máximo permitido.");
            validateSignature(bytes);
            return new ValidatedPdf(name.strip(), bytes, HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)));
        } catch (IOException | java.security.NoSuchAlgorithmException ex) {
            throw KnowledgeErrors.invalidPdf("No se pudo leer el PDF seleccionado.");
        }
    }
    public void validateSignature(byte[] bytes) {
        if (bytes == null || bytes.length<8 || !new String(bytes, 0, 5, StandardCharsets.US_ASCII).equals("%PDF-"))
            throw KnowledgeErrors.invalidPdf("El contenido no tiene una firma PDF válida.");
    }
    public ExtractedPdf extract(byte[] bytes) {
        validateSignature(bytes);
        if (bytes.length>settings.maxDocumentSize().toBytes()) throw KnowledgeErrors.invalidPdf("El PDF supera el límite configurado.");
        Future<ExtractedPdf> task;
        try { task = workers.submit(() -> extractWithinLimits(bytes)); }
        catch (RejectedExecutionException ex) { throw KnowledgeErrors.busy(); }
        try { return task.get(settings.extractionTimeout().toMillis(), TimeUnit.MILLISECONDS); }
        catch (TimeoutException ex) {
            task.cancel(true);
            throw KnowledgeErrors.error(504, "PDF_EXTRACTION_TIMEOUT", "La extracción del PDF superó el tiempo permitido.");
        } catch (InterruptedException ex) {
            task.cancel(true); Thread.currentThread().interrupt();
            throw KnowledgeErrors.error(503, "PDF_EXTRACTION_INTERRUPTED", "La extracción del PDF fue interrumpida.");
        } catch (ExecutionException ex) {
            if (ex.getCause() instanceof com.visionguard.backend.service.InspectionException known) throw known;
            throw KnowledgeErrors.invalidPdf("El PDF está corrupto, protegido o no pudo procesarse.");
        }
    }
    ExtractedPdf extractWithinLimits(byte[] bytes) throws IOException {
        long deadline = System.nanoTime()+settings.extractionTimeout().toNanos();
        try (var document = Loader.loadPDF(bytes)) {
            if (document.isEncrypted() || !document.getCurrentAccessPermission().canExtractContent())
                throw KnowledgeErrors.invalidPdf("No se admiten PDFs cifrados o protegidos.");
            int pages = document.getNumberOfPages();
            if (pages<1 || pages>settings.maxDocumentPages()) throw KnowledgeErrors.invalidPdf("El número de páginas supera el límite permitido o el PDF no tiene páginas.");
            var chunks = new ArrayList<Chunk>();
            int total = 0;
            for (int page=1; page<=pages; page++) {
                var stripper = new PDFTextStripper(); stripper.setSortByPosition(true); stripper.setStartPage(page); stripper.setEndPage(page);
                var writer = new LimitedWriter(Math.min(40000, settings.maxExtractedCharacters()-total), deadline);
                stripper.writeText(document, writer);
                String text = normalize(writer.toString());
                total += text.length();
                chunks.addAll(chunkPage(text, page, chunks.size()));
                if (chunks.size()>settings.maxChunks()) throw KnowledgeErrors.invalidPdf("El PDF produce demasiados fragmentos; divide el documento.");
            }
            if (total<40 || chunks.isEmpty()) throw KnowledgeErrors.invalidPdf("El PDF no contiene suficiente texto extraíble. Puede ser escaneado; esta fase no incluye OCR.");
            return new ExtractedPdf(pages, List.copyOf(chunks));
        } catch (InvalidPasswordException ex) { throw KnowledgeErrors.invalidPdf("No se admiten PDFs cifrados o protegidos."); }
    }
    List<Chunk> chunkPage(String text, int page, int firstNumber) {
        var chunks = new ArrayList<Chunk>();
        int start=0;
        while (start<text.length()) {
            int end = Math.min(text.length(), start+settings.chunkSize());
            if (end<text.length()) {
                int boundary=text.lastIndexOf("\n\n", end);
                if (boundary<start+settings.chunkSize()/2) boundary=text.lastIndexOf(' ', end);
                if (boundary>=start+settings.chunkSize()/2) end=boundary;
                // Do not split a UTF-16 surrogate pair.
                if (end>start && Character.isHighSurrogate(text.charAt(end-1))) end--;
            }
            String part=text.substring(start,end).strip();
            if (!part.isBlank()) chunks.add(new Chunk(firstNumber+chunks.size(), page, page, part));
            if (chunks.size()>settings.maxChunks()) throw KnowledgeErrors.invalidPdf("El PDF produce demasiados fragmentos.");
            if (end==text.length()) break;
            start=Math.max(start+1,end-settings.chunkOverlap());
            if (Character.isLowSurrogate(text.charAt(start))) start++;
        }
        return List.copyOf(chunks);
    }
    static String normalize(String text) { return text.replace('\u0000',' ').replace("\r\n","\n").replace('\r','\n').replaceAll("[\\p{Zs}\\t]+"," ").replaceAll(" *\n *","\n").replaceAll("\n{3,}","\n\n").strip(); }
    private static class LimitedWriter extends Writer {
        private final StringBuilder text = new StringBuilder(); private final int limit; private final long deadline;
        LimitedWriter(int limit,long deadline) { this.limit=limit; this.deadline=deadline; }
        @Override public void write(char[] chars,int offset,int length) throws IOException {
            if (Thread.currentThread().isInterrupted() || System.nanoTime()>deadline) throw new IOException("PDF deadline exceeded");
            if (text.length()+length>limit) throw KnowledgeErrors.invalidPdf("El texto extraído supera los límites por página o documento.");
            text.append(chars,offset,length);
        }
        @Override public void flush() { }
        @Override public void close() { }
        @Override public String toString() { return text.toString(); }
    }
    @PreDestroy public void close() { workers.shutdownNow(); }
}
