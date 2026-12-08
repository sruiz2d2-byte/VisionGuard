package com.visionguard.backend.product;

import com.visionguard.backend.dto.DefectDto.Type;
import com.visionguard.backend.dto.AnalysisResult;
import com.visionguard.backend.service.InspectionException;
import org.springframework.http.HttpStatus;
import java.util.Set;

/** Closed inspection profiles. box_id remains the compatible product identifier. */
public enum ProductType {
    BOX("Caja de cartón", Set.of(Type.DENT, Type.TEAR, Type.DEFORMATION, Type.OPEN_PACKAGING, Type.LABEL_ISSUE)),
    USB_CABLE("Cable USB", Set.of(Type.INSULATION_DAMAGE, Type.EXPOSED_WIRES, Type.CONNECTOR_DAMAGE,
            Type.STRAIN_RELIEF_DAMAGE, Type.VISIBLE_CORROSION, Type.CABLE_CUT));
    private final String label;
    private final Set<Type> defects;
    ProductType(String label, Set<Type> defects) { this.label = label; this.defects = defects; }
    public String label() { return label; }
    public Set<Type> defects() { return defects; }
    public static ProductType parse(String value) {
        try { return value == null ? null : valueOf(value); }
        catch (IllegalArgumentException ex) {
            throw new InspectionException(HttpStatus.BAD_REQUEST, "INVALID_PRODUCT_TYPE", "Producto no válido: usa BOX o USB_CABLE.");
        }
    }
    public void validate(AnalysisResult result) {
        if (result == null || result.defects() == null || result.defects().stream().anyMatch(d -> d == null || !defects.contains(d.type())))
            throw new InspectionException(HttpStatus.BAD_GATEWAY, "AI_INVALID_RESPONSE", "El análisis contiene defectos incompatibles con el producto.");
        if (this == USB_CABLE) {
            boolean consistent = result.preliminaryStatus() != null && switch (result.preliminaryStatus()) {
                case NOT_EVALUABLE -> result.defects().isEmpty() && result.estimatedSeverity() == AnalysisResult.Severity.UNKNOWN;
                case NO_VISIBLE_DEFECTS -> result.defects().isEmpty() && result.estimatedSeverity() == AnalysisResult.Severity.NONE;
                case DEFECTS_DETECTED -> !result.defects().isEmpty()
                        && result.defects().stream().allMatch(d -> d.estimatedSeverity() != null && d.estimatedSeverity() != AnalysisResult.Severity.NONE)
                        && result.estimatedSeverity() == result.defects().stream().map(d -> d.estimatedSeverity()).max(java.util.Comparator.naturalOrder()).orElse(null);
            };
            if (!consistent) throw new InspectionException(HttpStatus.BAD_GATEWAY, "AI_INVALID_RESPONSE", "Estado o gravedad USB incompatible con la evidencia visual.");
        }
    }
}
