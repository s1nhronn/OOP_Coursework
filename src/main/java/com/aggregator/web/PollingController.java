package com.aggregator.web;

import com.aggregator.polling.InvalidPollingRequestException;
import com.aggregator.polling.PollingAlreadyRunningException;
import com.aggregator.polling.PollingService;
import com.aggregator.polling.PollingStartParams;
import com.aggregator.source.InvalidSourceParametersException;
import com.aggregator.storage.StorageException;
import com.aggregator.web.dto.PollingStartRequest;
import com.aggregator.web.dto.PollingStatusResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.util.Objects;

@RestController
@RequestMapping("/polling")
public class PollingController {

    private final PollingService pollingService;

    public PollingController(PollingService pollingService) {
        this.pollingService = Objects.requireNonNull(pollingService, "pollingService must not be null");
    }

    @PostMapping("/start")
    public PollingStatusResponse start(@RequestBody(required = false) PollingStartRequest request)
            throws IOException, StorageException, PollingAlreadyRunningException,
            InvalidPollingRequestException, InvalidSourceParametersException {
        PollingStartParams params = request == null ? PollingStartParams.defaults() : request.toStartParams();
        return PollingStatusResponse.from(pollingService.start(params));
    }

    @PostMapping("/stop")
    public PollingStatusResponse stop() {
        return PollingStatusResponse.from(pollingService.stop());
    }

    @GetMapping("/status")
    public PollingStatusResponse status() {
        return PollingStatusResponse.from(pollingService.getStatus());
    }
}
