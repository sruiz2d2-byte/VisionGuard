package com.visionguard.backend.controller;

import com.visionguard.backend.notification.*;
import com.visionguard.backend.service.InspectionException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.Instant;
import java.util.UUID;

import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class InspectionNotificationControllerTest {
    private final NotificationOutbox outbox = mock(NotificationOutbox.class);
    private MockMvc mvc;
    private final UUID id = UUID.randomUUID();

    @BeforeEach void setUp() {
        mvc = MockMvcBuilders.standaloneSetup(new InspectionNotificationController(outbox))
                .setControllerAdvice(new InspectionExceptionHandler()).build();
    }

    @Test void returnsStatusAndTimestampWithoutSensitiveFieldsOrSideEffects() throws Exception {
        when(outbox.status(id)).thenReturn(new NotificationView(NotificationStatus.SENT, Instant.parse("2026-12-04T18:00:00Z")));
        mvc.perform(get("/api/inspections/{id}/notification", id)).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.status").value("SENT")).andExpect(jsonPath("$.sentAt").value("2026-12-04T18:00:00Z"))
                .andExpect(content().string(not(containsString("recipient"))));
        verify(outbox).status(id);
        verifyNoMoreInteractions(outbox);
    }

    @Test void invalidUuidDoesNotAccessOutbox() throws Exception {
        mvc.perform(get("/api/inspections/invalid/notification")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_INSPECTION_ID"));
        verifyNoInteractions(outbox);
    }

    @Test void missingInspectionReturns404() throws Exception {
        when(outbox.status(id)).thenThrow(new InspectionException(HttpStatus.NOT_FOUND, "INSPECTION_NOT_FOUND", "La inspección no existe."));
        mvc.perform(get("/api/inspections/{id}/notification", id)).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("INSPECTION_NOT_FOUND"));
    }
}
