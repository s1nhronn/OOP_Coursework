package com.aggregator.source;

import com.aggregator.http.ApiHttpException;
import com.aggregator.model.FetchOptions;
import com.aggregator.model.UnifiedRecord;

import java.io.IOException;
import java.util.List;
import java.util.Map;

public interface ApiSource {

    String getName();

    String getDescription();

    Map<String, String> validateAndNormalizeParams(Map<String, String> rawParams)
            throws InvalidSourceParametersException;

    default Map<String, String> canonicalTaskParams(Map<String, String> normalizedParams, FetchOptions options)
            throws InvalidSourceParametersException {
        return normalizedParams;
    }

    List<UnifiedRecord> fetch(Map<String, String> params, FetchOptions options)
            throws IOException, InterruptedException, ApiHttpException, SourceParseException,
            InvalidSourceParametersException;
}
