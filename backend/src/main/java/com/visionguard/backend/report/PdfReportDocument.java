package com.visionguard.backend.report;

import com.visionguard.backend.dto.InspectionDetail;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;

import java.awt.Color;
import java.io.IOException;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Maquetación por flujo: mide cada línea, pagina y divide filas sin truncarlas. Instancia por PDF. */
final class PdfReportDocument implements AutoCloseable {
    static final Color NAVY = new Color(15, 23, 42);
    static final Color BLUE = new Color(37, 99, 235);
    static final Color GRAY = new Color(71, 85, 105);
    private static final Color BORDER = new Color(226, 232, 240);
    private static final Color LIGHT = new Color(248, 250, 252);
    private static final float MARGIN = 42;
    private static final float BOTTOM = 72;
    private static final float WIDTH = PDRectangle.A4.getWidth() - MARGIN * 2;
    private static final float LEADING = 14;
    private static final float PARAGRAPH_GAP = 3;
    private static final float SECTION_HEIGHT = 24;
    private final PDDocument document;
    private final PDType0Font regular;
    private final PDType0Font bold;
    private final Map<String, String> glyphs = new HashMap<>();
    private PDPageContentStream stream;
    private float y;
    private boolean escapedUnicode;

    PdfReportDocument(PDDocument document) throws IOException {
        this.document = document;
        regular = font("/fonts/NotoSans-Regular.ttf");
        bold = font("/fonts/NotoSans-Bold.ttf");
        newPage();
    }

    private PDType0Font font(String path) throws IOException {
        try (var input = PdfReportDocument.class.getResourceAsStream(path)) {
            if (input == null) throw new IOException("Report font unavailable");
            return PDType0Font.load(document, input, true);
        }
    }

    private void newPage() throws IOException {
        if (stream != null) stream.close();
        var page = new PDPage(PDRectangle.A4);
        document.addPage(page);
        stream = new PDPageContentStream(document, page);
        float top = PDRectangle.A4.getHeight() - MARGIN;
        // Escudo y trazo de inspección, dibujados como vectores.
        stream.setStrokingColor(BLUE);
        stream.setLineWidth(1.6f);
        stream.moveTo(MARGIN, top - 4); stream.lineTo(MARGIN + 10, top);
        stream.lineTo(MARGIN + 20, top - 4); stream.lineTo(MARGIN + 20, top - 15);
        stream.curveTo(MARGIN + 20, top - 23, MARGIN + 10, top - 28, MARGIN + 10, top - 28);
        stream.curveTo(MARGIN + 10, top - 28, MARGIN, top - 23, MARGIN, top - 15);
        stream.closePath(); stream.stroke();
        stream.moveTo(MARGIN - 2, top - 13); stream.lineTo(MARGIN + 22, top - 13); stream.stroke();
        text("VisionGuard", MARGIN + 31, top - 20, 20, true, NAVY);
        text("CONTROL DE CALIDAD", PDRectangle.A4.getWidth() - MARGIN - 127, top - 17, 9, true, GRAY);
        line(MARGIN, top - 39, MARGIN + WIDTH, top - 39, BORDER);
        y = top - 60;
    }

    private void ensure(float height) throws IOException {
        if (y - height < BOTTOM) newPage();
    }

    void title(String title) throws IOException {
        ensure(40);
        text(title, MARGIN, y - 20, 20, true, NAVY);
        y -= 36;
    }

    void section(String title) throws IOException {
        section(title, LEADING + PARAGRAPH_GAP);
    }

    void section(String title, float followingHeight) throws IOException {
        ensure(SECTION_HEIGHT + followingHeight);
        fill(MARGIN, y - 14, 3, 13, BLUE);
        text(title, MARGIN + 11, y - 12, 12, true, NAVY);
        y -= SECTION_HEIGHT;
    }

    void paragraph(String value) throws IOException { paragraph(value, GRAY, false); }

