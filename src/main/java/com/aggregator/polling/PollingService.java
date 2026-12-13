package com.aggregator.polling;

import com.aggregator.aggregator.SourceRegistry;
import com.aggregator.config.AggregatorProperties;
import com.aggregator.model.FetchOptions;
import com.aggregator.model.PollTask;
import com.aggregator.model.StorageFormat;
import com.aggregator.model.UnifiedRecord;
import com.aggregator.model.WriteMode;
import com.aggregator.source.ApiSource;
import com.aggregator.source.InvalidSourceParametersException;
import com.aggregator.storage.DataStorageService;
import com.aggregator.storage.StorageException;
import com.aggregator.storage.StorageTarget;
import jakarta.annotation.PreDestroy;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.locks.ReentrantLock;

@Service
public class PollingService {

    private final AggregatorProperties properties;
    private final SourceRegistry sourceRegistry;
    private final DataStorageService dataStorageService;
    private final PollingScheduler scheduler;
    private final PollingTaskHandler taskHandler;

    private final ReentrantLock lifecycleLock = new ReentrantLock();
    private volatile StorageTarget currentTarget;
    private volatile PollingStatusSnapshot statusSnapshot;

    public PollingService(
            AggregatorProperties properties,
            SourceRegistry sourceRegistry,
            DataStorageService dataStorageService,
            PollingScheduler scheduler,
            PollingTaskHandler taskHandler) {
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        this.sourceRegistry = Objects.requireNonNull(sourceRegistry, "sourceRegistry must not be null");
        this.dataStorageService = Objects.requireNonNull(dataStorageService, "dataStorageService must not be null");
        this.scheduler = Objects.requireNonNull(scheduler, "scheduler must not be null");
        this.taskHandler = Objects.requireNonNull(taskHandler, "taskHandler must not be null");

        AggregatorProperties.StorageProperties storageProps = properties.storage();
        AggregatorProperties.PollingProperties pollingProps = properties.polling();
        this.currentTarget = new StorageTarget(storageProps.outputPath(), storageProps.format());
        this.statusSnapshot = PollingStatusSnapshot.stopped(
                pollingProps.n(),
                pollingProps.t(),
                storageProps.format(),
                storageProps.mode(),
                storageProps.outputPath().toString(),
                pollingProps.limit());
    }

    public PollingStatusSnapshot start(PollingStartParams params)
            throws IOException, StorageException, PollingAlreadyRunningException,
            InvalidPollingRequestException, InvalidSourceParametersException {
        lifecycleLock.lock();
        try {
            // 1. Check !running -> 409 Conflict FIRST
            if (scheduler.isRunning()) {
                throw new PollingAlreadyRunningException("Polling is already running");
            }

            // 2. Full validation & config resolution -> 400 Bad Request (no side effects)
            PollingStartParams effectiveParams = params == null ? PollingStartParams.defaults() : params;
            PollingSessionConfig sessionConfig = resolveAndValidate(effectiveParams);
            StorageTarget target = sessionConfig.storageTarget();

            // 3. Prepare output file (OVERWRITE once) -> update target -> start scheduler
            dataStorageService.prepareForSession(target, sessionConfig.mode());

            StorageTarget previousTarget = this.currentTarget;
            this.currentTarget = target;
            try {
                scheduler.start(
                        sessionConfig.tasks(),
                        sessionConfig.n(),
                        Duration.ofSeconds(sessionConfig.t()),
                        taskHandler.forTarget(target));
            } catch (PollingAlreadyRunningException | RuntimeException e) {
                this.currentTarget = previousTarget;
                throw e;
            }

            PollingStatusSnapshot runningSnapshot = PollingStatusSnapshot.running(sessionConfig);
            this.statusSnapshot = runningSnapshot;
            return runningSnapshot;
        } finally {
            lifecycleLock.unlock();
        }
    }

    public PollingStatusSnapshot stop() {
        lifecycleLock.lock();
        try {
            scheduler.stop();
            PollingStatusSnapshot current = this.statusSnapshot;
            PollingStatusSnapshot stopped = PollingStatusSnapshot.stopped(
                    current.n(),
                    current.t(),
                    current.format(),
                    current.mode(),
                    current.outputPath(),
                    current.limit());
            this.statusSnapshot = stopped;
            return scheduler.isRunning() ? drainingSnapshot(stopped) : stopped;
        } finally {
            lifecycleLock.unlock();
        }
    }

