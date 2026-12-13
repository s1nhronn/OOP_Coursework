package com.aggregator;

import com.aggregator.http.HttpClientGateway;
import com.aggregator.http.HttpResponseData;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.everyItem;
import static org.hamcrest.Matchers.is;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class PollingIntegrationTest {

    private static final Path TEST_LOG_PATH = Path.of("target/test-logs/polling-integration.log");
    private static final Pattern AUDIT_LINE_PATTERN =
            Pattern.compile("^\\d{2}:\\d{2}:\\d{2}\\.\\d{3} \\[(START|END)] \\S+ .+$");

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JsonMapper jsonMapper;

    @MockitoBean
    private HttpClientGateway httpClientGateway;

    @TempDir
    Path tempDir;

    @AfterEach
    void stopPollingIfRunning() throws Exception {
        mockMvc.perform(post("/polling/stop"))
                .andExpect(status().isOk());
    }

    @Test
    void fullPollingLifecycleWritesDataFiltersAndLogsStartEnd() throws Exception {
        stubExternalApisWithSampleFixtures();

        int initialLogLines = Files.exists(TEST_LOG_PATH) ? Files.readAllLines(TEST_LOG_PATH).size() : 0;
        Path outputFile = tempDir.resolve("integration-result.json");

        String startBody = """
                {
                  "n": 2,
                  "t": 1,
                  "format": "json",
                  "mode": "overwrite",
                  "outputPath": "%s",
                  "limit": 2
                }
                """.formatted(outputFile.toString().replace("\\", "\\\\"));

        mockMvc.perform(post("/polling/start")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(startBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.running").value(true))
                .andExpect(jsonPath("$.n").value(2))
                .andExpect(jsonPath("$.t").value(1))
                .andExpect(jsonPath("$.activeTasksCount").value(6));

        // Duplicate start while running -> 409 Conflict
        mockMvc.perform(post("/polling/start"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409));

        // Status reflects active session
        mockMvc.perform(get("/polling/status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.running").value(true))
                .andExpect(jsonPath("$.activeSources['open-meteo'].length()").value(2))
                .andExpect(jsonPath("$.activeSources['usgs-earthquake'].length()").value(2))
                .andExpect(jsonPath("$.activeSources['hacker-news'].length()").value(2));

        // Wait until all 3 sources have persisted records
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            MvcResult result = mockMvc.perform(get("/data"))
                    .andExpect(status().isOk())
                    .andReturn();
            JsonNode root = jsonMapper.readTree(result.getResponse().getContentAsString());
            Set<String> observedSources = new HashSet<>();
            for (JsonNode item : root.get("records")) {
                observedSources.add(item.get("source").asString());
            }
            assertThat(observedSources).containsExactlyInAnyOrder("open-meteo", "usgs-earthquake", "hacker-news");
        });

        // Filter by valid source
        mockMvc.perform(get("/data").param("source", "open-meteo"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sourceFilter").value("open-meteo"))
                .andExpect(jsonPath("$.records[*].source", everyItem(is("open-meteo"))));

        // Blank & unknown ?source= -> 400 Bad Request
        mockMvc.perform(get("/data").param("source", ""))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/data").param("source", "unknown-source"))
                .andExpect(status().isBadRequest());

        // Stop polling
        mockMvc.perform(post("/polling/stop"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.running").value(false))
                .andExpect(jsonPath("$.activeTasksCount").value(0));

        // Verify newly written lines in test audit log file
        assertThat(Files.exists(TEST_LOG_PATH)).isTrue();
        List<String> allLines = Files.readAllLines(TEST_LOG_PATH);
        List<String> newLines = allLines.subList(initialLogLines, allLines.size());

        assertThat(newLines).isNotEmpty();
        assertThat(newLines).allMatch(line -> AUDIT_LINE_PATTERN.matcher(line).matches());
        assertThat(newLines).anyMatch(line -> line.contains("[START] open-meteo"));
        assertThat(newLines).anyMatch(line -> line.contains("[END] open-meteo") && line.endsWith(" OK"));
        assertThat(newLines).anyMatch(line -> line.contains("[END] usgs-earthquake") && line.endsWith(" OK"));
        assertThat(newLines).anyMatch(line -> line.contains("[END] hacker-news") && line.endsWith(" OK"));
    }

    @Test
    void startWithoutHttpBodyUsesApplicationDefaultsAndStopsCleanly() throws Exception {
        stubExternalApisWithSampleFixtures();

        mockMvc.perform(post("/polling/start"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.running").value(true))
                .andExpect(jsonPath("$.n").value(3))
                .andExpect(jsonPath("$.t").value(10))
                .andExpect(jsonPath("$.format").value("JSON"))
                .andExpect(jsonPath("$.mode").value("OVERWRITE"))
                .andExpect(jsonPath("$.outputPath").value("target/test-data/result.json"))
                .andExpect(jsonPath("$.activeTasksCount").value(6));

        mockMvc.perform(post("/polling/stop"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.running").value(false));
    }

    @Test
    void invalidOutputPathDirectoryAndWrongContentTypeReturn4xxInsteadOf500() throws Exception {
        String directoryBody = """
                {
                  "mode": "append",
                  "outputPath": "%s"
                }
                """.formatted(tempDir.toString().replace("\\", "\\\\"));

        mockMvc.perform(post("/polling/start")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(directoryBody))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400));

        mockMvc.perform(post("/polling/start")
                        .contentType(MediaType.TEXT_PLAIN)
                        .content("{\"n\":2}"))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(jsonPath("$.status").value(415));
    }

    private void stubExternalApisWithSampleFixtures() throws Exception {
        String openMeteoJson = Files.readString(Path.of("docs/samples/open-meteo.json"));
        String usgsJson = Files.readString(Path.of("docs/samples/usgs-earthquake.json"));
        String hnJson = Files.readString(Path.of("docs/samples/hacker-news.json"));

        when(httpClientGateway.get(any(URI.class))).thenAnswer(invocation -> {
            URI uri = invocation.getArgument(0);
            String host = uri.getHost();
            if ("api.open-meteo.com".equals(host)) {
                return new HttpResponseData(200, openMeteoJson);
            }
            if ("earthquake.usgs.gov".equals(host)) {
                return new HttpResponseData(200, usgsJson);
            }
            if ("hn.algolia.com".equals(host)) {
                return new HttpResponseData(200, hnJson);
            }
            throw new IllegalArgumentException("Unexpected URI in test: " + uri);
        });
    }
}
