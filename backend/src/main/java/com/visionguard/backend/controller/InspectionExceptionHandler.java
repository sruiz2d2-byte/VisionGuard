package com.visionguard.backend.controller;

import com.visionguard.backend.dto.ApiError;
import com.visionguard.backend.service.InspectionException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;

import java.time.Instant;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.dao.DataAccessException;
import org.springframework.transaction.TransactionException;
import jakarta.persistence.PersistenceException;

@RestControllerAdvice
public class InspectionExceptionHandler {
    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ApiError> invalidJson() {
        return error(HttpStatus.BAD_REQUEST, "INVALID_REQUEST_BODY", "El cuerpo JSON falta o tiene un formato no válido.");
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    ResponseEntity<ApiError> invalidParameter() {
        return error(HttpStatus.BAD_REQUEST, "INVALID_PARAMETER", "El tipo o el formato de un parámetro no es válido.");
    }

    @ExceptionHandler({DataAccessException.class, TransactionException.class, PersistenceException.class})
    ResponseEntity<ApiError> queryFailed() {
        return error(HttpStatus.SERVICE_UNAVAILABLE, "INSPECTION_QUERY_ERROR", "No se pudo consultar la información de inspecciones.");
    }
    @ExceptionHandler(InspectionException.class)
    ResponseEntity<ApiError> inspectionError(InspectionException ex) {
        var builder = ResponseEntity.status(ex.status()).contentType(MediaType.APPLICATION_JSON);
        if (ex.retryAfter() != null) {
            builder.header(HttpHeaders.RETRY_AFTER, ex.retryAfter());
        }
        return builder.body(new ApiError(ex.code(), ex.getMessage(), Instant.now()));
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    ResponseEntity<ApiError> uploadTooLarge() {
        return error(HttpStatus.PAYLOAD_TOO_LARGE, "IMAGE_TOO_LARGE",
                "El archivo o la solicitud supera el límite multipart configurado.");
    }

    @ExceptionHandler({MissingServletRequestParameterException.class, MissingServletRequestPartException.class,
            MultipartException.class})
    ResponseEntity<ApiError> invalidMultipart() {
        return error(HttpStatus.BAD_REQUEST, "INVALID_MULTIPART",
                "Envía boxId e image mediante multipart/form-data.");
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    ResponseEntity<ApiError> unsupportedMediaType() {
        return error(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "UNSUPPORTED_MEDIA_TYPE",
                "La solicitud debe usar multipart/form-data.");
    }

    private ResponseEntity<ApiError> error(HttpStatus status, String code, String message) {
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON).body(new ApiError(code, message, Instant.now()));
    }
}
