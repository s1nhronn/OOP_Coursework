package com.aggregator.source;

import com.aggregator.model.FetchOptions;
import com.aggregator.model.UnifiedRecord;

import java.util.List;

public interface ApiSource {

    String getName();

    String getDescription();

    List<UnifiedRecord> fetch(FetchOptions options);
}