    @PreDestroy
    public void shutdown() {
        stop();
    }

    public PollingStatusSnapshot getStatus() {
        PollingStatusSnapshot snapshot = this.statusSnapshot;
        boolean schedulerRunning = scheduler.isRunning();
        if (snapshot.running() == schedulerRunning) {
            return snapshot;
        }
        if (!schedulerRunning) {
            return PollingStatusSnapshot.stopped(
                    snapshot.n(),
                    snapshot.t(),
                    snapshot.format(),
                    snapshot.mode(),
                    snapshot.outputPath(),
                    snapshot.limit());
        }
        return drainingSnapshot(snapshot);
    }

    private static PollingStatusSnapshot drainingSnapshot(PollingStatusSnapshot base) {
        return new PollingStatusSnapshot(
                true,
                base.n(),
                base.t(),
                base.format(),
                base.mode(),
                base.outputPath(),
                base.limit(),
                base.activeSources(),
                base.activeTasksCount());
    }

    public PollingDataResult readData(String sourceFilter)
            throws IOException, StorageException, InvalidPollingRequestException {
        Optional<String> normalizedFilter;
        if (sourceFilter == null) {
            normalizedFilter = Optional.empty();
        } else if (sourceFilter.isBlank()) {
            throw new InvalidPollingRequestException("Query parameter 'source' must not be blank");
        } else {
            ApiSource source = resolveSourceOrThrow(sourceFilter);
            normalizedFilter = Optional.of(source.getName());
        }

        StorageTarget target = this.currentTarget;
        List<UnifiedRecord> records = dataStorageService.readRecords(target, normalizedFilter);
        return new PollingDataResult(
                normalizedFilter.orElse(null),
                target.format(),
                target.path().toString(),
                records);
    }

    private PollingSessionConfig resolveAndValidate(PollingStartParams params)
            throws InvalidPollingRequestException, InvalidSourceParametersException {
        AggregatorProperties.PollingProperties pollingDefaults = properties.polling();
        AggregatorProperties.StorageProperties storageDefaults = properties.storage();

        int n = params.n() != null ? params.n() : pollingDefaults.n();
        if (n < 1 || n > pollingDefaults.maxConcurrency()) {
            throw new InvalidPollingRequestException(
                    "Parameter 'n' must be between 1 and " + pollingDefaults.maxConcurrency() + ", but was " + n);
        }

        int t = params.t() != null ? params.t() : pollingDefaults.t();
        if (t < 1) {
            throw new InvalidPollingRequestException("Parameter 't' must be >= 1 second, but was " + t);
        }

        int limit = params.limit() != null ? params.limit() : pollingDefaults.limit();
        if (limit < 1 || limit > FetchOptions.MAX_LIMIT) {
            throw new InvalidPollingRequestException(
                    "Parameter 'limit' must be between 1 and " + FetchOptions.MAX_LIMIT + ", but was " + limit);
        }
        FetchOptions fetchOptions = new FetchOptions(limit);

        WriteMode mode = params.mode() != null ? parseWriteMode(params.mode()) : storageDefaults.mode();
        StorageTarget resolvedTarget = resolveStorageTarget(params.format(), params.outputPath(), storageDefaults);

        Map<String, List<Map<String, String>>> activeSources = new LinkedHashMap<>();
        List<PollTask> tasks = new ArrayList<>();
        resolveSourcesAndTasks(params.sources(), fetchOptions, activeSources, tasks);

        if (tasks.isEmpty()) {
            throw new InvalidPollingRequestException("At least one polling task must be configured");
        }

        return new PollingSessionConfig(
                n,
                t,
                resolvedTarget.format(),
                mode,
                resolvedTarget.path(),
                limit,
                activeSources,
                tasks);
    }

