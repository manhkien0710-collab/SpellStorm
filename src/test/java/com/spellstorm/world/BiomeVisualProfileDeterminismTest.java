package com.spellstorm.world;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.EnumSet;
import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("Phase D.1: BiomeVisualProfile Determinism, Partition-of-Unity & Tint Tests")
public class BiomeVisualProfileDeterminismTest {

    @Test
    @DisplayName("Immutable lookup: forBiome covers all 5 biomes, null defaults to PLAINS, BiomeType.getVisualProfile matches")
    public void testForBiomeAndBiomeTypeIntegration() {
        BiomeVisualProfile nullProfile = BiomeVisualProfile.forBiome(null);
        assertSame(BiomeVisualProfile.forBiome(BiomeType.PLAINS), nullProfile);
        assertEquals(BiomeType.PLAINS, nullProfile.getBiomeType());

        for (BiomeType biome : BiomeType.values()) {
            BiomeVisualProfile p1 = BiomeVisualProfile.forBiome(biome);
            BiomeVisualProfile p2 = biome.getVisualProfile();
            assertNotNull(p1);
            assertSame(p1, p2);
            assertEquals(biome, p1.getBiomeType());

            for (TileType tile : TileType.values()) {
                float r = p1.getGroundTintR(tile);
                float g = p1.getGroundTintG(tile);
                float b = p1.getGroundTintB(tile);
                assertTrue(r >= 0.0f && r <= 1.0f, biome + " " + tile + " R out of range: " + r);
                assertTrue(g >= 0.0f && g <= 1.0f, biome + " " + tile + " G out of range: " + g);
                assertTrue(b >= 0.0f && b <= 1.0f, biome + " " + tile + " B out of range: " + b);
            }
            assertTrue(p1.getOverhangTintR() >= 0.0f && p1.getOverhangTintR() <= 1.0f);
            assertTrue(p1.getOverhangTintG() >= 0.0f && p1.getOverhangTintG() <= 1.0f);
            assertTrue(p1.getOverhangTintB() >= 0.0f && p1.getOverhangTintB() <= 1.0f);
            assertTrue(p1.getShoreTintR() >= 0.0f && p1.getShoreTintR() <= 1.0f);
            assertTrue(p1.getShoreTintG() >= 0.0f && p1.getShoreTintG() <= 1.0f);
            assertTrue(p1.getShoreTintB() >= 0.0f && p1.getShoreTintB() <= 1.0f);
        }
    }

    @Test
    @DisplayName("Canonical readability: WATER, BRIDGE_H, BRIDGE_V, and null always return white (1,1,1) / 0xFFFFFFFF")
    public void testWaterAndBridgeCanonicalWhiteTint() {
        BiomeClassifier classifier = new BiomeClassifier(987654321L);
        TileType[] canonicalTiles = {TileType.WATER, TileType.BRIDGE_H, TileType.BRIDGE_V, null};

        for (BiomeType biome : BiomeType.values()) {
            BiomeVisualProfile p = BiomeVisualProfile.forBiome(biome);
            for (TileType tile : canonicalTiles) {
                assertEquals(1.0f, p.getGroundTintR(tile), 0.0f, biome + " " + tile + " R must be 1.0");
                assertEquals(1.0f, p.getGroundTintG(tile), 0.0f, biome + " " + tile + " G must be 1.0");
                assertEquals(1.0f, p.getGroundTintB(tile), 0.0f, biome + " " + tile + " B must be 1.0");
            }
        }

        int[] sampleCoords = {-100_000, -33, -1, 0, 1, 32, 100_000};
        for (int gx : sampleCoords) {
            for (int gy : sampleCoords) {
                for (TileType tile : canonicalTiles) {
                    assertEquals(0xFFFFFFFF, BiomeVisualProfile.computePackedTileTint(classifier, gx, gy, tile));
                }
            }
        }

        assertEquals(0xFFFFFFFF, BiomeVisualProfile.computePackedTileTint(null, 0, 0, TileType.GRASS));
        assertEquals(0xFFFFFFFF, BiomeVisualProfile.computePackedOverhangTint(null, 0, 0));
        assertEquals(0xFFFFFFFF, BiomeVisualProfile.computePackedShoreTint(null, 0, 0));
    }

