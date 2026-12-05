package com.visionguard.backend.settings;

/** Configuración pública de negocio; nunca contiene opciones ni secretos SMTP. */
public record AlertSettings(String recipient, int responseTimeoutSeconds) { }
