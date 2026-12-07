package com.visionguard.backend.knowledge;

import org.springframework.boot.context.properties.bind.*;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import org.apache.pdfbox.pdmodel.*;
import org.apache.pdfbox.pdmodel.font.*;
import org.apache.pdfbox.pdmodel.encryption.*;
import java.io.ByteArrayOutputStream;
import java.util.*;

final class RagTestSupport {
    static RagSettings settings(Map<String,Object> custom) {
        var values=new HashMap<String,Object>();
        values.put("visionguard.rag.enabled",true); values.put("visionguard.rag.embedding-dimensions",3);
        custom.forEach((key,value)->values.put("visionguard.rag."+key,value));
        return new Binder(new MapConfigurationPropertySource(values)).bind("visionguard.rag",Bindable.of(RagSettings.class)).get();
    }
    static RagSettings settings() { return settings(Map.of()); }
    static byte[] pdf(String... pages) throws Exception { return pdf(false,pages); }
    static byte[] pdf(boolean encrypted,String... pages) throws Exception {
        try (var doc=new PDDocument(); var out=new ByteArrayOutputStream()) {
            for (String text:pages) {
                var page=new PDPage(); doc.addPage(page);
                if (!text.isEmpty()) try (var stream=new PDPageContentStream(doc,page)) {
                    stream.beginText(); stream.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA),10); stream.newLineAtOffset(30,700);
                    stream.showText(text); stream.endText();
                }
            }
            if (encrypted) doc.protect(new StandardProtectionPolicy("owner-password","reader-password",new AccessPermission()));
            doc.save(out); return out.toByteArray();
        }
    }
    static String text() { return "Revisar el cierre y registrar cualquier rotura visible. Umbral de referencia: 12 mm y carga de 5 kg."; }
}
