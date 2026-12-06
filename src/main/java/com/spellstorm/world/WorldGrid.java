package com.spellstorm.world;

import com.badlogic.gdx.graphics.g2d.SpriteBatch;
import com.badlogic.gdx.math.Rectangle;
import com.spellstorm.assets.TextureManager;
import com.spellstorm.camera.GameCamera;
import com.spellstorm.math.Vector2D;
import java.util.Collections;
import java.util.List;

/**
 * Universal spatial representation and collision contract for SpellStorm.
 *
 * Implemented by:
 * - {@link TileMapAdapter}: Non-invasive backward-compatible wrapper for the legacy 128x128 TileMap.
 * - {@code InfiniteWorld}: Chunk-streamed infinite procedural world grid.
 */
public interface WorldGrid {

    TileType getTile(int tx, int ty);

    boolean isSolidTile(int tx, int ty);

    boolean isWaterTile(int tx, int ty);

    boolean isTraversable(float x, float y, float radius);

    default boolean isTraversable(Vector2D pos, float radius) {
        if (pos == null) return false;
        return isTraversable(pos.x, pos.y, radius);
    }

    Vector2D resolveCollision(float oldX, float oldY, float newX, float newY, float radius);

    Vector2D resolveCollision(Vector2D oldPos, Vector2D newPos, float radius);

    int worldToTileX(float worldX);

    int worldToTileY(float worldY);

    default int[] worldToTile(float worldX, float worldY) {
        return new int[]{worldToTileX(worldX), worldToTileY(worldY)};
    }

    default int[] worldToTile(Vector2D pos) {
        if (pos == null) return new int[]{0, 0};
        return worldToTile(pos.x, pos.y);
    }

    float tileToWorldX(int tx);

    float tileToWorldY(int ty);

    Vector2D tileToWorld(int tx, int ty);

    /**
     * Returns the physical bounding box for bounded maps, or null for unbounded infinite worlds.
     */
    Rectangle getWorldBounds();

    /**
     * Indicates whether the world has fixed boundaries.
     */
    default boolean isBounded() {
        return getWorldBounds() != null;
    }

    void drawTerrain(SpriteBatch batch, TextureManager textureManager, GameCamera camera, float elapsed);

    default void drawTerrain(SpriteBatch batch, TextureManager textureManager, GameCamera camera) {
        float elapsedSeconds = (System.currentTimeMillis() % 1_000_000L) * 0.001f;
        drawTerrain(batch, textureManager, camera, elapsedSeconds);
    }

    /**
     * Returns obstacles currently within or intersecting the camera frustum.
     * For bounded maps without camera, returns all placed obstacles.
     */
    List<Obstacle> getVisibleObstacles(GameCamera camera);

    /**
     * Returns non-solid landmark floor decals (e.g., ancient ruins courtyard dais slabs)
     * visible within the camera frustum, rendered below shadows and Y-depth objects.
     */
    default List<AncientRuinsLandmarkPlanner.VisibleFloorDecal> getVisibleFloorDecals(GameCamera camera) {
        return Collections.emptyList();
    }

    /**
     * Returns obstacles near the given world position within searchRadius.
     * Implementations should narrow by spatial partition when supported.
     */
    default List<Obstacle> getObstaclesNear(float worldX, float worldY, float searchRadius) {
        return getVisibleObstacles(null);
    }

    /**
     * Checks whether a projectile or ranged line-of-sight circle can occupy (worldX, worldY).
     * Evaluates bounded world edges and solid obstacles while ignoring TileType.WATER.
     */
    default boolean isProjectileTraversable(float worldX, float worldY, float radius) {
        if (radius < 0.0f) {
            return false;
        }
        if (isBounded()) {
            Rectangle bounds = getWorldBounds();
            if (bounds != null && (worldX - radius < bounds.x
                    || worldX + radius > bounds.x + bounds.width
                    || worldY - radius < bounds.y
                    || worldY + radius > bounds.y + bounds.height)) {
                return false;
            }
        }
        List<Obstacle> obstacles = getObstaclesNear(worldX, worldY, radius);
        if (obstacles == null) {
            return true;
        }
        for (int i = 0; i < obstacles.size(); i++) {
            Obstacle obs = obstacles.get(i);
            if (obs == null || !obs.isSolid() || obs.getCollisionRadius() <= 0.0f) {
                continue;
            }
            Vector2D colCenter = obs.getCollisionCenter();
            float totalRadius = radius + obs.getCollisionRadius();
            float dx = worldX - colCenter.x;
            float dy = worldY - colCenter.y;
            if ((dx * dx + dy * dy) < (totalRadius * totalRadius)) {
                return false;
            }
        }
        return true;
    }

    /**
     * Non-loading peek for an already-resident chunk at chunk coordinates (cx, cy), if supported.
     * Used by per-chunk render cache validation without triggering chunk generation or tile queries.
     */
    default Chunk peekLoadedChunk(int cx, int cy) {
        return null;
    }

    /**
     * Non-loading lookup for a validated persisted tile override at chunk {@code (cx, cy)} and
     * local tile {@code (lx, ly)}, returning {@code null} when absent or invalid.
     */
    default TileType peekStoredTileOverride(int cx, int cy, int lx, int ly) {
        return null;
    }

    /**
     * Non-loading revision token for persisted stored-delta border tile mutations along edge
     * {@code edgeDir} ({@link Chunk#EDGE_N}..{@link Chunk#EDGE_W}) of chunk {@code (cx, cy)}.
     */
    default long peekStoredDeltaBorderVersion(int cx, int cy, int edgeDir) {
        return 0L;
    }

    /**
     * Non-loading effective tile lookup in global tile coordinates {@code (gx, gy)}:
     * loaded resident chunk -> validated stored override -> active procedural generator.
     * Returns {@code null} when the grid has no procedural or effective non-loading backend.
     */
    default TileType peekEffectiveGlobalTile(int gx, int gy) {
        return null;
    }

    default boolean supportsArterialBridgeHints() {
        return false;
    }

    default int getArterialRoadPeriod() {
        return TerrainGenerator.ROAD_PERIOD;
    }

    default int getArterialHighwayHalfWidth() {
        return TerrainGenerator.HIGHWAY_HALF_WIDTH;
    }

    default int getArterialTrailHalfWidth() {
        return TerrainGenerator.TRAIL_HALF_WIDTH;
    }

    default long getTerrainEditEpoch() {
        return 0L;
    }

    default long getOriginShiftX() {
        return 0L;
    }

    default long getOriginShiftY() {
        return 0L;
    }
}
