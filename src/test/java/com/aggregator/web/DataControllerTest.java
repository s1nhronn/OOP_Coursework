package com.aggregator.web;

import com.aggregator.model.StorageFormat;
import com.aggregator.model.UnifiedRecord;
import com.aggregator.polling.InvalidPollingRequestException;
import com.aggregator.polling.PollingDataResult;
import com.aggregator.polling.PollingService;
import com.aggregator.storage.StorageException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.core.JacksonException;

import java.time.Instant;
import java.util.List;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(DataController.class)
@ActiveProfiles("test")
class DataControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private PollingService pollingService;

    @Test
    void getDataAllAndFilteredBySourceReturn200() throws Exception {
        UnifiedRecord record = new UnifiedRecord(
                "open-meteo", "id-1", "Current weather", "weather", "humidity 98%",
                4.4, "°C", "https://api.open-meteo.com",
                Instant.parse("2026-12-13T10:00:00Z"),
                Instant.parse("2026-12-13T10:01:00Z"),
                List.of("type:current"));

        when(pollingService.readData(null)).thenReturn(
                new PollingDataResult(null, StorageFormat.JSON, "data/result.json", List.of(record)));
        when(pollingService.readData("open-meteo")).thenReturn(
                new PollingDataResult("open-meteo", StorageFormat.JSON, "data/result.json", List.of(record)));

        mockMvc.perform(get("/data"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sourceFilter").doesNotExist())
                .andExpect(jsonPath("$.format").value("JSON"))
                .andExpect(jsonPath("$.count").value(1))
                .andExpect(jsonPath("$.records[0].source").value("open-meteo"));

        mockMvc.perform(get("/data").param("source", "open-meteo"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sourceFilter").value("open-meteo"))
                .andExpect(jsonPath("$.count").value(1))
                .andExpect(jsonPath("$.records[0].externalId").value("id-1"));
    }

    @Test
    void getDataWithBlankOrUnknownSourceReturns400() throws Exception {
        when(pollingService.readData(""))
                .thenThrow(new InvalidPollingRequestException("Query parameter 'source' must not be blank"));
        when(pollingService.readData("unknown"))
                .thenThrow(new InvalidPollingRequestException("Unknown source 'unknown'"));

        mockMvc.perform(get("/data").param("source", ""))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.path").value("/data"));

        mockMvc.perform(get("/data").param("source", "unknown"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.message").value("Unknown source 'unknown'"));
    }

    @Test
    void getDataWhenStorageFailsReturns500() throws Exception {
        when(pollingService.readData(null))
                .thenThrow(new StorageException("Corrupted CSV header"))
                .thenThrow(mock(JacksonException.class));

        mockMvc.perform(get("/data"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.status").value(500))
                .andExpect(jsonPath("$.error").value("Internal Server Error"))
                .andExpect(jsonPath("$.message").value("Storage error: Corrupted CSV header"))
                .andExpect(jsonPath("$.path").value("/data"));

        mockMvc.perform(get("/data"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.status").value(500))
                .andExpect(jsonPath("$.error").value("Internal Server Error"))
                .andExpect(jsonPath("$.path").value("/data"));
    }

    @Test
    void getDataWithUnsupportedAcceptHeaderReturns406NotAcceptable() throws Exception {
        when(pollingService.readData(null)).thenReturn(
                new PollingDataResult(null, StorageFormat.JSON, "data/result.json", List.of()));

        mockMvc.perform(get("/data").accept(MediaType.parseMediaType("text/csv")))
                .andExpect(status().isNotAcceptable())
                .andExpect(jsonPath("$.status").value(406))
                .andExpect(jsonPath("$.error").value("Not Acceptable"))
                .andExpect(jsonPath("$.path").value("/data"));
    }
}
