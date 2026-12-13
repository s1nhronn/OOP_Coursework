package com.aggregator.storage;

import com.aggregator.model.StorageFormat;
import org.springframework.stereotype.Component;

import java.nio.file.Path;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

@Component
public final class StorageRegistry {

    private final Map<StorageFormat, DataStorage> storages = new EnumMap<>(StorageFormat.class);

    public StorageRegistry(List<DataStorage> storages) {
        for (DataStorage storage : storages) {
            DataStorage previous = this.storages.putIfAbsent(storage.getFormat(), storage);
            if (previous != null) {
                throw new IllegalArgumentException("Duplicate storage for format " + storage.getFormat());
            }
        }
    }

    public DataStorage get(StorageFormat format) throws StorageException {
        DataStorage storage = storages.get(format);
        if (storage == null) {
            throw new StorageException("No storage registered for format " + format);
        }
        return storage;
    }

    public StorageFormat resolveFormat(Optional<StorageFormat> explicitFormat, Path path) throws StorageException {
        if (explicitFormat.isPresent()) {
            return explicitFormat.get();
        }
        return StorageFormat.fromPath(path).orElseThrow(() -> new StorageException(
                "Cannot determine file format for '" + path + "': expected extension "
                        + supportedExtensions() + ", or specify the format explicitly"));
    }

    private static String supportedExtensions() {
        return Arrays.stream(StorageFormat.values())
                .map(format -> "." + format.extension())
                .collect(Collectors.joining(" or "));
    }
}
