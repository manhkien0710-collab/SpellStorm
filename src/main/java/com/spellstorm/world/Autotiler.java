package com.spellstorm.world;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.g2d.SpriteBatch;
import com.badlogic.gdx.graphics.g2d.TextureRegion;
import com.spellstorm.assets.TextureManager;
import com.spellstorm.assets.TextureManager.CompleteSheetId;

import java.util.Objects;

/**
 * Procedural autotiler and transition bitmask evaluator for SpellStorm.
 *
 * <p>Supports:
 * <ul>
 *   <li>Grass overhang bitmasks onto dirt, stone, and sand substrates.</li>
 *   <li>Shoreline transition fringe bitmasks onto water tiles, excluding bridges.</li>
 *   <li>Seamless cross-chunk autotiling using procedural fallback ({@link TerrainGenerator#sampleTileType})
 *       when adjacent neighbor chunks are unloaded.</li>
 *   <li>Deterministic terrain visual variants matching {@link TileMap#selectTerrainVariantFrame}.</li>
 * </ul>
 */
public class Autotiler {

    public static final int DIR_N = 1;
    public static final int DIR_E = 1 << 1;
    public static final int DIR_S = 1 << 2;
    public static final int DIR_W = 1 << 3;

    private final TerrainGenerator terrainGenerator;

    public Autotiler(TerrainGenerator terrainGenerator) {
        this.terrainGenerator = Objects.requireNonNull(terrainGenerator, "TerrainGenerator cannot be null");
    }

    public TerrainGenerator getTerrainGenerator() {
        return terrainGenerator;
    }

    /**
     * Resolves tile at global coordinates (gx, gy) without forcing unloaded chunk generation
     * on {@link InfiniteWorld}, reading loaded chunks first, then validated stored F.1 deltas,
     * then procedural baseline {@link TerrainGenerator#sampleTileType}.
     */
    public TileType getTile(int gx, int gy, WorldGrid world) {
        if (world != null) {
            int cx = ChunkKey.tileToChunkX(gx);
            int cy = ChunkKey.tileToChunkY(gy);
            int lx = ChunkKey.localTileX(gx);
            int ly = ChunkKey.localTileY(gy);
            Chunk peeked = world.peekLoadedChunk(cx, cy);
            if (peeked != null) {
                return peeked.getLocalTile(lx, ly);
            }
            TileType storedOverride = world.peekStoredTileOverride(cx, cy, lx, ly);
            if (storedOverride != null) {
                return storedOverride;
            }
            if (!(world instanceof InfiniteWorld)) {
                try {
                    TileType t = world.getTile(gx, gy);
                    if (t != null) return t;
                } catch (Exception ignored) {
                    // Fall back procedurally
                }
            }
        }
        return terrainGenerator.sampleTileType(gx, gy);
    }

    public int getGrassOverhangMask(TileType center, TileType n, TileType e, TileType s, TileType w) {
        if (center != TileType.DIRT && center != TileType.STONE && center != TileType.SAND) {
            return 0;
        }
        int mask = 0;
        if (n == TileType.GRASS) mask |= DIR_N;
        if (e == TileType.GRASS) mask |= DIR_E;
        if (s == TileType.GRASS) mask |= DIR_S;
        if (w == TileType.GRASS) mask |= DIR_W;
        return mask;
    }

    public int getShoreTransitionMask(TileType center, TileType n, TileType e, TileType s, TileType w) {
        if (center != TileType.WATER) {
            return 0;
        }
        int mask = 0;
        if (isShoreBorder(n)) mask |= DIR_N;
        if (isShoreBorder(e)) mask |= DIR_E;
        if (isShoreBorder(s)) mask |= DIR_S;
        if (isShoreBorder(w)) mask |= DIR_W;
        return mask;
    }

    private static boolean isShoreBorder(TileType t) {
        return t != null && !t.isWater() && !t.isBridge();
    }

    public int getGrassOverhangMask(Chunk chunk, int lx, int ly, WorldGrid world) {
        if (chunk == null) return 0;
        TileType center = chunk.getLocalTile(lx, ly);
        if (center != TileType.DIRT && center != TileType.STONE && center != TileType.SAND) {
            return 0;
        }
        int gx = (int) ChunkKey.chunkLocalToGlobalTileX(chunk.getChunkX(), lx);
        int gy = (int) ChunkKey.chunkLocalToGlobalTileY(chunk.getChunkY(), ly);

        TileType n = (ly > 0) ? chunk.getLocalTile(lx, ly - 1) : getTile(gx, gy - 1, world);
        TileType e = (lx < 31) ? chunk.getLocalTile(lx + 1, ly) : getTile(gx + 1, gy, world);
        TileType s = (ly < 31) ? chunk.getLocalTile(lx, ly + 1) : getTile(gx, gy + 1, world);
        TileType w = (lx > 0) ? chunk.getLocalTile(lx - 1, ly) : getTile(gx - 1, gy, world);

        return getGrassOverhangMask(center, n, e, s, w);
    }

