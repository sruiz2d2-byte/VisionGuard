package com.visionguard.backend.report;

import com.visionguard.backend.product.ProductType;

import com.visionguard.backend.dto.InspectionDetail;
import com.visionguard.backend.dto.DefectDto.Type;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.util.Matrix;

import java.awt.Color;
import java.io.IOException;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;

/** Tarjetas e iconos originales trazados con vectores PDF, sin imágenes ni fuentes de iconos. */
final class ReportSummaryCards {
    static final float CARD_WIDTH = 138;
    static final float CARD_HEIGHT = 76;
    static final float GAP = 14;
    static final float LABEL_SIZE = 9.3f;
    private static final Color LIGHT = new Color(248, 250, 252);
    private static final Color BORDER = new Color(226, 232, 240);

    enum Icon { DENT, TEAR, DEFORMATION, OPEN_PACKAGING, LABEL_ISSUE, INSULATION_DAMAGE, EXPOSED_WIRES, CONNECTOR_DAMAGE, STRAIN_RELIEF_DAMAGE, VISIBLE_CORROSION, CABLE_CUT, CLEAN, NOT_EVALUABLE, USB_CLEAN, USB_NOT_EVALUABLE }
    record Card(Icon icon, String label, Color background, Color border, Color stroke, Color text) { }
    record Position(float x, float offsetY) { }
    record Layout(List<Position> positions, float height) { }
    @FunctionalInterface interface LabelWriter { void write(String label, float centerX, float baseline) throws IOException; }

    private ReportSummaryCards() { }

    static List<Card> forInspection(InspectionDetail inspection) {
        return switch (inspection.preliminaryStatus()) {
            case NO_VISIBLE_DEFECTS -> List.of(new Card(inspection.productType() == ProductType.USB_CABLE ? Icon.USB_CLEAN : Icon.CLEAN, "Sin defectos visibles",
                    new Color(240, 253, 244), new Color(187, 247, 208), new Color(22, 163, 74), new Color(21, 128, 61)));
            case NOT_EVALUABLE -> List.of(new Card(inspection.productType() == ProductType.USB_CABLE ? Icon.USB_NOT_EVALUABLE : Icon.NOT_EVALUABLE, "No evaluable",
                    new Color(255, 251, 235), new Color(253, 230, 138), new Color(217, 119, 6), new Color(146, 64, 14)));
            case DEFECTS_DETECTED -> {
                var types = EnumSet.noneOf(Type.class);
                inspection.defects().forEach(defect -> types.add(defect.type()));
                yield types.stream().map(type -> new Card(Icon.valueOf(type.name()), type == Type.STRAIN_RELIEF_DAMAGE ? "Unión dañada" : ReportLabels.defect(type),
                        LIGHT, BORDER, PdfReportDocument.BLUE, PdfReportDocument.NAVY)).toList();
            }
        };
    }

    static Layout layout(int count, float width) {
        if (count < 1 || count > 6 || width < CARD_WIDTH * 3 + GAP * 2) {
            throw new IllegalArgumentException("Invalid PDF card layout");
        }
        var positions = new ArrayList<Position>();
        for (int row = 0, remaining = count; remaining > 0; row++) {
            int columns = Math.min(3, remaining);
            float rowWidth = columns * CARD_WIDTH + (columns - 1) * GAP;
            float left = (width - rowWidth) / 2;
            for (int column = 0; column < columns; column++) {
                positions.add(new Position(left + column * (CARD_WIDTH + GAP), row * (CARD_HEIGHT + GAP)));
            }
            remaining -= columns;
        }
        int rows = (count + 2) / 3;
        return new Layout(List.copyOf(positions), rows * CARD_HEIGHT + (rows - 1) * GAP);
    }

    static void draw(PDPageContentStream stream, float x, float top, Card card, LabelWriter label) throws IOException {
        stream.saveGraphicsState();
        try {
            stream.setNonStrokingColor(card.background());
            stream.setStrokingColor(card.border());
            stream.setLineWidth(.7f);
            roundedRectangle(stream, x, top - CARD_HEIGHT, CARD_WIDTH, CARD_HEIGHT, 5);
            stream.fillAndStroke();
            stream.saveGraphicsState();
            try {
                stream.transform(Matrix.getTranslateInstance(x + (CARD_WIDTH - 48) / 2, top - 48));
                stream.setStrokingColor(card.stroke());
                stream.setNonStrokingColor(card.stroke());
                stream.setLineWidth(1.55f);
                stream.setLineCapStyle(1);
                stream.setLineJoinStyle(1);
                drawIcon(stream, card);
            } finally { stream.restoreGraphicsState(); }
            label.write(card.label(), x + CARD_WIDTH / 2, top - 64);
        } finally { stream.restoreGraphicsState(); }
    }

