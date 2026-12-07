package com.visionguard.backend.knowledge;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import java.util.*;
import java.util.concurrent.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class PdfTextProcessorTest {
    @Test void realPdfIsExtractedPerPageWithNumbersAndUnitsPreserved() throws Exception {
        var p=new PdfTextProcessor(RagTestSupport.settings());
        try {
            var result=p.extract(RagTestSupport.pdf(RagTestSupport.text(),"Criterio de deformación: inspeccionar las esquinas y el cierre antes de enviar la caja."));
            assertThat(result.pageCount()).isEqualTo(2);
            assertThat(result.chunks()).hasSize(2);
            assertThat(result.chunks().getFirst().text()).contains("12 mm","5 kg");
            assertThat(result.chunks().get(1).pageStart()).isEqualTo(2);
            assertThat(result.chunks().get(1).pageEnd()).isEqualTo(2);
        } finally { p.close(); }
    }
    @Test void validatesContentRatherThanBrowserMimeAndComputesDeterministicHash() throws Exception {
        var p=new PdfTextProcessor(RagTestSupport.settings());
        try {
            var file=new MockMultipartFile("file","manual.pdf","image/jpeg",RagTestSupport.pdf(RagTestSupport.text()));
            assertThat(p.validate(file).hash()).hasSize(64).isEqualTo(p.validate(file).hash());
        } finally { p.close(); }
    }
    @Test void corruptEncryptedScannedEmptyAndTooManyPagesAreRejected() throws Exception {
        var p=new PdfTextProcessor(RagTestSupport.settings(Map.of("max-document-pages",1)));
        try {
            for (byte[] bad:List.of("%PDF-1.7\nCORRUPT".getBytes(),RagTestSupport.pdf(""),RagTestSupport.pdf(true,RagTestSupport.text()),RagTestSupport.pdf(RagTestSupport.text(),RagTestSupport.text())))
                assertThatThrownBy(()->p.extract(bad)).isInstanceOf(com.visionguard.backend.service.InspectionException.class);
            assertThatThrownBy(()->p.validate(new MockMultipartFile("file","empty.pdf","application/pdf",new byte[0]))).hasMessageContaining("no vacío");
            assertThatThrownBy(()->p.extract(new byte[0])).hasMessageContaining("firma");
        } finally { p.close(); }
    }
    @Test void rejectsOversizeExtensionTraversalAndFakePdf() {
        var p=new PdfTextProcessor(RagTestSupport.settings(Map.of("max-document-size","1KB")));
        try {
            for (var file:List.of(new MockMultipartFile("file","manual.pdf","application/pdf",new byte[1025]),
                    new MockMultipartFile("file","../manual.pdf","application/pdf","%PDF-1.7".getBytes()),
                    new MockMultipartFile("file","manual.exe","application/pdf","%PDF-1.7".getBytes()),
                    new MockMultipartFile("file","manual.pdf","application/pdf","NOT A PDF".getBytes())))
                assertThatThrownBy(()->p.validate(file)).isInstanceOf(com.visionguard.backend.service.InspectionException.class);
        } finally { p.close(); }
    }
    @Test void chunkingHasOverlapBoundedLengthAndExactPageOrigin() {
        var p=new PdfTextProcessor(RagTestSupport.settings(Map.of("chunk-size",200,"chunk-overlap",40)));
        try {
            String text="Sección técnica con valores 12 mm y 5 kg para revisión. ".repeat(12);
            var chunks=p.chunkPage(text,7,0);
            assertThat(chunks.size()).isGreaterThan(1);
            assertThat(chunks).allSatisfy(c->{ assertThat(c.text().length()).isLessThanOrEqualTo(200); assertThat(c.pageStart()).isEqualTo(7); assertThat(c.pageEnd()).isEqualTo(7); });
            assertThat(chunks.get(1).text()).startsWith(chunks.getFirst().text().substring(chunks.getFirst().text().length()-40).stripLeading());
        } finally { p.close(); }
    }
    @Test void limitsChunksAndExtractedText() throws Exception {
        var p=new PdfTextProcessor(RagTestSupport.settings(Map.of("chunk-size",200,"chunk-overlap",40,"max-chunks",1)));
        try { assertThatThrownBy(()->p.extract(RagTestSupport.pdf(RagTestSupport.text().repeat(10)))).hasMessageContaining("fragmentos"); }
        finally { p.close(); }
        var bounded=new PdfTextProcessor(RagTestSupport.settings(Map.of("chunk-size",200,"chunk-overlap",40,"max-extracted-characters",200)));
        try { assertThatThrownBy(()->bounded.extract(RagTestSupport.pdf(RagTestSupport.text().repeat(10)))).hasMessageContaining("límites"); }
        finally { bounded.close(); }
    }
    @Test void extractionTimeoutAndBoundedWorkersAreEnforced() throws Exception {
        var p=spy(new PdfTextProcessor(RagTestSupport.settings(Map.of("extraction-timeout","100ms","max-concurrent-processing",1))));
        var started=new CountDownLatch(1); var release=new CountDownLatch(1);
        doAnswer(inv->{ started.countDown(); release.await(); return new KnowledgeContracts.ExtractedPdf(1,List.of()); }).when(p).extractWithinLimits(any());
        try {
            assertThatThrownBy(()->p.extract(RagTestSupport.pdf(RagTestSupport.text()))).isInstanceOfSatisfying(com.visionguard.backend.service.InspectionException.class,e->assertThat(e.code()).isEqualTo("PDF_EXTRACTION_TIMEOUT"));
            assertThat(started.getCount()).isZero();
        } finally { release.countDown(); p.close(); }
    }
    @Test void normalizationPreservesParagraphsIdentifiersAndThresholds() {
        assertThat(PdfTextProcessor.normalize(" CAJA-006\t 12 mm\r\n\r\n 5 kg\n\n\nTexto ")).isEqualTo("CAJA-006 12 mm\n\n5 kg\n\nTexto");
    }
}