    public int getShoreTransitionMask(Chunk chunk, int lx, int ly, WorldGrid world) {
        if (chunk == null) return 0;
        TileType center = chunk.getLocalTile(lx, ly);
        if (center != TileType.WATER) {
            return 0;
        }
        int gx = (int) ChunkKey.chunkLocalToGlobalTileX(chunk.getChunkX(), lx);
        int gy = (int) ChunkKey.chunkLocalToGlobalTileY(chunk.getChunkY(), ly);

        TileType n = (ly > 0) ? chunk.getLocalTile(lx, ly - 1) : getTile(gx, gy - 1, world);
        TileType e = (lx < 31) ? chunk.getLocalTile(lx + 1, ly) : getTile(gx + 1, gy, world);
        TileType s = (ly < 31) ? chunk.getLocalTile(lx, ly + 1) : getTile(gx, gy + 1, world);
        TileType w = (lx > 0) ? chunk.getLocalTile(lx - 1, ly) : getTile(gx - 1, gy, world);

        return getShoreTransitionMask(center, n, e, s, w);
    }

    public static int computeTileHash(int tx, int ty) {
        return TileMap.computeTileHash(tx, ty);
    }

    public static int selectTerrainVariantFrame(TileType type, int tx, int ty) {
        return TileMap.selectTerrainVariantFrame(type, tx, ty);
    }

    /**
     * Selects a deterministic biome-weighted {@link CompleteSheetId#TERRAIN_VARIANTS} frame index
     * ({@code 0..7}) or {@code -1} for the canonical base tile at global coordinates {@code (gx, gy)}.
     */
    public int selectVariantFrame(TileType type, int gx, int gy) {
        return terrainGenerator.selectVariantFrame(type, gx, gy);
    }

    /**
     * Computes the packed RGBA8888 ground tint for {@code type} at global coordinates {@code (gx, gy)}.
     */
    public int computeTileTintRgba8888(TileType type, int gx, int gy) {
        return BiomeVisualProfile.computePackedTileTint(
                terrainGenerator.getBiomeClassifier(), gx, gy, type);
    }

    /**
     * Computes the packed RGBA8888 tint for a grass overhang fringe sourced from an adjacent
     * {@link TileType#GRASS} tile at {@code (neighborGrassGx, neighborGrassGy)}.
     */
    public int computeGrassOverhangTintRgba8888(int neighborGrassGx, int neighborGrassGy) {
        return BiomeVisualProfile.computePackedOverhangTint(
                terrainGenerator.getBiomeClassifier(), neighborGrassGx, neighborGrassGy);
    }

    /**
     * Computes the packed RGBA8888 tint for a shoreline fringe sourced from an adjacent
     * land tile at {@code (neighborLandGx, neighborLandGy)}.
     */
    public int computeShoreTintRgba8888(int neighborLandGx, int neighborLandGy) {
        return BiomeVisualProfile.computePackedShoreTint(
                terrainGenerator.getBiomeClassifier(), neighborLandGx, neighborLandGy);
    }

    public void drawTileTransitions(SpriteBatch batch, TextureManager textureManager,
                                    int grassMask, int shoreMask, float drawX, float drawY) {
        if (batch == null || textureManager == null || Gdx.gl == null) return;
        if (grassMask != 0) {
            drawTransitionMask(batch, textureManager, grassMask, 0, drawX, drawY);
        }
        if (shoreMask != 0) {
            drawTransitionMask(batch, textureManager, shoreMask, 4, drawX, drawY);
        }
    }

    /**
     * Draws grass overhang and shoreline transition fringes tinted per-edge by the adjacent
     * grass or land tile's blended biome tint, restoring {@link Color#WHITE} before returning.
     */
    public void drawTileTransitionsTinted(SpriteBatch batch, TextureManager textureManager,
                                          int grassMask, int shoreMask,
                                          float drawX, float drawY, int gx, int gy) {
        if (batch == null || textureManager == null || Gdx.gl == null) {
            return;
        }
        if ((grassMask == 0 && shoreMask == 0)
                || !textureManager.hasExtendedSheet(CompleteSheetId.TERRAIN_TRANSITIONS)) {
            batch.setColor(Color.WHITE);
            return;
        }

        int grassN = ((grassMask & DIR_N) != 0) ? computeGrassOverhangTintRgba8888(gx, gy - 1) : BiomeVisualProfile.WHITE_RGBA8888;
        int grassE = ((grassMask & DIR_E) != 0) ? computeGrassOverhangTintRgba8888(gx + 1, gy) : BiomeVisualProfile.WHITE_RGBA8888;
        int grassS = ((grassMask & DIR_S) != 0) ? computeGrassOverhangTintRgba8888(gx, gy + 1) : BiomeVisualProfile.WHITE_RGBA8888;
        int grassW = ((grassMask & DIR_W) != 0) ? computeGrassOverhangTintRgba8888(gx - 1, gy) : BiomeVisualProfile.WHITE_RGBA8888;

        int shoreN = ((shoreMask & DIR_N) != 0) ? computeShoreTintRgba8888(gx, gy - 1) : BiomeVisualProfile.WHITE_RGBA8888;
        int shoreE = ((shoreMask & DIR_E) != 0) ? computeShoreTintRgba8888(gx + 1, gy) : BiomeVisualProfile.WHITE_RGBA8888;
        int shoreS = ((shoreMask & DIR_S) != 0) ? computeShoreTintRgba8888(gx, gy + 1) : BiomeVisualProfile.WHITE_RGBA8888;
        int shoreW = ((shoreMask & DIR_W) != 0) ? computeShoreTintRgba8888(gx - 1, gy) : BiomeVisualProfile.WHITE_RGBA8888;

        drawTileTransitionsTinted(batch, textureManager, grassMask, shoreMask, drawX, drawY,
                grassN, grassE, grassS, grassW, shoreN, shoreE, shoreS, shoreW);
    }

