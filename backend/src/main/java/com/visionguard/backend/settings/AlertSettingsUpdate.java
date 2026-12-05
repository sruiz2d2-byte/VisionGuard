package com.visionguard.backend.settings;

import java.math.BigDecimal;

/** BigDecimal evita que un plazo fraccionario se trunque a un entero permitido al leer JSON. */
public record AlertSettingsUpdate(String recipient, BigDecimal responseTimeoutSeconds) { }
