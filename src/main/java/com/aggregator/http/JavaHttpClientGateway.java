package com.aggregator.http;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Objects;

public final class JavaHttpClientGateway implements HttpClientGateway {

    private final HttpClient httpClient;
    private final HttpClientConfig config;

    public JavaHttpClientGateway(HttpClient httpClient, HttpClientConfig config) {
        this.httpClient = Objects.requireNonNull(httpClient, "httpClient must not be null");
        this.config = Objects.requireNonNull(config, "config must not be null");
    }

    @Override
    public HttpResponseData get(URI uri, Map<String, String> headers)
            throws IOException, InterruptedException, ApiHttpException {
        HttpRequest.Builder builder = HttpRequest.newBuilder(uri)
                .GET()
                .timeout(config.requestTimeout())
                .header("Accept", "application/json")
                .header("User-Agent", config.userAgent());
        headers.forEach(builder::header);

        HttpResponse<String> response = httpClient.send(
                builder.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));

        int status = response.statusCode();
        if (status < 200 || status >= 300) {
            throw new ApiHttpException(uri, status, "Unexpected HTTP status " + status + " from " + uri);
        }
        return new HttpResponseData(status, response.body());
    }
}
