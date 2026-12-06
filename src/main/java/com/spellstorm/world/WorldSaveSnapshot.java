package com.spellstorm.world;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * Immutable versioned Phase F.2 persistence snapshot representing a bounded sparse set of
 * {@link ChunkDelta} modifications bound to a specific procedural infinite world identity.
 *
 * <p>Persists ONLY world identity/version headers and edited chunk deltas — never procedural
 * baseline tiles/props, render caches, textures, colliders, rebase offsets, or player state.
 */
public final class WorldSaveSnapshot {

    public static final String FORMAT_ID = "spellstorm-world-delta";
    public static final int FORMAT_VERSION = 1;
    public static final String WORLD_MODE_INFINITE = "INFINITE_WORLD";

    private static final Comparator<ChunkDelta> CHUNK_ORDER = Comparator
            .comparingInt((ChunkDelta d) -> ChunkKey.getY(d.getChunkKey()))
            .thenComparingInt(d -> ChunkKey.getX(d.getChunkKey()));

    private final int formatVersion;
    private final String worldMode;
    private final long worldSeed;
    private final int generationVersion;
    private final int templateVersion;
    private final int deltaSchemaVersion;
    private final List<ChunkDelta> chunks;

    public WorldSaveSnapshot(long worldSeed, int generationVersion, int templateVersion,
                             int deltaSchemaVersion, List<ChunkDelta> chunks) {
        this(FORMAT_VERSION, WORLD_MODE_INFINITE, worldSeed, generationVersion,
                templateVersion, deltaSchemaVersion, chunks);
    }

    public WorldSaveSnapshot(int formatVersion, String worldMode, long worldSeed,
                             int generationVersion, int templateVersion, int deltaSchemaVersion,
                             List<ChunkDelta> chunks) {
        this.formatVersion = formatVersion;
        this.worldMode = Objects.requireNonNull(worldMode, "worldMode cannot be null");
        this.worldSeed = worldSeed;
        this.generationVersion = generationVersion;
        this.templateVersion = templateVersion;
        this.deltaSchemaVersion = deltaSchemaVersion;

        List<ChunkDelta> copied = new ArrayList<>();
        if (chunks != null) {
            for (ChunkDelta d : chunks) {
                if (d != null && !d.isEmpty()) {
                    copied.add(ChunkDelta.frozenCopyOf(d));
                }
            }
        }
        copied.sort(CHUNK_ORDER);
        this.chunks = Collections.unmodifiableList(copied);
    }

    public int getFormatVersion() {
        return formatVersion;
    }

    public String getWorldMode() {
        return worldMode;
    }

    public long getWorldSeed() {
        return worldSeed;
    }

    public int getGenerationVersion() {
        return generationVersion;
    }

    public int getTemplateVersion() {
        return templateVersion;
    }

    public int getDeltaSchemaVersion() {
        return deltaSchemaVersion;
    }

    public List<ChunkDelta> getChunks() {
        return chunks;
    }
}