    /**
     * Zero-noise overload drawing biome-tinted grass overhangs and shoreline fringes from
     * precomputed cardinal neighbor tints, restoring {@link Color#WHITE} before returning.
     */
    public void drawTileTransitionsTinted(SpriteBatch batch, TextureManager textureManager,
                                          int grassMask, int shoreMask,
                                          float drawX, float drawY,
                                          int grassTintN, int grassTintE, int grassTintS, int grassTintW,
                                          int shoreTintN, int shoreTintE, int shoreTintS, int shoreTintW) {
        if (batch == null || textureManager == null || Gdx.gl == null) {
            return;
        }
        if ((grassMask == 0 && shoreMask == 0)
                || !textureManager.hasExtendedSheet(CompleteSheetId.TERRAIN_TRANSITIONS)) {
            batch.setColor(Color.WHITE);
            return;
        }

        int activeTint = 0;
        try {
            if (grassMask != 0) {
                activeTint = drawTransitionMaskTinted(batch, textureManager, grassMask, 0, drawX, drawY,
                        grassTintN, grassTintE, grassTintS, grassTintW, activeTint);
            }
            if (shoreMask != 0) {
                drawTransitionMaskTinted(batch, textureManager, shoreMask, 4, drawX, drawY,
                        shoreTintN, shoreTintE, shoreTintS, shoreTintW, activeTint);
            }
        } finally {
            batch.setColor(Color.WHITE);
        }
    }

    private static int drawTransitionMaskTinted(SpriteBatch batch, TextureManager textureManager,
                                                int mask, int baseOffset, float drawX, float drawY,
                                                int tintN, int tintE, int tintS, int tintW, int activeTint) {
        for (int dir = 0; dir < 4; dir++) {
            if ((mask & (1 << dir)) == 0) {
                continue;
            }
            TextureRegion overlay = textureManager.getExtendedFrame(
                    CompleteSheetId.TERRAIN_TRANSITIONS, baseOffset + dir);
            if (overlay != null && overlay.getTexture() != null) {
                int edgeTint = switch (dir) {
                    case 0 -> tintN;
                    case 1 -> tintE;
                    case 2 -> tintS;
                    default -> tintW;
                };
                if (edgeTint != activeTint) {
                    applyBatchTint(batch, edgeTint);
                    activeTint = edgeTint;
                }
                batch.draw(overlay.getTexture(), drawX, drawY, TileMap.TILE_SIZE, TileMap.TILE_SIZE,
                        overlay.getRegionX(), overlay.getRegionY(),
                        overlay.getRegionWidth(), overlay.getRegionHeight(),
                        false, true);
            }
        }
        return activeTint;
    }

    static void applyBatchTint(SpriteBatch batch, int rgba8888) {
        if (rgba8888 == BiomeVisualProfile.WHITE_RGBA8888) {
            batch.setColor(Color.WHITE);
        } else {
            float a = ((rgba8888 & 0xFF) == 0xFF) ? 1.0f : ((rgba8888 & 0xFF) / 255.0f);
            batch.setColor(
                    BiomeVisualProfile.unpackRed(rgba8888),
                    BiomeVisualProfile.unpackGreen(rgba8888),
                    BiomeVisualProfile.unpackBlue(rgba8888),
                    a
            );
        }
    }

    private static void drawTransitionMask(SpriteBatch batch, TextureManager textureManager,
                                           int mask, int baseOffset, float drawX, float drawY) {
        for (int dir = 0; dir < 4; dir++) {
            if ((mask & (1 << dir)) != 0) {
                TextureRegion overlay = textureManager.getExtendedFrame(
                        CompleteSheetId.TERRAIN_TRANSITIONS, baseOffset + dir);
                if (overlay != null && overlay.getTexture() != null) {
                    batch.draw(overlay.getTexture(), drawX, drawY, TileMap.TILE_SIZE, TileMap.TILE_SIZE,
                            overlay.getRegionX(), overlay.getRegionY(),
                            overlay.getRegionWidth(), overlay.getRegionHeight(),
                            false, true);
                }
            }
        }
    }
}
