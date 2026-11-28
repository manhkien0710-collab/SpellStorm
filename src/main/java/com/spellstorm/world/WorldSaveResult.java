package com.spellstorm.world;

import java.nio.file.Path;
import java.util.Objects;

/**
 * Explicit outcome carrier for Phase F.2 local world save, load, decode, and import operations.
 */
public final class WorldSaveResult {

    public enum Status {
        OK,
        NOT_FOUND,
        INVALID_PATH,
        FILE_TOO_LARGE,
        IO_ERROR,
        ATOMIC_MOVE_UNSUPPORTED,
        CORRUPT_FILE,
        INVALID_SCHEMA,
        UNSUPPORTED_FORMAT_VERSION,
        UNSUPPORTED_WORLD_MODE,
        UNSUPPORTED_DELTA_SCHEMA,
        SEED_MISMATCH,
        GENERATION_VERSION_MISMATCH,
        TEMPLATE_VERSION_MISMATCH,
        DUPLICATE_CHUNK_RECORD,
        DUPLICATE_TILE_ENTRY,
        DUPLICATE_OBSTACLE_ID,
        INVALID_PAYLOAD
    }

    private final Status status;
    private final WorldSaveSnapshot snapshot;
    private final Path filePath;
    private final String message;

    private WorldSaveResult(Status status, WorldSaveSnapshot snapshot, Path filePath, String message) {
        this.status = Objects.requireNonNull(status, "status cannot be null");
        this.snapshot = snapshot;
        this.filePath = filePath;
        this.message = message != null ? message : "";
    }

    public static WorldSaveResult success(WorldSaveSnapshot snapshot, Path filePath, String message) {
        return new WorldSaveResult(Status.OK, snapshot, filePath, message);
    }

    public static WorldSaveResult failure(Status status, Path filePath, String message) {
        if (status == Status.OK) {
            throw new IllegalArgumentException("Failure result cannot have Status.OK");
        }
        return new WorldSaveResult(status, null, filePath, message);
    }

    public WorldSaveResult withFilePath(Path path) {
        return new WorldSaveResult(status, snapshot, path, message);
    }

    public Status getStatus() {
        return status;
    }

    public WorldSaveSnapshot getSnapshot() {
        return snapshot;
    }

    public Path getFilePath() {
        return filePath;
    }

    public String getMessage() {
        return message;
    }

    public boolean isSuccess() {
        return status == Status.OK;
    }

    @Override
    public String toString() {
        return "WorldSaveResult{status=" + status
                + ", path=" + filePath
                + ", message='" + message + "'}";
    }
}
