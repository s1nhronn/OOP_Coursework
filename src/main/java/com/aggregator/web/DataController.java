package com.aggregator.web;

import com.aggregator.polling.InvalidPollingRequestException;
import com.aggregator.polling.PollingService;
import com.aggregator.storage.StorageException;
import com.aggregator.web.dto.DataResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.util.Objects;

@RestController
@RequestMapping("/data")
public class DataController {

    private final PollingService pollingService;

    public DataController(PollingService pollingService) {
        this.pollingService = Objects.requireNonNull(pollingService, "pollingService must not be null");
    }

    @GetMapping
    public DataResponse getData(@RequestParam(name = "source", required = false) String source)
            throws IOException, StorageException, InvalidPollingRequestException {
        return DataResponse.from(pollingService.readData(source));
    }
}