    private void resolveSourcesAndTasks(
            Map<String, List<Map<String, String>>> requestedSources,
            FetchOptions fetchOptions,
            Map<String, List<Map<String, String>>> activeSourcesOut,
            List<PollTask> tasksOut) throws InvalidPollingRequestException, InvalidSourceParametersException {

        if (requestedSources == null) {
            if (properties.sources().isEmpty()) {
                throw new InvalidPollingRequestException("No default sources configured in application.yml");
            }
            for (Map.Entry<String, AggregatorProperties.SourceProperties> entry : properties.sources().entrySet()) {
                ApiSource source = resolveSourceOrThrow(entry.getKey());
                List<Map<String, String>> defaultParamSets = entry.getValue().defaultParams();
                if (defaultParamSets == null || defaultParamSets.isEmpty()) {
                    throw new InvalidPollingRequestException(
                            "No default parameter sets configured for source '" + source.getName() + "'");
                }
                addValidatedTasksForSource(source, defaultParamSets, fetchOptions, activeSourcesOut, tasksOut);
            }
            return;
        }

        if (requestedSources.isEmpty()) {
            throw new InvalidPollingRequestException("Field 'sources' must not be empty when specified");
        }

        for (Map.Entry<String, List<Map<String, String>>> entry : requestedSources.entrySet()) {
            ApiSource source = resolveSourceOrThrow(entry.getKey());
            if (activeSourcesOut.containsKey(source.getName())) {
                throw new InvalidPollingRequestException(
                        "Duplicate source entry in request: '" + source.getName() + "'");
            }

            List<Map<String, String>> rawParamSets = entry.getValue();
            if (rawParamSets == null) {
                AggregatorProperties.SourceProperties sourceProps = properties.sources().get(source.getName());
                if (sourceProps == null || sourceProps.defaultParams().isEmpty()) {
                    throw new InvalidPollingRequestException(
                            "No default parameter sets configured for source '" + source.getName() + "'");
                }
                rawParamSets = sourceProps.defaultParams();
            } else if (rawParamSets.isEmpty()) {
                throw new InvalidPollingRequestException(
                        "Parameter list for source '" + source.getName() + "' must not be empty");
            }

            addValidatedTasksForSource(source, rawParamSets, fetchOptions, activeSourcesOut, tasksOut);
        }
    }

    private void addValidatedTasksForSource(
            ApiSource source,
            List<Map<String, String>> rawParamSets,
            FetchOptions fetchOptions,
            Map<String, List<Map<String, String>>> activeSourcesOut,
            List<PollTask> tasksOut) throws InvalidSourceParametersException {
        Map<Map<String, String>, Map<String, String>> uniqueByCanonicalKey = new LinkedHashMap<>();
        for (Map<String, String> rawParams : rawParamSets) {
            Map<String, String> normalized = source.validateAndNormalizeParams(rawParams);
            Map<String, String> canonicalKey = source.canonicalTaskParams(normalized, fetchOptions);
            uniqueByCanonicalKey.putIfAbsent(canonicalKey, normalized);
        }
        List<Map<String, String>> sourceParams = List.copyOf(uniqueByCanonicalKey.values());
        activeSourcesOut.put(source.getName(), sourceParams);
        for (Map<String, String> normalizedParams : sourceParams) {
            tasksOut.add(new PollTask(source.getName(), normalizedParams, fetchOptions));
        }
    }

    private StorageTarget resolveStorageTarget(
            String rawFormat,
            String rawOutputPath,
            AggregatorProperties.StorageProperties defaults) throws InvalidPollingRequestException {
        StorageFormat explicitFormat = rawFormat != null ? parseStorageFormat(rawFormat) : null;
        Path explicitPath = rawOutputPath != null ? parseOutputPath(rawOutputPath) : null;

        StorageTarget resolved;
        if (explicitFormat != null && explicitPath != null) {
            Optional<StorageFormat> pathFormat = StorageFormat.fromPath(explicitPath);
            if (pathFormat.isPresent() && pathFormat.get() != explicitFormat) {
                throw new InvalidPollingRequestException(
                        "Conflicting 'format' (" + explicitFormat + ") and 'outputPath' extension (" + explicitPath
                                + ")");
            }
            resolved = new StorageTarget(explicitPath, explicitFormat);
        } else if (explicitFormat != null) {
            Path alignedDefaultPath = alignPathExtension(defaults.outputPath(), explicitFormat);
            resolved = new StorageTarget(alignedDefaultPath, explicitFormat);
        } else if (explicitPath != null) {
            StorageFormat resolvedFormat = StorageFormat.fromPath(explicitPath).orElse(defaults.format());
            resolved = new StorageTarget(explicitPath, resolvedFormat);
        } else {
            resolved = new StorageTarget(defaults.outputPath(), defaults.format());
        }

        validateWritableFilePath(resolved.path());
        return resolved;
    }