    @Test
    @DisplayName("5-biome tint distinctness across GRASS, DIRT, SAND, and STONE")
    public void testFiveBiomeTintDistinctness() {
        BiomeType[] biomes = BiomeType.values();
        TileType[] groundTiles = {TileType.GRASS, TileType.DIRT, TileType.SAND, TileType.STONE};

        for (TileType tile : groundTiles) {
            Set<Integer> packedColors = new HashSet<>();
            for (int i = 0; i < biomes.length; i++) {
                BiomeVisualProfile pi = BiomeVisualProfile.forBiome(biomes[i]);
                int ri = Math.round(pi.getGroundTintR(tile) * 255.0f);
                int gi = Math.round(pi.getGroundTintG(tile) * 255.0f);
                int bi = Math.round(pi.getGroundTintB(tile) * 255.0f);
                int packed = (ri << 24) | (gi << 16) | (bi << 8) | 0xFF;
                assertTrue(packedColors.add(packed),
                        "All 5 biomes must have distinct packed tints for " + tile + " (collision on " + biomes[i] + ")");

                for (int j = i + 1; j < biomes.length; j++) {
                    BiomeVisualProfile pj = BiomeVisualProfile.forBiome(biomes[j]);
                    float dist = Math.abs(pi.getGroundTintR(tile) - pj.getGroundTintR(tile))
                            + Math.abs(pi.getGroundTintG(tile) - pj.getGroundTintG(tile))
                            + Math.abs(pi.getGroundTintB(tile) - pj.getGroundTintB(tile));
                    assertTrue(dist >= 0.03f,
                            "Tint separation between " + biomes[i] + " and " + biomes[j] + " for " + tile + " too small: " + dist);
                }
            }
            assertEquals(5, packedColors.size());
        }

        // Verify live multiplied framebuffer separation against canonical GRASS (52, 117, 57) and STONE (90, 101, 122)
        for (int i = 0; i < biomes.length; i++) {
            BiomeVisualProfile pi = BiomeVisualProfile.forBiome(biomes[i]);
            for (int j = i + 1; j < biomes.length; j++) {
                BiomeVisualProfile pj = BiomeVisualProfile.forBiome(biomes[j]);
                double grassDist = framebufferDist(52, 117, 57, pi, pj, TileType.GRASS);
                assertTrue(grassDist >= 24.0,
                        "Multiplied GRASS framebuffer separation between " + biomes[i] + " and " + biomes[j]
                                + " too small: " + grassDist);
                double stoneDist = framebufferDist(90, 101, 122, pi, pj, TileType.STONE);
                assertTrue(stoneDist >= 15.0,
                        "Multiplied STONE framebuffer separation between " + biomes[i] + " and " + biomes[j]
                                + " too small: " + stoneDist);
            }
        }
    }

    private static double framebufferDist(int baseR, int baseG, int baseB,
                                          BiomeVisualProfile p1, BiomeVisualProfile p2, TileType tile) {
        double dr = baseR * (p1.getGroundTintR(tile) - p2.getGroundTintR(tile));
        double dg = baseG * (p1.getGroundTintG(tile) - p2.getGroundTintG(tile));
        double db = baseB * (p1.getGroundTintB(tile) - p2.getGroundTintB(tile));
        return Math.sqrt(dr * dr + dg * dg + db * db);
    }

