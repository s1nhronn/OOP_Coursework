package com.aggregator.web;

import com.aggregator.model.StorageFormat;
import com.aggregator.model.WriteMode;
import com.aggregator.polling.InvalidPollingRequestException;
import com.aggregator.polling.PollingAlreadyRunningException;
import com.aggregator.polling.PollingService;
import com.aggregator.polling.PollingStartParams;
import com.aggregator.polling.PollingStatusSnapshot;
import com.aggregator.source.InvalidSourceParametersException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.file.InvalidPathException;
import java.util.List;
import java.util.Map;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(PollingController.class)
@ActiveProfiles("test")
class PollingControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private PollingService pollingService;

    @Test
    void startWithoutBodyUsesDefaultsAndReturns200() throws Exception {
        PollingStatusSnapshot snapshot = new PollingStatusSnapshot(
                true, 3, 10, StorageFormat.JSON, WriteMode.OVERWRITE, "data/result.json", 5,
                Map.of("open-meteo", List.of(Map.of("latitude", "55.7558", "longitude", "37.6173"))),
                1);
        when(pollingService.start(any())).thenReturn(snapshot);

        mockMvc.perform(post("/polling/start"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.running").value(true))
                .andExpect(jsonPath("$.n").value(3))
                .andExpect(jsonPath("$.t").value(10))
                .andExpect(jsonPath("$.format").value("JSON"))
                .andExpect(jsonPath("$.mode").value("OVERWRITE"))
                .andExpect(jsonPath("$.activeTasksCount").value(1));

        verify(pollingService).start(PollingStartParams.defaults());
    }

    @Test
    void startWithEmptyAndCustomJsonBodiesReturns200() throws Exception {
        PollingStatusSnapshot snapshot = new PollingStatusSnapshot(
                true, 2, 5, StorageFormat.CSV, WriteMode.APPEND, "data/custom.csv", 3,
                Map.of("hacker-news", List.of(Map.of("query", "java"))),
                1);
        when(pollingService.start(any())).thenReturn(snapshot);

        mockMvc.perform(post("/polling/start")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.running").value(true));

        String customBody = """
                {
                  "sources": {
                    "hacker-news": [ { "query": "java" } ]
                  },
                  "n": 2,
                  "t": 5,
                  "format": "csv",
                  "mode": "append",
                  "outputPath": "data/custom.csv",
                  "limit": 3
                }
                """;

        mockMvc.perform(post("/polling/start")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(customBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.format").value("CSV"))
                .andExpect(jsonPath("$.mode").value("APPEND"))
                .andExpect(jsonPath("$.outputPath").value("data/custom.csv"));
    }

    @Test
    void startWithInvalidRequestOrParamsOrMalformedJsonReturns400() throws Exception {
        when(pollingService.start(any()))
                .thenThrow(new InvalidPollingRequestException("Parameter 'n' must be >= 1"))
                .thenThrow(new InvalidSourceParametersException("Invalid latitude"))
                .thenThrow(new InvalidPathException("bad\u0000path", "Nul character not allowed"));

        mockMvc.perform(post("/polling/start")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"n\":0}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.error").value("Bad Request"))
                .andExpect(jsonPath("$.message").value("Parameter 'n' must be >= 1"))
                .andExpect(jsonPath("$.path").value("/polling/start"));

        mockMvc.perform(post("/polling/start")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sources\":{\"open-meteo\":[{\"latitude\":\"999\"}]}}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.message").value("Invalid latitude"));

        mockMvc.perform(post("/polling/start")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"outputPath\":\"bad\\u0000path\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400));

        mockMvc.perform(post("/polling/start")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{broken-json"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.path").value("/polling/start"));
    }

    @Test
    void startWhenAlreadyRunningReturns409Conflict() throws Exception {
        when(pollingService.start(any())).thenThrow(new PollingAlreadyRunningException("Polling is already running"));

        mockMvc.perform(post("/polling/start"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.error").value("Conflict"))
                .andExpect(jsonPath("$.message").value("Polling is already running"))
                .andExpect(jsonPath("$.path").value("/polling/start"));
    }

    @Test
    void stopStatusAndMethodNotAllowedBehaveCorrectly() throws Exception {
        PollingStatusSnapshot stopped = PollingStatusSnapshot.stopped(
                3, 10, StorageFormat.JSON, WriteMode.OVERWRITE, "data/result.json", 5);
        when(pollingService.stop()).thenReturn(stopped);
        when(pollingService.getStatus()).thenReturn(stopped);

        mockMvc.perform(post("/polling/stop"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.running").value(false))
                .andExpect(jsonPath("$.activeTasksCount").value(0));

        mockMvc.perform(get("/polling/status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.running").value(false))
                .andExpect(jsonPath("$.n").value(3));

        mockMvc.perform(delete("/polling/status"))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(jsonPath("$.status").value(405));
    }

    @Test
    void unsupportedMediaTypeAndUnknownPathReturn4xxInsteadOf500() throws Exception {
        mockMvc.perform(post("/polling/start")
                        .contentType(MediaType.TEXT_PLAIN)
                        .content("{\"n\":2}"))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(jsonPath("$.status").value(415))
                .andExpect(jsonPath("$.error").value("Unsupported Media Type"))
                .andExpect(jsonPath("$.path").value("/polling/start"));

        mockMvc.perform(get("/unknown-endpoint"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.error").value("Not Found"))
                .andExpect(jsonPath("$.path").value("/unknown-endpoint"));
    }
}
