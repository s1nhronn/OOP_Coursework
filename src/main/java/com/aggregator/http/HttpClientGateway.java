package com.aggregator.http;

import java.io.IOException;
import java.net.URI;
import java.util.Map;

public interface HttpClientGateway {

    HttpResponseData get(URI uri, Map<String, String> headers)
            throws IOException, InterruptedException, ApiHttpException;

    default HttpResponseData get(URI uri) throws IOException, InterruptedException, ApiHttpException {
        return get(uri, Map.of());
    }
}