    @Test
    @DisplayName("computeBiomeWeights satisfies partition-of-unity (>= 0, sum == 1.0) and smoothstep continuity everywhere")
    public void testBiomeWeightsPartitionOfUnityAndContinuity() {
        assertThrows(IllegalArgumentException.class, () -> BiomeVisualProfile.computeBiomeWeights(0.5f, 0.5f, null));
        assertThrows(IllegalArgumentException.class, () -> BiomeVisualProfile.computeBiomeWeights(0.5f, 0.5f, new float[4]));

        float[] weights = new float[5];
        float[] prevWeights = new float[5];

        // Dense 2D sweep including out-of-range temperature/moisture values
        for (int ti = -10; ti <= 110; ti++) {
            float temp = ti * 0.01f;
            for (int mi = -10; mi <= 110; mi++) {
                float moist = mi * 0.01f;
                BiomeVisualProfile.computeBiomeWeights(temp, moist, weights);

                float sum = 0.0f;
                for (int b = 0; b < 5; b++) {
                    assertFalse(Float.isNaN(weights[b]));
                    assertTrue(weights[b] >= 0.0f && weights[b] <= 1.0f,
                            "Weight out of [0,1] at T=" + temp + ", M=" + moist + ": " + weights[b]);
                    sum += weights[b];
                }
                assertEquals(1.0f, sum, 1e-6f, "Weights must sum to 1.0 at T=" + temp + ", M=" + moist);

                // Smooth continuity along M sweep (step dM = 0.01f)
                if (mi > -10) {
                    for (int b = 0; b < 5; b++) {
                        float delta = Math.abs(weights[b] - prevWeights[b]);
                        assertTrue(delta < 0.14f,
                                "Discontinuous weight jump across dM=0.01 at T=" + temp + ", M=" + moist + ": " + delta);
                    }
                }
                System.arraycopy(weights, 0, prevWeights, 0, 5);
            }
        }

        // Smooth continuity along T sweep for fixed M values
        for (float moist : new float[]{0.15f, 0.40f, 0.425f, 0.45f, 0.75f}) {
            for (int ti = 0; ti <= 100; ti++) {
                float temp = ti * 0.01f;
                BiomeVisualProfile.computeBiomeWeights(temp, moist, weights);
                if (ti > 0) {
                    for (int b = 0; b < 5; b++) {
                        float delta = Math.abs(weights[b] - prevWeights[b]);
                        assertTrue(delta < 0.14f,
                                "Discontinuous weight jump across dT=0.01 at T=" + temp + ", M=" + moist + ": " + delta);
                    }
                }
                System.arraycopy(weights, 0, prevWeights, 0, 5);
            }
        }

        // Interior points map cleanly to 1.0 on expected biome
        assertDominantExact(0.15f, 0.20f, BiomeType.TUNDRA);
        assertDominantExact(0.15f, 0.70f, BiomeType.TAIGA);
        assertDominantExact(0.50f, 0.20f, BiomeType.PLAINS);
        assertDominantExact(0.50f, 0.70f, BiomeType.FOREST);
        assertDominantExact(0.85f, 0.20f, BiomeType.DESERT);
        assertDominantExact(0.85f, 0.70f, BiomeType.FOREST);

        // Exact boundary midpoint checks
        BiomeVisualProfile.computeBiomeWeights(0.35f, 0.20f, weights);
        assertEquals(0.5f, weights[BiomeType.TUNDRA.ordinal()], 1e-5f);
        assertEquals(0.5f, weights[BiomeType.PLAINS.ordinal()], 1e-5f);

        BiomeVisualProfile.computeBiomeWeights(0.65f, 0.20f, weights);
        assertEquals(0.5f, weights[BiomeType.PLAINS.ordinal()], 1e-5f);
        assertEquals(0.5f, weights[BiomeType.DESERT.ordinal()], 1e-5f);

        BiomeVisualProfile.computeBiomeWeights(0.85f, 0.40f, weights);
        assertEquals(0.5f, weights[BiomeType.DESERT.ordinal()], 1e-5f);
        assertEquals(0.5f, weights[BiomeType.FOREST.ordinal()], 1e-5f);

        // NaN input resilience
        BiomeVisualProfile.computeBiomeWeights(Float.NaN, Float.NaN, weights);
        float nanSum = weights[0] + weights[1] + weights[2] + weights[3] + weights[4];
        assertEquals(1.0f, nanSum, 1e-6f);
    }

