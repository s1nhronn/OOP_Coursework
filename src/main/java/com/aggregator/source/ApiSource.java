package com.aggregator.source;

import com.aggregator.http.ApiHttpException;
import com.aggregator.model.FetchOptions;
import com.aggregator.model.UnifiedRecord;

import java.io.IOException;
import java.util.List;

public interface ApiSource {

    String getName();

    String getDescription();

    List<UnifiedRecord> fetch(FetchOptions options)
            throws IOException, InterruptedException, ApiHttpException, SourceParseException;
}