    void paragraph(String value, Color color, boolean strong) throws IOException {
        for (var line : wrap(value, WIDTH, 10, strong)) {
            ensure(LEADING);
            text(line, MARGIN, y - 10, 10, strong, color);
            y -= LEADING;
        }
        y -= PARAGRAPH_GAP;
    }

    void image(PDImageXObject image) throws IOException {
        float scale = Math.min(WIDTH / image.getWidth(), 230f / image.getHeight());
        float width = image.getWidth() * scale;
        float height = image.getHeight() * scale;
        ensure(height + 10);
        stream.drawImage(image, MARGIN + (WIDTH - width) / 2, y - height, width, height);
        y -= height + 10;
    }

    void visualSummary(InspectionDetail inspection) throws IOException {
        var cards = ReportSummaryCards.forInspection(inspection);
        if (cards.isEmpty()) {
            section("Resumen visual de la inspección");
            paragraph("No hay categorías de defecto registradas.");
            return;
        }
        var layout = ReportSummaryCards.layout(cards.size(), WIDTH);
        // Reservar todo el bloque mantiene el título y las tarjetas juntos en la misma página.
        section("Resumen visual de la inspección", layout.height() + 8);
        for (int i = 0; i < cards.size(); i++) {
            var card = cards.get(i);
            var position = layout.positions().get(i);
            ReportSummaryCards.draw(stream, MARGIN + position.x(), y - position.offsetY(), card,
                    (value, centerX, baseline) -> text(value, centerX - bold.getStringWidth(value) / 1000 * ReportSummaryCards.LABEL_SIZE / 2,
                            baseline, ReportSummaryCards.LABEL_SIZE, true, card.text()));
        }
        y -= layout.height() + 8;
    }

    void defectTable(List<List<String>> rows) throws IOException {
        float[] widths = { 124, 137, WIDTH - 261 };
        String[] headers = { "Defecto / gravedad", "Ubicación aproximada", "Descripción" };
        ensure(64);
        tableHeader(headers, widths);
        for (int rowIndex = 0; rowIndex < rows.size(); rowIndex++) {
            var cells = new ArrayList<List<String>>();
            for (int i = 0; i < 3; i++) cells.add(wrap(rows.get(rowIndex).get(i), widths[i] - 16, 9, false));
            int lineCount = cells.stream().mapToInt(List::size).max().orElse(1);
            int offset = 0;
            while (offset < lineCount) {
                int available = (int) ((y - BOTTOM - 12) / 13);
                int minimum = offset > 0 ? Math.max(3, cells.getFirst().size()) : 3;
                if (available < Math.min(minimum, lineCount - offset) || (offset > 0 && available < cells.getFirst().size())) {
                    newPage(); tableHeader(headers, widths);
                    available = (int) ((y - BOTTOM - 12) / 13);
                }
                int take = Math.min(lineCount - offset, available);
                // Repetir la identidad del defecto en las continuaciones sin perder las líneas largas.
                int heightLines = Math.max(take, offset > 0 ? cells.getFirst().size() : take);
                float height = heightLines * 13 + 12;
                fill(MARGIN, y - height, WIDTH, height, rowIndex % 2 == 0 ? LIGHT : Color.WHITE);
                float x = MARGIN;
                for (int column = 0; column < 3; column++) {
                    var lines = cells.get(column);
                    int start = column == 0 && offset > 0 ? 0 : offset;
                    int count = column == 0 && start == 0 ? Math.min(heightLines, lines.size()) : take;
                    for (int j = 0; j < count && start + j < lines.size(); j++) {
                        text(lines.get(start + j), x + 8, y - 16 - j * 13, 9, false, NAVY);
                    }
                    line(x, y, x, y - height, BORDER);
                    x += widths[column];
                }
                line(x, y, x, y - height, BORDER);
                line(MARGIN, y - height, MARGIN + WIDTH, y - height, BORDER);
                y -= height;
                offset += take;
            }
        }
        y -= 16;
    }

