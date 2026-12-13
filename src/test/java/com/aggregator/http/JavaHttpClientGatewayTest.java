package com.aggregator.http;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class JavaHttpClientGatewayTest {

    private final HttpClientConfig config = new HttpClientConfig(
            Duration.ofSeconds(3),
            Duration.ofSeconds(7),
            "api-aggregator/test");

    @SuppressWarnings("unchecked")
    @Test
    void getReturnsResponseDataAndSetsExpectedHeadersAndTimeout() throws Exception {
        HttpClient httpClient = mock(HttpClient.class);
        HttpResponse<String> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(200);
        when(response.body()).thenReturn("{\"ok\":true}");
        when(httpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class))).thenReturn(response);

        JavaHttpClientGateway gateway = new JavaHttpClientGateway(httpClient, config);
        URI uri = URI.create("https://api.example.com/data");

        HttpResponseData data = gateway.get(uri, Map.of("X-Custom", "value"));

        assertThat(data.statusCode()).isEqualTo(200);
        assertThat(data.body()).isEqualTo("{\"ok\":true}");

        ArgumentCaptor<HttpRequest> requestCaptor = ArgumentCaptor.forClass(HttpRequest.class);
        verify(httpClient).send(requestCaptor.capture(), any(HttpResponse.BodyHandler.class));
        HttpRequest sent = requestCaptor.getValue();
        assertThat(sent.uri()).isEqualTo(uri);
        assertThat(sent.method()).isEqualTo("GET");
        assertThat(sent.timeout()).contains(Duration.ofSeconds(7));
        assertThat(sent.headers().firstValue("Accept")).contains("application/json");
        assertThat(sent.headers().firstValue("User-Agent")).contains("api-aggregator/test");
        assertThat(sent.headers().firstValue("X-Custom")).contains("value");
    }

    @SuppressWarnings("unchecked")
    @Test
    void defaultGetWithoutHeadersDelegatesCorrectly() throws Exception {
        HttpClient httpClient = mock(HttpClient.class);
        HttpResponse<String> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(204);
        when(response.body()).thenReturn("");
        when(httpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class))).thenReturn(response);

        HttpClientGateway gateway = new JavaHttpClientGateway(httpClient, config);
        HttpResponseData data = gateway.get(URI.create("https://api.example.com/empty"));

        assertThat(data.statusCode()).isEqualTo(204);
        assertThat(data.body()).isEmpty();
    }

    @SuppressWarnings("unchecked")
    @Test
    void non2xxStatusThrowsApiHttpException() throws Exception {
        HttpClient httpClient = mock(HttpClient.class);
        HttpResponse<String> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(503);
        when(httpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class))).thenReturn(response);

        JavaHttpClientGateway gateway = new JavaHttpClientGateway(httpClient, config);
        URI uri = URI.create("https://api.example.com/fail");

        assertThatThrownBy(() -> gateway.get(uri))
                .isInstanceOf(ApiHttpException.class)
                .satisfies(ex -> {
                    ApiHttpException apiEx = (ApiHttpException) ex;
                    assertThat(apiEx.statusCode()).isEqualTo(503);
                    assertThat(apiEx.uri()).isEqualTo(uri);
                });
    }

    @SuppressWarnings("unchecked")
    @Test
    void ioExceptionPropagatesFromHttpClient() throws Exception {
        HttpClient httpClient = mock(HttpClient.class);
        when(httpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenThrow(new IOException("Connection reset"));

        JavaHttpClientGateway gateway = new JavaHttpClientGateway(httpClient, config);

        assertThatThrownBy(() -> gateway.get(URI.create("https://api.example.com/io-error")))
                .isInstanceOf(IOException.class)
                .hasMessageContaining("Connection reset");
    }

    @Test
    void httpClientConfigValidatesNullAndNonPositiveTimeouts() {
        assertThatThrownBy(() -> new HttpClientConfig(null, Duration.ofSeconds(1), "ua"))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new HttpClientConfig(Duration.ofSeconds(1), null, "ua"))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new HttpClientConfig(Duration.ofSeconds(1), Duration.ofSeconds(1), null))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new HttpClientConfig(Duration.ZERO, Duration.ofSeconds(1), "ua"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new HttpClientConfig(Duration.ofSeconds(1), Duration.ofSeconds(-1), "ua"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
