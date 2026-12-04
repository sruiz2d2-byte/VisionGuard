package com.visionguard.backend.service;

import org.springframework.http.HttpStatus;

/** Mensajes controlados: nunca se propagan cuerpos ni credenciales del proveedor. */
public class InspectionException extends RuntimeException {
    private final HttpStatus status;
    private final String code;
    private final String retryAfter;

    public InspectionException(HttpStatus status, String code, String message) {
        this(status, code, message, null);
    }

    public InspectionException(HttpStatus status, String code, String message, String retryAfter) {
        super(message);
        this.status = status;
        this.code = code;
        this.retryAfter = retryAfter;
    }

    public HttpStatus status() { return status; }
    public String code() { return code; }
    public String retryAfter() { return retryAfter; }
}
