package com.visionguard.backend.knowledge;

import com.visionguard.backend.service.InspectionException;
import org.springframework.http.HttpStatus;

public final class KnowledgeErrors {
    private KnowledgeErrors() { }
    public static InspectionException error(int status, String code, String message) {
        return new InspectionException(HttpStatus.valueOf(status), code, message);
    }
    public static InspectionException invalidPdf(String message) { return error(400, "INVALID_QUALITY_PDF", message); }
    public static InspectionException busy() { return error(429, "RAG_BUSY", "Hay demasiadas operaciones documentales en curso. Reintenta más tarde."); }
    public static InspectionException missing() { return error(404, "DOCUMENT_NOT_FOUND", "El documento solicitado no existe."); }
    public static InspectionException conflict() { return error(409, "DOCUMENT_BUSY", "El documento está siendo procesado o eliminado. Actualiza su estado antes de reintentar."); }
}