    @Test
    @DisplayName("Packed RGBA8888 pack/unpack fidelity and interior match with profile getters")
    public void testPackedTintPackUnpackAndClassifierAgreement() {
        BiomeClassifier constantPlains = new BiomeClassifier(1L) {
            @Override
            public float getTemperature(int gx, int gy) {
                return 0.50f;
            }

            @Override
            public float getMoisture(int gx, int gy) {
                return 0.20f;
            }
        };

        BiomeVisualProfile plains = BiomeVisualProfile.forBiome(BiomeType.PLAINS);
        int grassTint = BiomeVisualProfile.computePackedTileTint(constantPlains, -17, 42, TileType.GRASS);
        assertEquals(0xFF, grassTint & 0xFF);
        assertEquals(plains.getGroundTintR(TileType.GRASS), BiomeVisualProfile.unpackRed(grassTint), 0.005f);
        assertEquals(plains.getGroundTintG(TileType.GRASS), BiomeVisualProfile.unpackGreen(grassTint), 0.005f);
        assertEquals(plains.getGroundTintB(TileType.GRASS), BiomeVisualProfile.unpackBlue(grassTint), 0.005f);

        int overhangTint = BiomeVisualProfile.computePackedOverhangTint(constantPlains, -17, 42);
        assertEquals(plains.getOverhangTintR(), BiomeVisualProfile.unpackRed(overhangTint), 0.005f);
        assertEquals(plains.getOverhangTintG(), BiomeVisualProfile.unpackGreen(overhangTint), 0.005f);
        assertEquals(plains.getOverhangTintB(), BiomeVisualProfile.unpackBlue(overhangTint), 0.005f);

        int shoreTint = BiomeVisualProfile.computePackedShoreTint(constantPlains, -17, 42);
        assertEquals(plains.getShoreTintR(), BiomeVisualProfile.unpackRed(shoreTint), 0.005f);
        assertEquals(plains.getShoreTintG(), BiomeVisualProfile.unpackGreen(shoreTint), 0.005f);
        assertEquals(plains.getShoreTintB(), BiomeVisualProfile.unpackBlue(shoreTint), 0.005f);

        // 4-way boundary midpoint (T=0.35, M=0.45): equal 0.25 blend of TUNDRA, TAIGA, PLAINS, FOREST
        BiomeClassifier fourWayCorner = new BiomeClassifier(1L) {
            @Override
            public float getTemperature(int gx, int gy) {
                return 0.35f;
            }

            @Override
            public float getMoisture(int gx, int gy) {
                return 0.45f;
            }
        };
        int cornerTint = BiomeVisualProfile.computePackedTileTint(fourWayCorner, 0, 0, TileType.GRASS);
        float expectedR = 0.25f * (BiomeVisualProfile.forBiome(BiomeType.TUNDRA).getGroundTintR(TileType.GRASS)
                + BiomeVisualProfile.forBiome(BiomeType.TAIGA).getGroundTintR(TileType.GRASS)
                + BiomeVisualProfile.forBiome(BiomeType.PLAINS).getGroundTintR(TileType.GRASS)
                + BiomeVisualProfile.forBiome(BiomeType.FOREST).getGroundTintR(TileType.GRASS));
        assertEquals(expectedR, BiomeVisualProfile.unpackRed(cornerTint), 0.005f);
    }

