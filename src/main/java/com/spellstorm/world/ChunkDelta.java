package com.spellstorm.world;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Sparse versioned chunk delta carrying procedural world/chunk identity, stable obstacle tombstones,
 * local tile mutations, and optional pickup/entity snapshots with explicit ownership guarantees.
 *
 * <p>Schema history:
 * <ul>
 *   <li>{@link #LEGACY_SCHEMA_VERSION} ({@code 1}): pre-F.1 index-based obstacle removals ({@link BitSet}).</li>
 *   <li>{@link #CURRENT_SCHEMA_VERSION} ({@code 2}): F.1 versioned delta scoped by {@code worldSeed},
 *       {@code generationVersion}, and {@code templateVersion}, using stable 64-bit {@code obstacleId}
 *       tombstones instead of unstable display indices.</li>
 * </ul>
 */
public class ChunkDelta implements Serializable {

    private static final long serialVersionUID = 2L;

    public static final int LEGACY_SCHEMA_VERSION = 1;
    public static final int CURRENT_SCHEMA_VERSION = 2;
    public static final int UNKNOWN_VERSION = 0;

    private static final Short[] LOCAL_TILE_KEYS = new Short[Chunk.TILE_COUNT];

    static {
        for (int i = 0; i < LOCAL_TILE_KEYS.length; i++) {
            LOCAL_TILE_KEYS[i] = (short) i;
        }
    }

    public enum LegacyProvenance {
        NONE,
        UNSPECIFIED_LEGACY,
        PRE_LANDMARK_LAYOUT
    }

    public record SavedPickup(float localX, float localY, String pickupType, int value) implements Serializable {
        private static final long serialVersionUID = 1L;
    }

    public record SavedEntityState(String entityId, float localX, float localY, float health, String stateData) implements Serializable {
        private static final long serialVersionUID = 1L;
    }

    private final int schemaVersion;
    private final long chunkKey;
    private final boolean worldIdentitySpecified;
    private final long worldSeed;
    private final int generationVersion;
    private final int templateVersion;
    private final LegacyProvenance legacyProvenance;

    private final Map<Short, Byte> tileModifications;
    private final BitSet removedObstacleIndices;
    private final Set<Long> removedObstacleIds;
    private boolean hasPickupSnapshot;
    private final List<SavedPickup> persistentPickups;
    private boolean hasEntitySnapshot;
    private final List<SavedEntityState> persistentEntities;
    private final boolean frozen;

    /**
     * Legacy schema v1 constructor kept for backward compatibility in legacy tests.
     * Lacks explicit world seed / generation layout provenance unless declared via {@link #legacyPreLandmark}.
     */
    public ChunkDelta(long chunkKey) {
        this(LEGACY_SCHEMA_VERSION, chunkKey, false, 0L, UNKNOWN_VERSION, UNKNOWN_VERSION,
                LegacyProvenance.UNSPECIFIED_LEGACY, false);
    }

    private ChunkDelta(int schemaVersion, long chunkKey, boolean worldIdentitySpecified, long worldSeed,
                       int generationVersion, int templateVersion, LegacyProvenance legacyProvenance,
                       boolean frozen) {
        this.schemaVersion = schemaVersion;
        this.chunkKey = chunkKey;
        this.worldIdentitySpecified = worldIdentitySpecified;
        this.worldSeed = worldSeed;
        this.generationVersion = generationVersion;
        this.templateVersion = templateVersion;
        this.legacyProvenance = legacyProvenance != null ? legacyProvenance : LegacyProvenance.NONE;
        this.tileModifications = new HashMap<>(4);
        this.removedObstacleIndices = new BitSet();
        this.removedObstacleIds = new LinkedHashSet<>(4);
        this.hasPickupSnapshot = false;
        this.persistentPickups = new ArrayList<>(2);
        this.hasEntitySnapshot = false;
        this.persistentEntities = new ArrayList<>(1);
        this.frozen = frozen;
    }

    public static ChunkDelta versioned(long chunkKey, long worldSeed) {
        return versioned(chunkKey, worldSeed, TerrainGenerator.GENERATION_VERSION, AncientRuinsLandmarkPlanner.TEMPLATE_VERSION);
    }

    public static ChunkDelta versioned(long chunkKey, long worldSeed, int generationVersion, int templateVersion) {
        return new ChunkDelta(CURRENT_SCHEMA_VERSION, chunkKey, true, worldSeed,
                generationVersion, templateVersion, LegacyProvenance.NONE, false);
    }

    /**
     * Explicit factory for schema-version rejection/migration testing.
     */
    public static ChunkDelta withSchemaVersion(int schemaVersion, long chunkKey, long worldSeed,
                                               int generationVersion, int templateVersion) {
        LegacyProvenance provenance = (schemaVersion == LEGACY_SCHEMA_VERSION)
                ? LegacyProvenance.UNSPECIFIED_LEGACY
                : LegacyProvenance.NONE;
        return new ChunkDelta(schemaVersion, chunkKey, true, worldSeed,
                generationVersion, templateVersion, provenance, false);
    }

    /**
     * Explicit pre-E.1 legacy delta carrying generation provenance for the verified pre-landmark layout.
     */
    public static ChunkDelta legacyPreLandmark(long chunkKey, long worldSeed, int legacyGenerationVersion) {
        return new ChunkDelta(LEGACY_SCHEMA_VERSION, chunkKey, true, worldSeed,
                legacyGenerationVersion, 0, LegacyProvenance.PRE_LANDMARK_LAYOUT, false);
    }

    public static ChunkDelta copyOf(ChunkDelta source) {
        return cloneInternal(source, false);
    }

    public static ChunkDelta frozenCopyOf(ChunkDelta source) {
        return cloneInternal(source, true);
    }

    private static ChunkDelta cloneInternal(ChunkDelta source, boolean targetFrozen) {
        if (source == null) {
            return null;
        }
        ChunkDelta copy = new ChunkDelta(
                source.schemaVersion,
                source.chunkKey,
                source.worldIdentitySpecified,
                source.worldSeed,
                source.generationVersion,
                source.templateVersion,
                source.legacyProvenance,
                false
        );
        copy.tileModifications.putAll(source.tileModifications);
        copy.removedObstacleIndices.or(source.removedObstacleIndices);
        copy.removedObstacleIds.addAll(source.removedObstacleIds);
        copy.hasPickupSnapshot = source.hasPickupSnapshot;
        copy.persistentPickups.addAll(source.persistentPickups);
        copy.hasEntitySnapshot = source.hasEntitySnapshot;
        copy.persistentEntities.addAll(source.persistentEntities);
        if (!targetFrozen) {
            return copy;
        }
        ChunkDelta frozen = new ChunkDelta(
                copy.schemaVersion,
                copy.chunkKey,
                copy.worldIdentitySpecified,
                copy.worldSeed,
                copy.generationVersion,
                copy.templateVersion,
                copy.legacyProvenance,
                true
        );
        frozen.tileModifications.putAll(copy.tileModifications);
        frozen.removedObstacleIndices.or(copy.removedObstacleIndices);
        frozen.removedObstacleIds.addAll(copy.removedObstacleIds);
        frozen.hasPickupSnapshot = copy.hasPickupSnapshot;
        frozen.persistentPickups.addAll(copy.persistentPickups);
        frozen.hasEntitySnapshot = copy.hasEntitySnapshot;
        frozen.persistentEntities.addAll(copy.persistentEntities);
        return frozen;
    }

    public ChunkDelta toFrozenSnapshot() {
        return frozen ? this : frozenCopyOf(this);
    }

    public ChunkDelta toMutableCopy() {
        return copyOf(this);
    }

    private void ensureMutable() {
        if (frozen) {
            throw new IllegalStateException("ChunkDelta snapshot is frozen and immutable; create a mutable copy before editing");
        }
    }

    public int getSchemaVersion() {
        return schemaVersion;
    }

    public long getChunkKey() {
        return chunkKey;
    }

    public boolean isWorldIdentitySpecified() {
        return worldIdentitySpecified;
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

    public LegacyProvenance getLegacyProvenance() {
        return legacyProvenance;
    }

    public boolean isFrozen() {
        return frozen;
    }

    public boolean hasPickupSnapshot() {
        return hasPickupSnapshot;
    }

    public boolean hasEntitySnapshot() {
        return hasEntitySnapshot;
    }

    public boolean hasLegacyIndexRemovals() {
        return !removedObstacleIndices.isEmpty();
    }

    public boolean hasObstacleIdRemovals() {
        return !removedObstacleIds.isEmpty();
    }

    public boolean isEmpty() {
        return tileModifications.isEmpty()
                && removedObstacleIndices.isEmpty()
                && removedObstacleIds.isEmpty()
                && !hasPickupSnapshot
                && !hasEntitySnapshot;
    }

    public void recordTileChange(int localX, int localY, byte newTileTypeId) {
        ensureMutable();
        if (localX < 0 || localX >= Chunk.CHUNK_TILES || localY < 0 || localY >= Chunk.CHUNK_TILES) {
            throw new IllegalArgumentException("Local tile coordinates out of range [0,31]: (" + localX + "," + localY + ")");
        }
        short idx = (short) ((localY << 5) | localX);
        tileModifications.put(idx, newTileTypeId);
    }

    public void recordObstacleRemovedById(long obstacleStableId) {
        ensureMutable();
        if (schemaVersion < CURRENT_SCHEMA_VERSION) {
            throw new UnsupportedOperationException(
                    "Stable-ID tombstones are unsupported in legacy schemaVersion " + schemaVersion
                            + "; use ChunkDelta.versioned(...)");
        }
        if (obstacleStableId == Obstacle.NO_STABLE_ID) {
            throw new IllegalArgumentException("Cannot record tombstone for obstacle without stable identity");
        }
        removedObstacleIds.add(obstacleStableId);
    }

    /**
     * @deprecated Legacy index-based obstacle removal (only allowed on schemaVersion 1 legacy snapshots).
     */
    @Deprecated
    public void recordObstacleRemoved(int obstacleIndex) {
        ensureMutable();
        if (schemaVersion >= CURRENT_SCHEMA_VERSION) {
            throw new UnsupportedOperationException(
                    "Index-based obstacle removal is unsupported in schemaVersion " + schemaVersion
                            + "; use recordObstacleRemovedById");
        }
        if (obstacleIndex < 0) {
            throw new IllegalArgumentException("Obstacle index cannot be negative: " + obstacleIndex);
        }
        removedObstacleIndices.set(obstacleIndex);
    }

    public void replacePersistentPickups(List<SavedPickup> pickups) {
        ensureMutable();
        hasPickupSnapshot = true;
        persistentPickups.clear();
        if (pickups != null) {
            for (SavedPickup pickup : pickups) {
                if (pickup != null) {
                    persistentPickups.add(pickup);
                }
            }
        }
    }

    public void addPersistentPickup(SavedPickup pickup) {
        ensureMutable();
        Objects.requireNonNull(pickup, "SavedPickup cannot be null");
        hasPickupSnapshot = true;
        persistentPickups.add(pickup);
    }

    public void clearPickupSnapshotPresence() {
        ensureMutable();
        hasPickupSnapshot = false;
        persistentPickups.clear();
    }

    public void replacePersistentEntities(List<SavedEntityState> entities) {
        ensureMutable();
        hasEntitySnapshot = true;
        persistentEntities.clear();
        if (entities != null) {
            for (SavedEntityState entity : entities) {
                if (entity != null) {
                    persistentEntities.add(entity);
                }
            }
        }
    }

    public void addPersistentEntity(SavedEntityState entityState) {
        ensureMutable();
        Objects.requireNonNull(entityState, "SavedEntityState cannot be null");
        hasEntitySnapshot = true;
        persistentEntities.add(entityState);
    }

    public void clearEntitySnapshotPresence() {
        ensureMutable();
        hasEntitySnapshot = false;
        persistentEntities.clear();
    }

    public Map<Short, Byte> getTileModifications() {
        return Collections.unmodifiableMap(tileModifications);
    }

    public boolean hasTileModifications() {
        return !tileModifications.isEmpty();
    }

    /**
     * Zero-allocation read-only lookup for a single persisted local tile override, or {@code null}
     * if this delta has no valid modification at {@code (localX, localY)}.
     */
    public TileType getTileModification(int localX, int localY) {
        if (localX < 0 || localX >= Chunk.CHUNK_TILES || localY < 0 || localY >= Chunk.CHUNK_TILES
                || tileModifications.isEmpty()) {
            return null;
        }
        Byte raw = tileModifications.get(LOCAL_TILE_KEYS[(localY << 5) | localX]);
        if (raw == null) {
            return null;
        }
        int rawId = raw & 0xFF;
        if (rawId < 0 || rawId > TileType.BRIDGE_V.getId()) {
            return null;
        }
        return TileType.fromId(rawId);
    }

    public Set<Long> getRemovedObstacleIds() {
        return Collections.unmodifiableSet(removedObstacleIds);
    }

    public boolean isObstacleIdRemoved(long obstacleStableId) {
        return obstacleStableId != Obstacle.NO_STABLE_ID && removedObstacleIds.contains(obstacleStableId);
    }

    public boolean isObstacleRemoved(int obstacleIndex) {
        return obstacleIndex >= 0 && removedObstacleIndices.get(obstacleIndex);
    }

    public BitSet copyLegacyRemovedObstacleIndices() {
        return (BitSet) removedObstacleIndices.clone();
    }

    public List<SavedPickup> getPersistentPickups() {
        return Collections.unmodifiableList(persistentPickups);
    }

    public List<SavedEntityState> getPersistentEntities() {
        return Collections.unmodifiableList(persistentEntities);
    }
}