    private static Path alignPathExtension(Path defaultPath, StorageFormat targetFormat) {
        Optional<StorageFormat> currentExt = StorageFormat.fromPath(defaultPath);
        if (currentExt.isEmpty() || currentExt.get() == targetFormat) {
            return defaultPath;
        }
        Path fileName = defaultPath.getFileName();
        String name = fileName.toString();
        int dot = name.lastIndexOf('.');
        String renamed = name.substring(0, dot + 1) + targetFormat.extension();
        Path parent = defaultPath.getParent();
        return parent != null ? parent.resolve(renamed) : Path.of(renamed);
    }

    private ApiSource resolveSourceOrThrow(String rawName) throws InvalidPollingRequestException {
        if (rawName == null || rawName.isBlank()) {
            throw new InvalidPollingRequestException("Source name must not be blank. Available sources: "
                    + String.join(", ", sourceRegistry.availableSourceNames()));
        }
        return sourceRegistry.find(rawName)
                .orElseThrow(() -> new InvalidPollingRequestException("Unknown source '" + rawName.strip()
                        + "'. Available sources: " + String.join(", ", sourceRegistry.availableSourceNames())));
    }

    private static StorageFormat parseStorageFormat(String rawFormat) throws InvalidPollingRequestException {
        if (rawFormat.isBlank()) {
            throw new InvalidPollingRequestException("Parameter 'format' must not be blank. Supported: json, csv");
        }
        String normalized = rawFormat.strip().toUpperCase(Locale.ROOT);
        for (StorageFormat format : StorageFormat.values()) {
            if (format.name().equals(normalized)) {
                return format;
            }
        }
        throw new InvalidPollingRequestException(
                "Invalid format '" + rawFormat.strip() + "'. Supported values: json, csv");
    }

    private static WriteMode parseWriteMode(String rawMode) throws InvalidPollingRequestException {
        if (rawMode.isBlank()) {
            throw new InvalidPollingRequestException("Parameter 'mode' must not be blank. Supported: overwrite, append");
        }
        String normalized = rawMode.strip().toUpperCase(Locale.ROOT);
        for (WriteMode mode : WriteMode.values()) {
            if (mode.name().equals(normalized)) {
                return mode;
            }
        }
        throw new InvalidPollingRequestException(
                "Invalid mode '" + rawMode.strip() + "'. Supported values: overwrite, append");
    }

    private static Path parseOutputPath(String rawPath) throws InvalidPollingRequestException {
        if (rawPath.isBlank()) {
            throw new InvalidPollingRequestException("Parameter 'outputPath' must not be blank");
        }
        String stripped = rawPath.strip();
        if (stripped.endsWith("/") || stripped.endsWith("\\")) {
            throw new InvalidPollingRequestException(
                    "Parameter 'outputPath' must point to a file, not a directory: " + stripped);
        }
        return Path.of(stripped);
    }

    private static void validateWritableFilePath(Path path) throws InvalidPollingRequestException {
        Path normalized = path.toAbsolutePath().normalize();
        if (path.getFileName() == null || normalized.getFileName() == null || normalized.getParent() == null) {
            throw new InvalidPollingRequestException(
                    "Parameter 'outputPath' must point to a file with a parent directory: " + path);
        }
        if (Files.isDirectory(normalized)) {
            throw new InvalidPollingRequestException(
                    "Parameter 'outputPath' must point to a file, not a directory: " + path);
        }
        if (Files.exists(normalized) && !Files.isRegularFile(normalized)) {
            throw new InvalidPollingRequestException(
                    "Parameter 'outputPath' must point to a regular file: " + path);
        }
        Path ancestor = normalized.getParent();
        while (ancestor != null && !Files.exists(ancestor)) {
            ancestor = ancestor.getParent();
        }
        if (ancestor != null && !Files.isDirectory(ancestor)) {
            throw new InvalidPollingRequestException(
                    "Invalid 'outputPath': parent path is not a directory: " + path);
        }
    }
}
