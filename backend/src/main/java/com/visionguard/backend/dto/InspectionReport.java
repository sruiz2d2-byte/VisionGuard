package com.visionguard.backend.dto;

/** Documento efímero en memoria, reutilizable como descarga o futuro adjunto. */
public record InspectionReport(byte[] bytes, String filename) { }
