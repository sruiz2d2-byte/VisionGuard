package com.visionguard.backend.knowledge;

import com.visionguard.backend.dto.ApiError;
import com.visionguard.backend.service.InspectionException;
import org.springframework.core.annotation.Order;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.*;
import org.springframework.web.multipart.support.MissingServletRequestPartException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import java.time.Instant;

@Order(-10)
@RestControllerAdvice(assignableTypes=KnowledgeController.class)
public class KnowledgeExceptionHandler {
    @ExceptionHandler({MultipartException.class,MissingServletRequestPartException.class,MissingServletRequestParameterException.class})
    public ResponseEntity<ApiError> multipart(Exception ex) {
        boolean large=ex instanceof MaxUploadSizeExceededException;
        return error(large?413:400,large?"QUALITY_PDF_TOO_LARGE":"INVALID_DOCUMENT_UPLOAD",
                large?"El PDF supera el límite multipart del servidor.":"Envía el PDF en el campo file usando multipart/form-data.");
    }
    @ExceptionHandler({org.springframework.dao.DataAccessException.class,org.springframework.transaction.TransactionException.class})
    public ResponseEntity<ApiError> database() { return error(503,"KNOWLEDGE_DATABASE_UNAVAILABLE","No se pudo consultar el catálogo documental. Comprueba la migración 010 y los permisos del backend."); }
    private ResponseEntity<ApiError> error(int status,String code,String message) { return ResponseEntity.status(status).body(new ApiError(code,message,Instant.now())); }
}