    private static void drawIcon(PDPageContentStream s, Card card) throws IOException {
        switch (card.icon()) {
            case DENT -> {
                path(s, 6, 29, 24, 38, 42, 29, 42, 10, 24, 1, 6, 10, 6, 17, 11, 21, 6, 25, 6, 29);
                boxSeams(s);
                path(s, 9, 24, 16, 22, 13, 17);
            }
            case TEAR -> {
                box(s);
                path(s, 33, 24, 29, 19, 35, 17, 30, 12, 34, 8);
            }
            case DEFORMATION -> {
                path(s, 6, 25, 24, 32, 43, 26, 38, 9, 21, 2, 8, 7, 6, 25);
                path(s, 6, 25, 23, 17, 43, 26);
                path(s, 23, 17, 21, 2);
                path(s, 12, 27, 17, 23, 23, 28, 30, 24, 36, 28);
            }
            case OPEN_PACKAGING -> {
                path(s, 11, 23, 24, 17, 37, 23, 37, 7, 24, 1, 11, 7, 11, 23);
                path(s, 24, 17, 24, 1);
                path(s, 11, 23, 24, 29, 37, 23);
                path(s, 11, 23, 2, 29, 15, 36, 24, 29, 33, 36, 46, 29, 37, 23);
                path(s, 11, 23, 3, 18, 16, 11, 24, 17);
                path(s, 37, 23, 45, 18, 32, 11, 24, 17);
            }
            case LABEL_ISSUE -> {
                box(s);
                path(s, 28, 21, 38, 26, 38, 20, 35, 18, 38, 15, 28, 10, 28, 21);
                path(s, 31, 19, 34, 20.5f);
                path(s, 31, 16, 33, 17);
            }
            case INSULATION_DAMAGE, EXPOSED_WIRES, CONNECTOR_DAMAGE, STRAIN_RELIEF_DAMAGE, VISIBLE_CORROSION, CABLE_CUT -> {
                cable(s);
                switch (card.icon()) {
                    case INSULATION_DAMAGE -> path(s, 18, 19, 22, 24, 26, 20, 30, 25);
                    case EXPOSED_WIRES -> { path(s, 19, 20, 21, 11, 24, 9); path(s, 24, 21, 27, 12, 30, 10); }
                    case CONNECTOR_DAMAGE -> path(s, 37, 28, 40, 34, 43, 29, 47, 34);
                    case STRAIN_RELIEF_DAMAGE -> path(s, 12, 17, 16, 22, 12, 26, 16, 30);
                    case VISIBLE_CORROSION -> { circle(s, 40, 24, 1); s.fill(); circle(s, 44, 22, 1); s.fill(); circle(s, 42, 27, 1); s.fill(); }
                    case CABLE_CUT -> { path(s, 20, 31, 28, 12); path(s, 28, 31, 20, 12); }
                    default -> throw new IllegalStateException("Unsupported USB icon");
                }
            }
            case CLEAN, NOT_EVALUABLE, USB_CLEAN, USB_NOT_EVALUABLE -> {
                if (card.icon() == Icon.USB_CLEAN || card.icon() == Icon.USB_NOT_EVALUABLE) cable(s); else box(s);
                s.setNonStrokingColor(card.background());
                circle(s, 36, 11, 8.5f); s.fillAndStroke();
                s.setNonStrokingColor(card.stroke());
                if (card.icon() == Icon.CLEAN || card.icon() == Icon.USB_CLEAN) {
                    path(s, 31.5f, 11, 35, 7.5f, 41, 14);
                } else {
                    s.moveTo(33, 14);
                    s.curveTo(33, 18, 40, 18, 39, 13.5f);
                    s.curveTo(38.5f, 11.5f, 36, 12, 36, 9.5f);
                    s.stroke();
                    circle(s, 36, 6.5f, .85f); s.fill();
                }
            }
        }
    }

    private static void cable(PDPageContentStream s) throws IOException {
        path(s, 2, 18, 12, 18, 12, 28, 2, 28, 2, 18);
        path(s, 36, 18, 46, 18, 46, 28, 36, 28, 36, 18);
        path(s, 5, 28, 5, 32, 9, 32, 9, 28);
        path(s, 39, 28, 39, 32, 43, 32, 43, 28);
        s.moveTo(12, 22); s.curveTo(22, 38, 26, 7, 36, 22); s.stroke();
    }

    private static void box(PDPageContentStream s) throws IOException {
        path(s, 6, 29, 24, 38, 42, 29, 42, 10, 24, 1, 6, 10, 6, 29);
        boxSeams(s);
    }

    private static void boxSeams(PDPageContentStream s) throws IOException {
        path(s, 6, 29, 24, 20, 42, 29);
        path(s, 24, 20, 24, 1);
        path(s, 16, 34, 33, 24.5f);
    }

    private static void path(PDPageContentStream s, float... points) throws IOException {
        s.moveTo(points[0], points[1]);
        for (int i = 2; i < points.length; i += 2) s.lineTo(points[i], points[i + 1]);
        s.stroke();
    }

    private static void circle(PDPageContentStream s, float cx, float cy, float radius) throws IOException {
        float k = radius * .55228475f;
        s.moveTo(cx + radius, cy);
        s.curveTo(cx + radius, cy + k, cx + k, cy + radius, cx, cy + radius);
        s.curveTo(cx - k, cy + radius, cx - radius, cy + k, cx - radius, cy);
        s.curveTo(cx - radius, cy - k, cx - k, cy - radius, cx, cy - radius);
        s.curveTo(cx + k, cy - radius, cx + radius, cy - k, cx + radius, cy);
        s.closePath();
    }

    private static void roundedRectangle(PDPageContentStream s, float x, float y, float w, float h, float r) throws IOException {
        float k = r * .55228475f;
        s.moveTo(x + r, y); s.lineTo(x + w - r, y);
        s.curveTo(x + w - r + k, y, x + w, y + r - k, x + w, y + r);
        s.lineTo(x + w, y + h - r);
        s.curveTo(x + w, y + h - r + k, x + w - r + k, y + h, x + w - r, y + h);
        s.lineTo(x + r, y + h);
        s.curveTo(x + r - k, y + h, x, y + h - r + k, x, y + h - r);
        s.lineTo(x, y + r);
        s.curveTo(x, y + r - k, x + r - k, y, x + r, y);
        s.closePath();
    }
}
