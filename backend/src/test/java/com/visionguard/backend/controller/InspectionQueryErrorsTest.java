package com.visionguard.backend.controller;

import com.visionguard.backend.service.InspectionImageService;
import com.visionguard.backend.service.InspectionQueryService;
import com.visionguard.backend.service.SupabaseStorageService;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class InspectionQueryErrorsTest {
    @ParameterizedTest
    @ValueSource(strings = {"", "/stats", "/00000000-0000-0000-0000-000000000001",
            "/00000000-0000-0000-0000-000000000001/image"})
    void queryFailuresReturnSanitizedJsonForAllEndpoints(String path) throws Exception {
        var queries = mock(InspectionQueryService.class);
        var storage = mock(SupabaseStorageService.class);
        var failure = new DataAccessResourceFailureException("private-connection-details secret-placeholder");
        when(queries.history(anyInt(), anyInt(), any(), any(), any(), any(), any())).thenThrow(failure);
        when(queries.stats(any(), any())).thenThrow(failure);
        when(queries.detail(any())).thenThrow(failure);
        when(queries.imagePath(any())).thenThrow(failure);
        var mvc = MockMvcBuilders.standaloneSetup(new InspectionQueryController(queries,
                        new InspectionImageService(queries, storage)))
                .setControllerAdvice(new InspectionExceptionHandler()).build();
        mvc.perform(get("/api/inspections" + path)).andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("INSPECTION_QUERY_ERROR"))
                .andExpect(jsonPath("$.timestamp").isString())
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("private-connection-details"))))
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("secret-placeholder"))));
        verifyNoInteractions(storage);
    }
}
