package com.spellstorm.world;

import java.util.Objects;

/**
 * Explicit outcome of validating, recording, merging, or applying a {@link ChunkDelta}.
 */
public final class ChunkDeltaResult {

    public enum Status {
        APPLIED,
        NO_OP_EMPTY,
        APPLIED_LEGACY_ADAPTED,
        QUARANTINED_UNKNOWN_LEGACY,
        QUARANTINED_INCOMPATIBLE_LEGACY,
        REJECTED_CHUNK_MISMATCH,
        REJECTED_SEED_MISMATCH,
        REJECTED_GENERATION_MISMATCH,
        REJECTED_TEMPLATE_MISMATCH,
        REJECTED_UNSUPPORTED_SCHEMA,
        REJECTED_MISSING_STABLE_ID,
        REJECTED_INVALID_TILE,
        REJECTED_INVALID_DELTA
    }

    private final Status status;
    private final ChunkDelta deltaSnapshot;
    private final String reason;

    public ChunkDeltaResult(Status status, ChunkDelta deltaSnapshot, String reason) {
        this.status = Objects.requireNonNull(status, "Status cannot be null");
        this.deltaSnapshot = deltaSnapshot;
        this.reason = reason != null ? reason : "";
    }

    public Status getStatus() {
        return status;
    }

    public ChunkDelta getDeltaSnapshot() {
        return deltaSnapshot;
    }

    public String getReason() {
        return reason;
    }

    public boolean isAccepted() {
        return status == Status.APPLIED
                || status == Status.NO_OP_EMPTY
                || status == Status.APPLIED_LEGACY_ADAPTED;
    }

    public boolean isQuarantined() {
        return status == Status.QUARANTINED_UNKNOWN_LEGACY
                || status == Status.QUARANTINED_INCOMPATIBLE_LEGACY;
    }

    public boolean isRejected() {
        return !isAccepted() && !isQuarantined();
    }

    @Override
    public String toString() {
        return "ChunkDeltaResult{status=" + status + ", reason='" + reason + "'}";
    }
}
