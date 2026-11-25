package com.spellstorm.world;

/**
 * Deterministic chunk coordinate PRNG seeding utilities using SplitMix64.
 * Guarantees zero PRNG coupling between chunks and bitwise repeatable decor streams.
 */
public final class ChunkSeeder {

    private static final long NON_ZERO_FALLBACK_ID = 0x9E3779B97F4A7C15L;
    private static final long NATURAL_OBSTACLE_DOMAIN = 0x4E617450L; // "NatP"
    private static final long LANDMARK_PROP_DOMAIN = 0x4C6D6B50L;    // "LmkP"

    private ChunkSeeder() {
        throw new UnsupportedOperationException("Utility class cannot be instantiated");
    }

    public static long ensureNonZeroId(long rawId) {
        return rawId == 0L ? NON_ZERO_FALLBACK_ID : rawId;
    }

    public static long hashString(long seed, String label) {
        long h = splitMix64(seed ^ 0xA0761D6478BD642FL);
        if (label != null) {
            for (int i = 0; i < label.length(); i++) {
                h = splitMix64(h ^ ((long) label.charAt(i) * 0xE7037ED1A0B428DBL));
            }
        }
        return h;
    }

    /**
     * Derives a seed-, version-, and macrocell-stable 64-bit identity for a generated natural prop.
     * Invariant under display sorting, chunk load order, eviction/reload, and floating-origin rebases.
     */
    public static long computeNaturalObstacleId(long worldSeed, int generationVersion,
                                                   int macrocellX, int macrocellY, int decoTypeId) {
        long h = hashChunkSeed(worldSeed ^ NATURAL_OBSTACLE_DOMAIN, macrocellX, macrocellY);
        h = hashSalt(h, generationVersion);
        h = hashSalt(h, decoTypeId);
        return ensureNonZeroId(h);
    }

    /**
     * Derives a seed-, template-version-, landmark-, and slot-stable 64-bit identity for a landmark prop.
     * Invariant under display sorting, seam chunk ownership, load order, and floating-origin rebases.
     */
    public static long computeLandmarkPropId(long worldSeed, int templateVersion,
                                                long landmarkId, String templateSlot, int decoTypeId) {
        long h = hashSalt(worldSeed ^ LANDMARK_PROP_DOMAIN, templateVersion);
        h = splitMix64(h ^ landmarkId);
        h = hashString(h, templateSlot);
        h = hashSalt(h, decoTypeId);
        return ensureNonZeroId(h);
    }

    /**
     * Hashes a 64-bit world seed and signed 32-bit chunk coordinates into an independent 64-bit chunk seed.
     * Uses SplitMix64 avalanching with golden ratio and MurmurHash constants.
     */
    public static long hashChunkSeed(long worldSeed, int cx, int cy) {
        long h = worldSeed + (long) cx * 0x9E3779B97F4A7C15L + (long) cy * 0xC6A4A7935BD1E995L;
        h = (h ^ (h >>> 30)) * 0xBF58476D1CE4E5B9L;
        h = (h ^ (h >>> 27)) * 0x94D049BB133111EBL;
        return h ^ (h >>> 31);
    }

    /**
     * Hashes a 64-bit seed with an integer salt (e.g., candidate decor index or layer ID).
     */
    public static long hashSalt(long seed, int salt) {
        long h = seed + (long) salt * 0x9E3779B97F4A7C15L;
        h = (h ^ (h >>> 30)) * 0xBF58476D1CE4E5B9L;
        h = (h ^ (h >>> 27)) * 0x94D049BB133111EBL;
        return h ^ (h >>> 31);
    }

    /**
     * Advances a SplitMix64 PRNG state and returns an avalanched 64-bit long.
     */
    public static long splitMix64(long state) {
        long z = state + 0x9E3779B97F4A7C15L;
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }
}
