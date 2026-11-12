package com.aggregator.http;

import java.net.URI;
import java.util.Map;

public interface HttpClientGateway {

    HttpResponseData get(URI uri, Map<String, String> headers);

    default HttpResponseData get(URI uri) {
        return get(uri, Map.of());
    }
}
