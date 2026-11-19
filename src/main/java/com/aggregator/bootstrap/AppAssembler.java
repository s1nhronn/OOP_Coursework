package com.aggregator.bootstrap;

import com.aggregator.aggregator.AggregatorService;
import com.aggregator.aggregator.DataPipelineService;
import com.aggregator.aggregator.SourceRegistry;
import com.aggregator.cli.CliApplication;
import com.aggregator.cli.ConsolePrinter;
import com.aggregator.cli.FetchCommand;
import com.aggregator.cli.ReadCommand;
import com.aggregator.cli.SourcesCommand;
import com.aggregator.http.HttpClientConfig;
import com.aggregator.http.HttpClientGateway;
import com.aggregator.http.JavaHttpClientGateway;
import com.aggregator.source.ApiSource;
import com.aggregator.source.HackerNewsApiSource;
import com.aggregator.source.OpenMeteoApiSource;
import com.aggregator.source.UsgsEarthquakeApiSource;
import com.aggregator.storage.CsvDataStorage;
import com.aggregator.storage.DataStorage;
import com.aggregator.storage.JsonDataStorage;
import com.aggregator.storage.StorageRegistry;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.dataformat.csv.CsvMapper;
import com.fasterxml.jackson.dataformat.csv.CsvParser;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

import java.io.PrintStream;
import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.Executors;

public final class AppAssembler {

    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(5);
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(10);
    private static final String USER_AGENT = "api-aggregator/1.0.0";

    private static final String OPEN_METEO_URL = "https://api.open-meteo.com/v1/forecast";
    private static final double DEFAULT_LATITUDE = 55.7558;
    private static final double DEFAULT_LONGITUDE = 37.6173;

    private static final String USGS_URL = "https://earthquake.usgs.gov/fdsnws/event/1/query";
    private static final double DEFAULT_MIN_MAGNITUDE = 4.0;

    private static final String HACKER_NEWS_URL = "https://hn.algolia.com/api/v1/search";
    private static final String DEFAULT_HN_QUERY = "java";

    private AppAssembler() {
    }

    public static CliApplication assemble() {
        return assemble(System.out, System.err);
    }

    public static CliApplication assemble(PrintStream out, PrintStream err) {
        Clock clock = Clock.systemUTC();

        HttpClientConfig httpConfig = new HttpClientConfig(CONNECT_TIMEOUT, REQUEST_TIMEOUT, USER_AGENT);
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(httpConfig.connectTimeout())
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
        HttpClientGateway httpGateway = new JavaHttpClientGateway(httpClient, httpConfig);

        ObjectMapper jsonMapper = new ObjectMapper()
                .registerModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

        CsvMapper csvMapper = CsvMapper.builder()
                .addModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
                .enable(CsvParser.Feature.EMPTY_STRING_AS_NULL)
                .build();

        List<ApiSource> sources = List.of(
                new OpenMeteoApiSource(httpGateway, jsonMapper, clock,
                        OPEN_METEO_URL, DEFAULT_LATITUDE, DEFAULT_LONGITUDE),
                new UsgsEarthquakeApiSource(httpGateway, jsonMapper, clock,
                        USGS_URL, DEFAULT_MIN_MAGNITUDE),
                new HackerNewsApiSource(httpGateway, jsonMapper, clock,
                        HACKER_NEWS_URL, DEFAULT_HN_QUERY));
        SourceRegistry sourceRegistry = new SourceRegistry(sources);

        AggregatorService aggregatorService = new AggregatorService(
                sourceRegistry,
                Executors::newVirtualThreadPerTaskExecutor,
                clock);

        List<DataStorage> storages = List.of(
                new JsonDataStorage(jsonMapper),
                new CsvDataStorage(csvMapper));
        StorageRegistry storageRegistry = new StorageRegistry(storages);

        DataPipelineService pipelineService = new DataPipelineService(
                aggregatorService, storageRegistry, sourceRegistry);

        ConsolePrinter printer = new ConsolePrinter(out, err);
        FetchCommand fetchCommand = new FetchCommand(pipelineService, printer);
        ReadCommand readCommand = new ReadCommand(pipelineService, printer);
        SourcesCommand sourcesCommand = new SourcesCommand(pipelineService, printer);

        return new CliApplication(fetchCommand, readCommand, sourcesCommand, printer);
    }
}