    @Test
    @DisplayName("selectVariantFrame: pure SplitMix determinism, signed coords, seed divergence, valid ranges & biome weights")
    public void testVariantFrameDeterminismAndBiomeWeighting() {
        long seedA = 123456789L;
        long seedB = 987654321L;

        // Canonical tiles always -1
        for (BiomeType b : BiomeType.values()) {
            assertEquals(-1, BiomeVisualProfile.selectVariantFrame(seedA, b, TileType.WATER, -5, 10));
            assertEquals(-1, BiomeVisualProfile.selectVariantFrame(seedA, b, TileType.BRIDGE_H, 0, 0));
            assertEquals(-1, BiomeVisualProfile.selectVariantFrame(seedA, b, TileType.BRIDGE_V, 100, -100));
            assertEquals(-1, BiomeVisualProfile.selectVariantFrame(seedA, b, null, 1, 2));
        }

        // Signed coords & multi-seed divergence
        int divergentCount = 0;
        int totalChecked = 0;
        for (int gy = -40; gy < 40; gy += 3) {
            for (int gx = -40; gx < 40; gx += 3) {
                int f1 = BiomeVisualProfile.selectVariantFrame(seedA, BiomeType.PLAINS, TileType.GRASS, gx, gy);
                int f2 = BiomeVisualProfile.selectVariantFrame(seedA, BiomeType.PLAINS, TileType.GRASS, gx, gy);
                assertEquals(f1, f2, "Variant selection must be bitwise identical for same inputs");
                assertTrue(f1 == -1 || (f1 >= 0 && f1 <= 2), "GRASS variant out of range: " + f1);

                int fDiff = BiomeVisualProfile.selectVariantFrame(seedB, BiomeType.PLAINS, TileType.GRASS, gx, gy);
                if (f1 != fDiff) {
                    divergentCount++;
                }
                totalChecked++;
            }
        }
        assertTrue(divergentCount > totalChecked / 4, "Different seeds must diverge meaningfully on variant frames");

        // Verify valid variant domain per tile type and biome weighting across 4000 negative+positive coordinates
        int plains01 = 0;
        int taigaBaseOrMoss = 0;
        int forest12 = 0;
        int tundraStone6 = 0;
        int plainsStone6 = 0;
        int desertSand7 = 0;
        int plainsSand7 = 0;
        int desertDirt4 = 0;
        int desertDirt35 = 0;

        int samples = 0;
        for (int gy = -100; gy < 100; gy += 5) {
            for (int gx = -100; gx < 100; gx += 2) {
                samples++;
                int gp = BiomeVisualProfile.selectVariantFrame(seedA, BiomeType.PLAINS, TileType.GRASS, gx, gy);
                assertTrue(gp == -1 || (gp >= 0 && gp <= 2));
                if (gp == 0 || gp == 1) plains01++;

                int gf = BiomeVisualProfile.selectVariantFrame(seedA, BiomeType.FOREST, TileType.GRASS, gx, gy);
                assertTrue(gf == -1 || (gf >= 0 && gf <= 2));
                if (gf == 1 || gf == 2) forest12++;

                int gt = BiomeVisualProfile.selectVariantFrame(seedA, BiomeType.TAIGA, TileType.GRASS, gx, gy);
                assertTrue(gt == -1 || (gt >= 0 && gt <= 2));
                if (gt == -1 || gt == 2) taigaBaseOrMoss++;

                int stTundra = BiomeVisualProfile.selectVariantFrame(seedA, BiomeType.TUNDRA, TileType.STONE, gx, gy);
                assertTrue(stTundra == -1 || stTundra == 6);
                if (stTundra == 6) tundraStone6++;

                int stPlains = BiomeVisualProfile.selectVariantFrame(seedA, BiomeType.PLAINS, TileType.STONE, gx, gy);
                assertTrue(stPlains == -1 || stPlains == 6);
                if (stPlains == 6) plainsStone6++;

                int sdDesert = BiomeVisualProfile.selectVariantFrame(seedA, BiomeType.DESERT, TileType.SAND, gx, gy);
                assertTrue(sdDesert == -1 || sdDesert == 7);
                if (sdDesert == 7) desertSand7++;

                int sdPlains = BiomeVisualProfile.selectVariantFrame(seedA, BiomeType.PLAINS, TileType.SAND, gx, gy);
                assertTrue(sdPlains == -1 || sdPlains == 7);
                if (sdPlains == 7) plainsSand7++;

                int dtDesert = BiomeVisualProfile.selectVariantFrame(seedA, BiomeType.DESERT, TileType.DIRT, gx, gy);
                assertTrue(dtDesert == -1 || (dtDesert >= 3 && dtDesert <= 5));
                if (dtDesert == 4) desertDirt4++;
                if (dtDesert == 3 || dtDesert == 5) desertDirt35++;
            }
        }

        assertTrue(plains01 > samples * 0.30, "PLAINS should favor clovers (0) and ferns (1): " + plains01 + "/" + samples);
        assertTrue(forest12 > samples * 0.35, "FOREST should favor moss (2) and ferns (1): " + forest12 + "/" + samples);
        assertTrue(taigaBaseOrMoss > samples * 0.80, "TAIGA should favor calm base (-1) and moss (2): " + taigaBaseOrMoss + "/" + samples);
        assertTrue(tundraStone6 > plainsStone6, "TUNDRA should favor weathered stone (6) over PLAINS");
        assertTrue(desertSand7 > plainsSand7, "DESERT should favor dune ripple (7) over PLAINS");
        assertTrue(desertDirt35 > desertDirt4 * 5, "DESERT dirt should strongly favor dry dirt (3/5) over green-tufted (4)");
    }

