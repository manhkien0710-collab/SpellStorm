package com.spellstorm.world;

import com.badlogic.gdx.graphics.g2d.SpriteBatch;
import com.spellstorm.assets.TextureManager;
import java.util.List;

/**
 * Standard spatial chunk interface representing a 32x32 tile unit (1024x1024 px).
 *
 * <p>Chunks are deterministically generated from 64-bit coordinates and world seed,
 * with mutable player modifications captured in {@link ChunkDelta}.
 */
public interface Chunk {

    int CHUNK_TILES = 32;
    float CHUNK_SIZE_PX = CHUNK_TILES * TileMap.TILE_SIZE; // 1024.0f
    int TILE_COUNT = CHUNK_TILES * CHUNK_TILES; // 1024

    int getChunkX();

    int getChunkY();

    long getChunkKey();

    TileType getLocalTile(int lx, int ly);

    void setLocalTile(int lx, int ly, TileType type);

    byte[] getTileData();

    List<Obstacle> getObstacles();

    int getObstacleCount();

    Obstacle getObstacle(int index);

    void addObstacle(Obstacle obstacle);

    boolean isTraversableLocal(float localX, float localY, float radius);

    boolean collidesWithLocalObstacle(float localX, float localY, float radius);

    List<Obstacle> getWorldObstacles(long originShiftX, long originShiftY);

    void draw(SpriteBatch batch, TextureManager textureManager, float worldOriginX, float worldOriginY, float elapsed);

    default BiomeType getLocalBiome(int lx, int ly) {
        return null;
    }

    default void setLocalBiome(int lx, int ly, BiomeType biome) {
    }

    default void draw(SpriteBatch batch, TextureManager textureManager,
                      float worldOriginX, float worldOriginY, float elapsed,
                      Autotiler autotiler, WorldGrid world) {
        draw(batch, textureManager, worldOriginX, worldOriginY, elapsed);
    }

    int EDGE_N = 0;
    int EDGE_E = 1;
    int EDGE_S = 2;
    int EDGE_W = 3;

    /**
     * Monotonic version token for the specified chunk boundary edge ({@link #EDGE_N}..{@link #EDGE_W}).
     * Changes whenever a border tile along that edge mutates or when a chunk instance is newly created/reloaded.
     * Returns {@code 0L} for implementations that do not track border versions.
     */
    default long getBorderEdgeVersion(int edgeDir) {
        return 0L;
    }

    default boolean hasProceduralProvenance() {
        return false;
    }

    default Obstacle getObstacleByStableId(long stableId) {
        if (stableId == Obstacle.NO_STABLE_ID) {
            return null;
        }
        List<Obstacle> all = getObstacles();
        for (int i = 0; i < all.size(); i++) {
            Obstacle obs = all.get(i);
            if (obs != null && obs.getStableId() == stableId) {
                return obs;
            }
        }
        return null;
    }

    void applyDelta(ChunkDelta delta);

    default ChunkDeltaResult applyDeltaWithResult(ChunkDelta delta) {
        if (delta == null || delta.isEmpty()) {
            return new ChunkDeltaResult(ChunkDeltaResult.Status.NO_OP_EMPTY, null, "Empty or null delta");
        }
        applyDelta(delta);
        return new ChunkDeltaResult(ChunkDeltaResult.Status.APPLIED, ChunkDelta.frozenCopyOf(delta), "Applied via default Chunk contract");
    }
}