    private void tableHeader(String[] headers, float[] widths) throws IOException {
        fill(MARGIN, y - 28, WIDTH, 28, NAVY);
        float x = MARGIN;
        for (int i = 0; i < headers.length; i++) {
            text(headers[i], x + 8, y - 18, 9, true, Color.WHITE);
            x += widths[i];
        }
        y -= 28;
    }

    /** Tabla de ancho variable para consolidados. Divide cualquier celda larga y repite encabezados. */
    void consolidatedTable(List<String> headers, float[] proportions, List<List<String>> rows) throws IOException {
        float[] widths = new float[proportions.length];
        for (int i = 0; i < widths.length; i++) widths[i] = WIDTH * proportions[i];
        var heading = new ArrayList<List<String>>();
        for (int i = 0; i < headers.size(); i++) heading.add(wrap(headers.get(i), widths[i] - 10, 8, true));
        float headerHeight = heading.stream().mapToInt(List::size).max().orElse(1) * 12 + 12;
        ensure(headerHeight + 38);
        consolidatedHeader(heading, widths, headerHeight);
        for (int row = 0; row < rows.size(); row++) {
            var cells = new ArrayList<List<String>>();
            for (int i = 0; i < widths.length; i++) cells.add(wrap(rows.get(row).get(i), widths[i] - 10, 8, false));
            int count = cells.stream().mapToInt(List::size).max().orElse(1);
            int offset = 0;
            while (offset < count) {
                int available = (int) ((y - BOTTOM - 12) / 12);
                // Mantener juntas las filas que caben completas en una página nueva.
                float pageCapacity = PDRectangle.A4.getHeight() - MARGIN - 60 - headerHeight - BOTTOM;
                if (available < 1 || (offset == 0 && count > available && count * 12 + 12 <= pageCapacity)) {
                    newPage();
                    consolidatedHeader(heading, widths, headerHeight);
                    available = (int) ((y - BOTTOM - 12) / 12);
                }
                int take = Math.min(count - offset, available);
                float height = take * 12 + 12;
                fill(MARGIN, y - height, WIDTH, height, row % 2 == 0 ? LIGHT : Color.WHITE);
                float x = MARGIN;
                for (int col = 0; col < widths.length; col++) {
                    var cell = cells.get(col);
                    for (int j = 0; j < take && offset + j < cell.size(); j++)
                        text(cell.get(offset + j), x + 5, y - 14 - j * 12, 8, false, NAVY);
                    if (col == 0 && offset >= cell.size())
                        text("(continúa)", x + 5, y - 14, 8, false, GRAY);
                    line(x, y, x, y - height, BORDER);
                    x += widths[col];
                }
                line(x, y, x, y - height, BORDER);
                line(MARGIN, y - height, MARGIN + WIDTH, y - height, BORDER);
                y -= height;
                offset += take;
            }
        }
        y -= 16;
    }

    private void consolidatedHeader(List<List<String>> cells, float[] widths, float height) throws IOException {
        fill(MARGIN, y - height, WIDTH, height, NAVY);
        float x = MARGIN;
        for (int i = 0; i < cells.size(); i++) {
            for (int j = 0; j < cells.get(i).size(); j++)
                text(cells.get(i).get(j), x + 5, y - 14 - j * 12, 8, true, Color.WHITE);
            x += widths[i];
        }
        y -= height;
    }

    void defectBar(String label, long count, long maximum, Color color) throws IOException {
        var lines = wrap(label, WIDTH * .53f, 9, false);
        float height = Math.max(26, lines.size() * 13 + 9);
        ensure(height);
        for (int j = 0; j < lines.size(); j++) text(lines.get(j), MARGIN, y - 12 - j * 13, 9, false, NAVY);
        float left = MARGIN + WIDTH * .56f;
        float barWidth = WIDTH * .34f;
        fill(left, y - 15, barWidth, 10, LIGHT);
        if (maximum > 0 && count > 0) fill(left, y - 15, barWidth * count / maximum, 10, color);
        text(Long.toString(count), left + barWidth + 9, y - 13, 9, true, NAVY);
        y -= height;
    }

