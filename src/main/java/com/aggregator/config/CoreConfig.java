package com.aggregator.config;

import com.aggregator.http.HttpClientConfig;
import com.aggregator.http.HttpClientGateway;
import com.aggregator.http.JavaHttpClientGateway;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.cfg.DateTimeFeature;
import tools.jackson.dataformat.csv.CsvMapper;
import tools.jackson.dataformat.csv.CsvReadFeature;

import java.net.http.HttpClient;
import java.time.Clock;

@Configuration
public class CoreConfig {

    @Bean
    public Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    public HttpClientConfig httpClientConfig(AggregatorProperties properties) {
        AggregatorProperties.HttpProperties http = properties.http();
        return new HttpClientConfig(http.connectTimeout(), http.requestTimeout(), http.userAgent());
    }

    @Bean(destroyMethod = "close")
    public HttpClient httpClient(HttpClientConfig config) {
        return HttpClient.newBuilder()
                .connectTimeout(config.connectTimeout())
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
    }

    @Bean
    public HttpClientGateway httpClientGateway(HttpClient httpClient, HttpClientConfig config) {
        return new JavaHttpClientGateway(httpClient, config);
    }

    @Bean
    public CsvMapper csvMapper() {
        return CsvMapper.builder()
                .disable(DateTimeFeature.WRITE_DATES_AS_TIMESTAMPS)
                .enable(CsvReadFeature.EMPTY_STRING_AS_NULL)
                .build();
    }
}