    @Test
    @DisplayName("TerrainGenerator helpers & classification contract remain backward-compatible across all 5 biomes")
    public void testTerrainGeneratorHelpersAndExistingContract() {
        long seed = 20261115L;
        TerrainGenerator gen = new TerrainGenerator(seed);
        BiomeClassifier classifier = gen.getBiomeClassifier();

        // Check classify(T, M) exact thresholds unchanged
        assertEquals(BiomeType.TUNDRA, classifier.classify(0.349f, 0.449f));
        assertEquals(BiomeType.TAIGA, classifier.classify(0.349f, 0.45f));
        assertEquals(BiomeType.PLAINS, classifier.classify(0.35f, 0.449f));
        assertEquals(BiomeType.FOREST, classifier.classify(0.35f, 0.45f));
        assertEquals(BiomeType.DESERT, classifier.classify(0.65f, 0.399f));
        assertEquals(BiomeType.FOREST, classifier.classify(0.65f, 0.40f));
        assertEquals(0.005f, BiomeClassifier.DEFAULT_BIOME_SCALE, 0.0f);

        Set<BiomeType> seen = EnumSet.noneOf(BiomeType.class);
        for (int gy = -1024; gy <= 1024; gy += 16) {
            for (int gx = -1024; gx <= 1024; gx += 16) {
                BiomeType biome = gen.getBiome(gx, gy);
                seen.add(biome);
                assertSame(BiomeVisualProfile.forBiome(biome), gen.getVisualProfile(gx, gy));

                TileType tile = gen.sampleTileType(gx, gy);
                int f = gen.selectVariantFrame(tile, gx, gy);
                assertEquals(BiomeVisualProfile.selectVariantFrame(seed, biome, tile, gx, gy), f);
            }
        }
        assertEquals(5, seen.size(), "All 5 biomes should appear across large world region");
    }

    private static void assertDominantExact(float temp, float moist, BiomeType expected) {
        float[] weights = new float[5];
        BiomeVisualProfile.computeBiomeWeights(temp, moist, weights);
        for (BiomeType b : BiomeType.values()) {
            float want = (b == expected) ? 1.0f : 0.0f;
            assertEquals(want, weights[b.ordinal()], 1e-6f,
                    "Expected weight " + want + " for " + b + " at T=" + temp + ", M=" + moist);
        }
    }
}
