package com.aggregator.polling;

import com.aggregator.aggregator.SourceRegistry;
import com.aggregator.config.AggregatorProperties;
import com.aggregator.http.HttpClientGateway;
import com.aggregator.model.PollTask;
import com.aggregator.model.StorageFormat;
import com.aggregator.model.UnifiedRecord;
import com.aggregator.model.WriteMode;
import com.aggregator.source.HackerNewsApiSource;
import com.aggregator.source.InvalidSourceParametersException;
import com.aggregator.source.OpenMeteoApiSource;
import com.aggregator.source.UsgsEarthquakeApiSource;
import com.aggregator.storage.DataStorageService;
import com.aggregator.storage.StorageTarget;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PollingServiceTest {

    private AggregatorProperties properties;
    private SourceRegistry sourceRegistry;
    private DataStorageService dataStorageService;
    private PollingScheduler scheduler;
    private PollingTaskHandler taskHandler;
    private PollingService service;

    @BeforeEach
    void setUp() {
        HttpClientGateway http = mock(HttpClientGateway.class);
        JsonMapper mapper = JsonMapper.builder().build();
        Clock clock = Clock.systemUTC();

        sourceRegistry = new SourceRegistry(List.of(
                new OpenMeteoApiSource(http, mapper, clock, "https://api.open-meteo.com/v1/forecast"),
                new UsgsEarthquakeApiSource(http, mapper, clock, "https://earthquake.usgs.gov/fdsnws/event/1/query"),
                new HackerNewsApiSource(http, mapper, clock, "https://hn.algolia.com/api/v1/search")));

        Map<String, AggregatorProperties.SourceProperties> sourcesConfig = new LinkedHashMap<>();
        sourcesConfig.put("open-meteo", new AggregatorProperties.SourceProperties(
                "https://api.open-meteo.com/v1/forecast",
                List.of(
                        Map.of("latitude", "55.7558", "longitude", "37.6173"),
                        Map.of("latitude", "52.5200", "longitude", "13.4050"))));
        sourcesConfig.put("usgs-earthquake", new AggregatorProperties.SourceProperties(
                "https://earthquake.usgs.gov/fdsnws/event/1/query",
                List.of(
                        Map.of("minmagnitude", "4.0", "orderby", "time"),
                        Map.of("minmagnitude", "5.5", "orderby", "magnitude"))));
        sourcesConfig.put("hacker-news", new AggregatorProperties.SourceProperties(
                "https://hn.algolia.com/api/v1/search",
                List.of(
                        Map.of("query", "java", "tags", "story"),
                        Map.of("query", "spring boot", "tags", "story"))));

        properties = new AggregatorProperties(
                new AggregatorProperties.HttpProperties(Duration.ofSeconds(5), Duration.ofSeconds(10), "test-ua"),
                new AggregatorProperties.PollingProperties(3, 10, 8, 5, Duration.ofSeconds(5)),
                new AggregatorProperties.StorageProperties(StorageFormat.JSON, WriteMode.OVERWRITE, Path.of("data/result.json")),
                new AggregatorProperties.LoggingProperties("logs/polling.log"),
                sourcesConfig);

        dataStorageService = mock(DataStorageService.class);
        scheduler = mock(PollingScheduler.class);
        taskHandler = mock(PollingTaskHandler.class);
        when(taskHandler.forTarget(any())).thenReturn(task -> {});

        service = new PollingService(properties, sourceRegistry, dataStorageService, scheduler, taskHandler);
    }

    @SuppressWarnings("unchecked")
    @Test
    void startWithNullParamsUsesAllDefaultsFromConfiguration() throws Exception {
        PollingStatusSnapshot snapshot = service.start(null);

        assertThat(snapshot.running()).isTrue();
        assertThat(snapshot.n()).isEqualTo(3);
        assertThat(snapshot.t()).isEqualTo(10);
        assertThat(snapshot.format()).isEqualTo(StorageFormat.JSON);
        assertThat(snapshot.mode()).isEqualTo(WriteMode.OVERWRITE);
        assertThat(snapshot.outputPath()).isEqualTo("data/result.json");
        assertThat(snapshot.activeTasksCount()).isEqualTo(6);
        assertThat(snapshot.activeSources()).containsOnlyKeys("open-meteo", "usgs-earthquake", "hacker-news");

        StorageTarget expectedTarget = new StorageTarget(Path.of("data/result.json"), StorageFormat.JSON);
        verify(dataStorageService).prepareForSession(expectedTarget, WriteMode.OVERWRITE);

        ArgumentCaptor<List<PollTask>> tasksCaptor = ArgumentCaptor.forClass(List.class);
        verify(scheduler).start(tasksCaptor.capture(), eq(3), eq(Duration.ofSeconds(10)), any());
        assertThat(tasksCaptor.getValue()).hasSize(6);
    }

    @Test
    void startReplacesParamsForSpecifiedSourceDeduplicatesAndAllowsNullForDefaults() throws Exception {
        Map<String, List<Map<String, String>>> requestedSources = new LinkedHashMap<>();
        requestedSources.put("open-meteo", List.of(
                Map.of("latitude", " 48.8566 ", "longitude", " 2.3522 "),
                Map.of("longitude", "2.3522", "latitude", "48.8566"))); // duplicate after normalization
        requestedSources.put("hacker-news", null); // use config defaults

        PollingStartParams request = new PollingStartParams(
                requestedSources, 2, 5, "csv", "append", null, 3);

        PollingStatusSnapshot snapshot = service.start(request);

        assertThat(snapshot.running()).isTrue();
        assertThat(snapshot.n()).isEqualTo(2);
        assertThat(snapshot.t()).isEqualTo(5);
        assertThat(snapshot.format()).isEqualTo(StorageFormat.CSV);
        assertThat(snapshot.mode()).isEqualTo(WriteMode.APPEND);
        // Only format specified -> default output path extension aligned to .csv
        assertThat(snapshot.outputPath()).isEqualTo("data/result.csv");
        assertThat(snapshot.activeSources()).containsOnlyKeys("open-meteo", "hacker-news");
        assertThat(snapshot.activeSources().get("open-meteo")).hasSize(1);
        assertThat(snapshot.activeSources().get("hacker-news")).hasSize(2);
        assertThat(snapshot.activeTasksCount()).isEqualTo(3);

        verify(dataStorageService).prepareForSession(
                new StorageTarget(Path.of("data/result.csv"), StorageFormat.CSV), WriteMode.APPEND);
    }

    @Test
    void startChecks409Before400AndNeverOverwritesOutputFileOnRejectedRequests() throws Exception {
        // Already running -> 409 even if parameters are invalid
        when(scheduler.isRunning()).thenReturn(true);
        PollingStartParams invalidParams = new PollingStartParams(Map.of(), 0, 0, "xml", "bad", " ", 999);

        assertThatThrownBy(() -> service.start(invalidParams))
                .isInstanceOf(PollingAlreadyRunningException.class);
        verify(dataStorageService, never()).prepareForSession(any(), any());

        // Not running -> 400 checks, none may touch prepareForSession
        when(scheduler.isRunning()).thenReturn(false);

        assertThatThrownBy(() -> service.start(new PollingStartParams(null, 0, 10, null, null, null, null)))
                .isInstanceOf(InvalidPollingRequestException.class);
        assertThatThrownBy(() -> service.start(new PollingStartParams(null, 9, 10, null, null, null, null)))
                .isInstanceOf(InvalidPollingRequestException.class);
        assertThatThrownBy(() -> service.start(new PollingStartParams(null, 2, 0, null, null, null, null)))
                .isInstanceOf(InvalidPollingRequestException.class);
        assertThatThrownBy(() -> service.start(new PollingStartParams(null, 2, 5, "json", null, "data/out.csv", null)))
                .isInstanceOf(InvalidPollingRequestException.class)
                .hasMessageContaining("Conflicting");
        assertThatThrownBy(() -> service.start(new PollingStartParams(null, 2, 5, "xml", null, null, null)))
                .isInstanceOf(InvalidPollingRequestException.class);
        assertThatThrownBy(() -> service.start(new PollingStartParams(null, 2, 5, null, "bad", null, null)))
                .isInstanceOf(InvalidPollingRequestException.class);
        assertThatThrownBy(() -> service.start(new PollingStartParams(null, 2, 5, null, null, "   ", null)))
                .isInstanceOf(InvalidPollingRequestException.class);
        assertThatThrownBy(() -> service.start(new PollingStartParams(Map.of(), 2, 5, null, null, null, null)))
                .isInstanceOf(InvalidPollingRequestException.class);
        assertThatThrownBy(() -> service.start(new PollingStartParams(
                Map.of("open-meteo", List.of()), 2, 5, null, null, null, null)))
                .isInstanceOf(InvalidPollingRequestException.class);
        assertThatThrownBy(() -> service.start(new PollingStartParams(
                Map.of("unknown-api", List.of(Map.of("a", "b"))), 2, 5, null, null, null, null)))
                .isInstanceOf(InvalidPollingRequestException.class);
        assertThatThrownBy(() -> service.start(new PollingStartParams(
                null, 2, 5, null, null, "bad\u0000path.json", null)))
                .isInstanceOf(InvalidPathException.class);
        assertThatThrownBy(() -> service.start(new PollingStartParams(
                Map.of("open-meteo", List.of(Map.of("latitude", "999", "longitude", "0"))), 2, 5, null, null, null, null)))
                .isInstanceOf(InvalidSourceParametersException.class);

        verify(dataStorageService, never()).prepareForSession(any(), any());
        assertThat(service.getStatus().running()).isFalse();
    }

    @Test
    void startRollsBackTargetAndRemainsStoppedWhenPrepareOrSchedulerFails() throws Exception {
        // Case 1: prepareForSession fails
        doThrow(new IOException("disk full"))
                .when(dataStorageService)
                .prepareForSession(new StorageTarget(Path.of("data/custom.csv"), StorageFormat.CSV), WriteMode.OVERWRITE);

        PollingStartParams csvRequest = new PollingStartParams(null, 2, 5, null, "overwrite", "data/custom.csv", null);
        assertThatThrownBy(() -> service.start(csvRequest)).isInstanceOf(IOException.class);

        assertThat(service.getStatus().running()).isFalse();
        when(dataStorageService.readRecords(new StorageTarget(Path.of("data/result.json"), StorageFormat.JSON), Optional.empty()))
                .thenReturn(List.of());
        assertThat(service.readData(null).outputPath()).isEqualTo("data/result.json");

        // Case 2: scheduler.start fails -> currentTarget must roll back to data/result.json
        doThrow(new IllegalStateException("pool down"))
                .when(scheduler).start(any(), anyInt(), any(), any());
        PollingStartParams jsonCustom = new PollingStartParams(null, 2, 5, "json", "append", "data/other.json", null);
        assertThatThrownBy(() -> service.start(jsonCustom)).isInstanceOf(IllegalStateException.class);

        assertThat(service.getStatus().running()).isFalse();
        assertThat(service.readData(null).outputPath()).isEqualTo("data/result.json");
    }

    @Test
    void stopUpdatesSnapshotAndReadDataValidatesSourceQueryParam() throws Exception {
        service.start(PollingStartParams.defaults());
        PollingStatusSnapshot stopped = service.stop();

        assertThat(stopped.running()).isFalse();
        assertThat(stopped.activeSources()).isEmpty();
        assertThat(stopped.activeTasksCount()).isZero();
        verify(scheduler).stop();

        UnifiedRecord record = new UnifiedRecord(
                "open-meteo", "id-1", "Weather", "weather", "ok",
                1.0, "°C", "https://example.com", Instant.now(), Instant.now(), List.of());
        StorageTarget defaultTarget = new StorageTarget(Path.of("data/result.json"), StorageFormat.JSON);
        when(dataStorageService.readRecords(defaultTarget, Optional.of("open-meteo"))).thenReturn(List.of(record));

        PollingDataResult filtered = service.readData("OPEN-METEO");
        assertThat(filtered.sourceFilter()).isEqualTo("open-meteo");
        assertThat(filtered.records()).containsExactly(record);

        assertThatThrownBy(() -> service.readData(""))
                .isInstanceOf(InvalidPollingRequestException.class)
                .hasMessageContaining("blank");
        assertThatThrownBy(() -> service.readData("   "))
                .isInstanceOf(InvalidPollingRequestException.class)
                .hasMessageContaining("blank");
        assertThatThrownBy(() -> service.readData("nonexistent"))
                .isInstanceOf(InvalidPollingRequestException.class)
                .hasMessageContaining("Unknown source");
    }

    @Test
    void startRejectsDirectoryRootAndNonRegularOutputPathsWithBadRequest(@TempDir Path tempDir) throws Exception {
        Path regularFile = tempDir.resolve("regular.txt");
        Files.writeString(regularFile, "content");

        assertThatThrownBy(() -> service.start(new PollingStartParams(null, 2, 5, "json", "overwrite", "/", null)))
                .isInstanceOf(InvalidPollingRequestException.class);
        assertThatThrownBy(() -> service.start(
                new PollingStartParams(null, 2, 5, "json", "overwrite", tempDir.toString(), null)))
                .isInstanceOf(InvalidPollingRequestException.class)
                .hasMessageContaining("directory");
        assertThatThrownBy(() -> service.start(
                new PollingStartParams(null, 2, 5, "json", "append", tempDir.toString(), null)))
                .isInstanceOf(InvalidPollingRequestException.class)
                .hasMessageContaining("directory");
        assertThatThrownBy(() -> service.start(
                new PollingStartParams(null, 2, 5, "json", "overwrite", tempDir + "/nested/", null)))
                .isInstanceOf(InvalidPollingRequestException.class)
                .hasMessageContaining("directory");
        assertThatThrownBy(() -> service.start(
                new PollingStartParams(null, 2, 5, "json", "overwrite", regularFile.resolve("out.json").toString(), null)))
                .isInstanceOf(InvalidPollingRequestException.class)
                .hasMessageContaining("parent path is not a directory");

        verify(dataStorageService, never()).prepareForSession(any(), any());
        assertThat(service.getStatus().running()).isFalse();
    }

    @SuppressWarnings("unchecked")
    @Test
    void startDeduplicatesEquivalentTasksUsingCanonicalParamsWhileKeepingCompactLogParams() throws Exception {
        Map<String, List<Map<String, String>>> requestedSources = new LinkedHashMap<>();
        requestedSources.put("open-meteo", List.of(
                Map.of("latitude", "55.75", "longitude", "37.61"),
                Map.of("latitude", "+55.750", "longitude", "37.610", "forecast_days", "1", "timezone", "UTC")));
        requestedSources.put("usgs-earthquake", List.of(
                Map.of("minmagnitude", "4.0"),
                Map.of("minmagnitude", "4.00", "orderby", "time", "limit", "5")));
        requestedSources.put("hacker-news", List.of(
                Map.of("query", "java"),
                Map.of("query", "java", "tags", "story", "hitsPerPage", "5")));

        PollingStatusSnapshot snapshot = service.start(
                new PollingStartParams(requestedSources, 2, 5, "json", "overwrite", null, 5));

        assertThat(snapshot.activeTasksCount()).isEqualTo(3);
        assertThat(snapshot.activeSources().get("open-meteo"))
                .containsExactly(Map.of("latitude", "55.75", "longitude", "37.61"));
        assertThat(snapshot.activeSources().get("usgs-earthquake"))
                .containsExactly(Map.of("minmagnitude", "4.0"));
        assertThat(snapshot.activeSources().get("hacker-news"))
                .containsExactly(Map.of("query", "java"));

        ArgumentCaptor<List<PollTask>> tasksCaptor = ArgumentCaptor.forClass(List.class);
        verify(scheduler).start(tasksCaptor.capture(), eq(2), eq(Duration.ofSeconds(5)), any());
        assertThat(tasksCaptor.getValue()).hasSize(3);
        assertThat(tasksCaptor.getValue().getFirst().formattedParams()).isEqualTo("latitude=55.75,longitude=37.61");
    }

    @Test
    void preDestroyShutdownAndDrainingStatusStayConsistentWithSchedulerState() throws Exception {
        service.start(PollingStartParams.defaults());
        when(scheduler.isRunning()).thenReturn(true);
        assertThat(service.getStatus().running()).isTrue();

        // If stop() finishes while scheduler is still draining after timeout, status remains running=true
        PollingStatusSnapshot stillDraining = service.stop();
        assertThat(stillDraining.running()).isTrue();
        assertThat(service.getStatus().running()).isTrue();

        // Once unwinding finishes, status automatically reflects stopped
        when(scheduler.isRunning()).thenReturn(false);
        assertThat(service.getStatus().running()).isFalse();

        // @PreDestroy shutdown() stops scheduler and updates snapshot
        service.start(PollingStartParams.defaults());
        service.shutdown();
        assertThat(service.getStatus().running()).isFalse();
    }
}