    void finish() throws IOException {
        if (escapedUnicode) paragraph("Nota tipográfica: los caracteres que no contiene la fuente se conservan mediante su código Unicode [U+XXXX].");
        stream.close(); stream = null;
        int total = document.getNumberOfPages();
        for (int i = 0; i < total; i++) {
            try (var footer = new PDPageContentStream(document, document.getPage(i), PDPageContentStream.AppendMode.APPEND, true, true)) {
                stream = footer;
                line(MARGIN, 55, MARGIN + WIDTH, 55, BORDER);
                text("Evaluación preliminar asistida por IA", MARGIN, 39, 7.5f, false, GRAY);
                text("Página " + (i + 1) + " de " + total, MARGIN + WIDTH - 73, 39, 8, false, GRAY);
            } finally { stream = null; }
        }
    }

    private void fill(float x, float bottom, float width, float height, Color color) throws IOException {
        stream.setNonStrokingColor(color); stream.addRect(x, bottom, width, height); stream.fill();
    }

    private void line(float x1, float y1, float x2, float y2, Color color) throws IOException {
        stream.setStrokingColor(color); stream.setLineWidth(.5f);
        stream.moveTo(x1, y1); stream.lineTo(x2, y2); stream.stroke();
    }

    private void text(String value, float x, float baseline, float size, boolean strong, Color color) throws IOException {
        stream.beginText(); stream.setFont(strong ? bold : regular, size); stream.setNonStrokingColor(color);
        stream.newLineAtOffset(x, baseline); stream.showText(visible(value, strong)); stream.endText();
    }

    private String visible(String value, boolean strong) throws IOException {
        var result = new StringBuilder();
        var font = strong ? bold : regular;
        for (int cp : Normalizer.normalize(value, Normalizer.Form.NFC).codePoints().toArray()) {
            if (cp == '\n') { result.append('\n'); continue; }
            if (cp == '\t') { result.append("    "); continue; }
            var key = (strong ? "b" : "r") + cp;
            var glyph = glyphs.get(key);
            if (glyph == null) {
                glyph = new String(Character.toChars(cp));
                try { font.encode(glyph); }
                catch (IllegalArgumentException ex) { glyph = "[U+" + String.format("%04X", cp) + "]"; escapedUnicode = true; }
                glyphs.put(key, glyph);
            }
            result.append(glyph);
        }
        return result.toString();
    }

    private List<String> wrap(String value, float width, float size, boolean strong) throws IOException {
        var font = strong ? bold : regular;
        var result = new ArrayList<String>();
        for (var paragraph : visible(value.replace("\r\n", "\n").replace('\r', '\n'), strong).split("\n", -1)) {
            if (paragraph.isEmpty()) { result.add(""); continue; }
            int start = 0;
            while (start < paragraph.length()) {
                int end = start;
                int space = -1;
                float measured = 0;
                while (end < paragraph.length()) {
                    int cp = paragraph.codePointAt(end);
                    var glyph = new String(Character.toChars(cp));
                    float nextWidth = font.getStringWidth(glyph) / 1000 * size;
                    if (measured + nextWidth > width && end > start) break;
                    measured += nextWidth;
                    if (Character.isWhitespace(cp)) space = end;
                    end += Character.charCount(cp);
                }
                if (end < paragraph.length() && space > start) end = space;
                result.add(paragraph.substring(start, end).stripTrailing());
                start = end;
                while (start < paragraph.length() && Character.isWhitespace(paragraph.charAt(start))) start++;
            }
        }
        return result;
    }

    @Override public void close() throws IOException { if (stream != null) stream.close(); }
}
