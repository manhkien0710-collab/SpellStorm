package com.spellstorm.world;

import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Strict, deterministic UTF-8 JSON codec for Phase F.2 {@link WorldSaveSnapshot} files.
 *
 * <p>Serialization preserves 64-bit seeds (as strict signed decimal strings) and 64-bit
 * obstacle IDs (as strict {@code 0x0123456789ABCDEF} hex strings) without passing through
 * floating-point representation. Deserialization enforces strict RFC-8259 grammar, rejects
 * duplicate JSON keys, enforces bounded dimensions/counts, validates exact world/version
 * provenance, and distinguishes omitted vs empty pickup/entity snapshots.
 */
public final class WorldSaveCodec {

    public static final int MAX_SAVE_FILE_BYTES = 16 * 1024 * 1024;
    public static final int MAX_CHUNK_RECORDS = 100_000;
    public static final int MAX_REMOVALS_PER_CHUNK = 4_096;
    public static final int MAX_PICKUPS_PER_CHUNK = 1_024;
    public static final int MAX_ENTITIES_PER_CHUNK = 1_024;
    public static final int MAX_STRING_LEN = 4_096;
    public static final int MAX_JSON_DEPTH = 16;

    private static final Set<String> ROOT_KEYS = Set.of("format", "formatVersion", "world", "chunks");
    private static final Set<String> WORLD_KEYS = Set.of(
            "mode", "seed", "generationVersion", "templateVersion", "deltaSchemaVersion");
    private static final Set<String> CHUNK_KEYS = Set.of(
            "cx", "cy", "deltaSchemaVersion", "tiles", "removedObstacleIds",
            "hasPickupSnapshot", "persistentPickups", "hasEntitySnapshot", "persistentEntities");
    private static final Set<String> TILE_KEYS = Set.of("lx", "ly", "tile");
    private static final Set<String> PICKUP_KEYS = Set.of("localX", "localY", "pickupType", "value");
    private static final Set<String> ENTITY_KEYS = Set.of("entityId", "localX", "localY", "health", "stateData");

    private static final Map<String, TileType> TILE_BY_NAME;

    static {
        Map<String, TileType> m = new HashMap<>();
        for (TileType t : TileType.values()) {
            m.put(t.name(), t);
        }
        TILE_BY_NAME = Collections.unmodifiableMap(m);
    }

    private WorldSaveCodec() {
    }

    /**
     * Validates a {@link WorldSaveSnapshot} header, sparse delta records, and embedded DTO payloads
     * using the exact same semantic rules enforced during deserialization.
     */
    public static WorldSaveResult validateSnapshot(WorldSaveSnapshot snapshot) {
        if (snapshot == null) {
            return WorldSaveResult.failure(WorldSaveResult.Status.INVALID_PAYLOAD, null,
                    "WorldSaveSnapshot cannot be null");
        }
        WorldSaveResult headerFailure = validateHeaderVersionsAndMode(
                snapshot.getFormatVersion(),
                snapshot.getWorldMode(),
                snapshot.getGenerationVersion(),
                snapshot.getTemplateVersion(),
                snapshot.getDeltaSchemaVersion());
        if (headerFailure != null) {
            return headerFailure;
        }
        List<ChunkDelta> chunks = snapshot.getChunks();
        if (chunks.size() > MAX_CHUNK_RECORDS) {
            return WorldSaveResult.failure(WorldSaveResult.Status.INVALID_PAYLOAD, null,
                    "Chunk record count exceeds limit: " + chunks.size());
        }
        Set<Long> seenKeys = new HashSet<>(chunks.size() * 2 + 4);
        for (ChunkDelta delta : chunks) {
            if (delta == null || delta.isEmpty()) {
                return WorldSaveResult.failure(WorldSaveResult.Status.INVALID_PAYLOAD, null,
                        "Snapshot contains null or empty chunk delta record");
            }
            if (delta.getSchemaVersion() != ChunkDelta.CURRENT_SCHEMA_VERSION
                    || !delta.isWorldIdentitySpecified()
                    || delta.hasLegacyIndexRemovals()) {
                return WorldSaveResult.failure(WorldSaveResult.Status.UNSUPPORTED_DELTA_SCHEMA, null,
                        "ChunkDelta identity/schema incompatible with F.2 contract: "
                                + ChunkKey.toString(delta.getChunkKey()));
            }
            if (delta.getWorldSeed() != snapshot.getWorldSeed()) {
                return WorldSaveResult.failure(WorldSaveResult.Status.SEED_MISMATCH, null,
                        "Chunk record seed differs from snapshot header: "
                                + ChunkKey.toString(delta.getChunkKey()));
            }
            if (delta.getGenerationVersion() != snapshot.getGenerationVersion()) {
                return WorldSaveResult.failure(WorldSaveResult.Status.GENERATION_VERSION_MISMATCH, null,
                        "Chunk record generationVersion differs from snapshot header: "
                                + ChunkKey.toString(delta.getChunkKey()));
            }
            if (delta.getTemplateVersion() != snapshot.getTemplateVersion()) {
                return WorldSaveResult.failure(WorldSaveResult.Status.TEMPLATE_VERSION_MISMATCH, null,
                        "Chunk record templateVersion differs from snapshot header: "
                                + ChunkKey.toString(delta.getChunkKey()));
            }
            if (!seenKeys.add(delta.getChunkKey())) {
                return WorldSaveResult.failure(WorldSaveResult.Status.DUPLICATE_CHUNK_RECORD, null,
                        "Duplicate chunk key in snapshot: " + ChunkKey.toString(delta.getChunkKey()));
            }
            String payloadErr = validateChunkDeltaPayload(delta);
            if (payloadErr != null) {
                return WorldSaveResult.failure(WorldSaveResult.Status.INVALID_PAYLOAD, null,
                        payloadErr + " in chunk " + ChunkKey.toString(delta.getChunkKey()));
            }
        }
        return WorldSaveResult.success(snapshot, null,
                "Validated " + chunks.size() + " sparse chunk delta(s)");
    }

    private static WorldSaveResult validateHeaderVersionsAndMode(
            int formatVersion, String worldMode, int generationVersion, int templateVersion, int deltaSchemaVersion) {
        if (formatVersion != WorldSaveSnapshot.FORMAT_VERSION) {
            return WorldSaveResult.failure(WorldSaveResult.Status.UNSUPPORTED_FORMAT_VERSION, null,
                    "Unsupported save formatVersion=" + formatVersion
                            + " (expected " + WorldSaveSnapshot.FORMAT_VERSION + ")");
        }
        if (!WorldSaveSnapshot.WORLD_MODE_INFINITE.equals(worldMode)) {
            return WorldSaveResult.failure(WorldSaveResult.Status.UNSUPPORTED_WORLD_MODE, null,
                    "Unsupported worldMode=" + worldMode);
        }
        if (!TerrainGenerator.isSupportedGenerationVersion(generationVersion)) {
            return WorldSaveResult.failure(WorldSaveResult.Status.GENERATION_VERSION_MISMATCH, null,
                    "Unsupported generationVersion=" + generationVersion
                            + " (supported: " + TerrainGenerator.SUPPORTED_MIN_GENERATION_VERSION
                            + ".." + TerrainGenerator.SUPPORTED_MAX_GENERATION_VERSION + ")");
        }
        if (templateVersion != AncientRuinsLandmarkPlanner.TEMPLATE_VERSION) {
            return WorldSaveResult.failure(WorldSaveResult.Status.TEMPLATE_VERSION_MISMATCH, null,
                    "templateVersion mismatch: save=" + templateVersion
                            + " engine=" + AncientRuinsLandmarkPlanner.TEMPLATE_VERSION);
        }
        if (deltaSchemaVersion != ChunkDelta.CURRENT_SCHEMA_VERSION) {
            return WorldSaveResult.failure(WorldSaveResult.Status.UNSUPPORTED_DELTA_SCHEMA, null,
                    "Unsupported deltaSchemaVersion=" + deltaSchemaVersion
                            + " (expected " + ChunkDelta.CURRENT_SCHEMA_VERSION + ")");
        }
        return null;
    }

    static String validateSavedPickup(ChunkDelta.SavedPickup p) {
        if (p == null) {
            return "persistentPickup entry cannot be null";
        }
        if (!Float.isFinite(p.localX()) || !Float.isFinite(p.localY())) {
            return "persistentPickup coordinates must be finite";
        }
        String type = p.pickupType();
        if (type == null || type.isEmpty() || type.length() > MAX_STRING_LEN) {
            return "persistentPickup.pickupType must be non-empty and within " + MAX_STRING_LEN + " chars";
        }
        return null;
    }

    static String validateSavedEntity(ChunkDelta.SavedEntityState e) {
        if (e == null) {
            return "persistentEntity entry cannot be null";
        }
        String eid = e.entityId();
        if (eid == null || eid.isEmpty() || eid.length() > MAX_STRING_LEN) {
            return "persistentEntity.entityId must be non-empty and within " + MAX_STRING_LEN + " chars";
        }
        if (!Float.isFinite(e.localX()) || !Float.isFinite(e.localY()) || !Float.isFinite(e.health())) {
            return "persistentEntity coordinates and health must be finite";
        }
        // Note: empty stateData ("") is valid opaque data; only null or overlong strings are rejected.
        String sdata = e.stateData();
        if (sdata == null || sdata.length() > MAX_STRING_LEN) {
            return "persistentEntity.stateData must be non-null and within " + MAX_STRING_LEN + " chars";
        }
        return null;
    }

    static String validateSnapshotAttachments(ChunkDelta delta) {
        if (delta == null) {
            return "ChunkDelta cannot be null";
        }
        List<ChunkDelta.SavedPickup> pickups = delta.getPersistentPickups();
        if (delta.hasPickupSnapshot()) {
            if (pickups.size() > MAX_PICKUPS_PER_CHUNK) {
                return "Persistent pickup count exceeds limit: " + pickups.size();
            }
            for (ChunkDelta.SavedPickup p : pickups) {
                String err = validateSavedPickup(p);
                if (err != null) {
                    return err;
                }
            }
        } else if (!pickups.isEmpty()) {
            return "persistentPickups present when hasPickupSnapshot=false";
        }

        List<ChunkDelta.SavedEntityState> entities = delta.getPersistentEntities();
        if (delta.hasEntitySnapshot()) {
            if (entities.size() > MAX_ENTITIES_PER_CHUNK) {
                return "Persistent entity count exceeds limit: " + entities.size();
            }
            for (ChunkDelta.SavedEntityState e : entities) {
                String err = validateSavedEntity(e);
                if (err != null) {
                    return err;
                }
            }
        } else if (!entities.isEmpty()) {
            return "persistentEntities present when hasEntitySnapshot=false";
        }
        return null;
    }

    static String validateChunkDeltaPayload(ChunkDelta delta) {
        if (delta == null) {
            return "ChunkDelta cannot be null";
        }
        Map<Short, Byte> tiles = delta.getTileModifications();
        if (tiles.size() > Chunk.TILE_COUNT) {
            return "Tile modification count exceeds limit: " + tiles.size();
        }
        for (Map.Entry<Short, Byte> entry : tiles.entrySet()) {
            if (entry.getKey() == null || entry.getValue() == null) {
                return "Null tile key or value";
            }
            int idx = entry.getKey() & 0xFFFF;
            int rawId = entry.getValue() & 0xFF;
            if (idx >= Chunk.TILE_COUNT || rawId > TileType.BRIDGE_V.getId()) {
                return "Invalid tile entry idx=" + idx + " id=" + rawId;
            }
        }
        Set<Long> removals = delta.getRemovedObstacleIds();
        if (removals.size() > MAX_REMOVALS_PER_CHUNK) {
            return "Removed obstacle count exceeds limit: " + removals.size();
        }
        for (Long id : removals) {
            if (id == null || id == Obstacle.NO_STABLE_ID) {
                return "Cannot encode or accept NO_STABLE_ID tombstone";
            }
        }
        return validateSnapshotAttachments(delta);
    }

    /**
     * Encodes a validated sparse {@link WorldSaveSnapshot} into deterministic UTF-8 JSON.
     */
    public static byte[] encode(WorldSaveSnapshot snapshot) {
        WorldSaveResult validation = validateSnapshot(snapshot);
        if (!validation.isSuccess()) {
            throw new IllegalArgumentException(validation.getStatus() + ": " + validation.getMessage());
        }

        List<ChunkDelta> chunks = snapshot.getChunks();

        StringBuilder sb = new StringBuilder(Math.max(256, chunks.size() * 192));
        sb.append("{\n");
        sb.append("  \"format\": ");
        appendJsonString(sb, WorldSaveSnapshot.FORMAT_ID);
        sb.append(",\n");
        sb.append("  \"formatVersion\": ").append(snapshot.getFormatVersion()).append(",\n");
        sb.append("  \"world\": {\n");
        sb.append("    \"mode\": ");
        appendJsonString(sb, snapshot.getWorldMode());
        sb.append(",\n");
        sb.append("    \"seed\": ");
        appendJsonString(sb, Long.toString(snapshot.getWorldSeed()));
        sb.append(",\n");
        sb.append("    \"generationVersion\": ").append(snapshot.getGenerationVersion()).append(",\n");
        sb.append("    \"templateVersion\": ").append(snapshot.getTemplateVersion()).append(",\n");
        sb.append("    \"deltaSchemaVersion\": ").append(snapshot.getDeltaSchemaVersion()).append("\n");
        sb.append("  },\n");
        sb.append("  \"chunks\": [");

        boolean firstChunk = true;
        for (ChunkDelta delta : chunks) {
            if (firstChunk) {
                sb.append('\n');
                firstChunk = false;
            } else {
                sb.append(",\n");
            }
            encodeChunkDelta(sb, delta);
        }
        if (!firstChunk) {
            sb.append('\n').append("  ");
        }
        sb.append("]\n");
        sb.append("}\n");
        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static void encodeChunkDelta(StringBuilder sb, ChunkDelta delta) {
        int cx = ChunkKey.getX(delta.getChunkKey());
        int cy = ChunkKey.getY(delta.getChunkKey());

        sb.append("    {\n");
        sb.append("      \"cx\": ").append(cx).append(",\n");
        sb.append("      \"cy\": ").append(cy).append(",\n");
        sb.append("      \"deltaSchemaVersion\": ").append(delta.getSchemaVersion()).append(",\n");

        // 1. Tiles sorted deterministically by encoded index (0..1023)
        sb.append("      \"tiles\": [");
        Map<Short, Byte> tiles = delta.getTileModifications();
        if (!tiles.isEmpty()) {
            List<Map.Entry<Short, Byte>> sortedTiles = new ArrayList<>(tiles.entrySet());
            sortedTiles.sort(Comparator.comparingInt(e -> e.getKey() & 0xFFFF));
            sb.append('\n');
            for (int i = 0; i < sortedTiles.size(); i++) {
                Map.Entry<Short, Byte> entry = sortedTiles.get(i);
                int idx = entry.getKey() & 0xFFFF;
                int rawId = entry.getValue() & 0xFF;
                if (idx >= Chunk.TILE_COUNT || rawId > TileType.BRIDGE_V.getId()) {
                    throw new IllegalArgumentException("Invalid tile entry idx=" + idx + " id=" + rawId);
                }
                int lx = idx & (Chunk.CHUNK_TILES - 1);
                int ly = idx >>> 5;
                TileType t = TileType.fromId(rawId);
                sb.append("        {\"lx\": ").append(lx)
                        .append(", \"ly\": ").append(ly)
                        .append(", \"tile\": ");
                appendJsonString(sb, t.name());
                sb.append('}');
                if (i + 1 < sortedTiles.size()) {
                    sb.append(',');
                }
                sb.append('\n');
            }
            sb.append("      ");
        }
        sb.append("],\n");

        // 2. Removed 64-bit obstacle IDs formatted as exact 16-char uppercase hex
        sb.append("      \"removedObstacleIds\": [");
        Set<Long> removals = delta.getRemovedObstacleIds();
        if (removals.size() > MAX_REMOVALS_PER_CHUNK) {
            throw new IllegalArgumentException("Removed obstacle count exceeds limit: " + removals.size());
        }
        if (!removals.isEmpty()) {
            Long[] sortedIds = removals.toArray(new Long[0]);
            Arrays.sort(sortedIds, Long::compareUnsigned);
            sb.append('\n');
            for (int i = 0; i < sortedIds.length; i++) {
                long id = sortedIds[i];
                if (id == Obstacle.NO_STABLE_ID) {
                    throw new IllegalArgumentException("Cannot encode NO_STABLE_ID tombstone");
                }
                sb.append("        ").append(String.format(Locale.ROOT, "\"0x%016X\"", id));
                if (i + 1 < sortedIds.length) {
                    sb.append(',');
                }
                sb.append('\n');
            }
            sb.append("      ");
        }
        sb.append("],\n");

        // 3. Pickup snapshot flag and optional payload
        boolean hasPickups = delta.hasPickupSnapshot();
        sb.append("      \"hasPickupSnapshot\": ").append(hasPickups);
        if (hasPickups) {
            List<ChunkDelta.SavedPickup> pickups = delta.getPersistentPickups();
            if (pickups.size() > MAX_PICKUPS_PER_CHUNK) {
                throw new IllegalArgumentException("Persistent pickup count exceeds limit: " + pickups.size());
            }
            sb.append(",\n      \"persistentPickups\": [");
            if (!pickups.isEmpty()) {
                sb.append('\n');
                for (int i = 0; i < pickups.size(); i++) {
                    ChunkDelta.SavedPickup p = pickups.get(i);
                    sb.append("        {\"localX\": ").append(formatFloat(p.localX()))
                            .append(", \"localY\": ").append(formatFloat(p.localY()))
                            .append(", \"pickupType\": ");
                    appendJsonString(sb, p.pickupType());
                    sb.append(", \"value\": ").append(p.value()).append('}');
                    if (i + 1 < pickups.size()) {
                        sb.append(',');
                    }
                    sb.append('\n');
                }
                sb.append("      ");
            }
            sb.append(']');
        }
        sb.append(",\n");

        // 4. Entity snapshot flag and optional payload
        boolean hasEntities = delta.hasEntitySnapshot();
        sb.append("      \"hasEntitySnapshot\": ").append(hasEntities);
        if (hasEntities) {
            List<ChunkDelta.SavedEntityState> entities = delta.getPersistentEntities();
            if (entities.size() > MAX_ENTITIES_PER_CHUNK) {
                throw new IllegalArgumentException("Persistent entity count exceeds limit: " + entities.size());
            }
            sb.append(",\n      \"persistentEntities\": [");
            if (!entities.isEmpty()) {
                sb.append('\n');
                for (int i = 0; i < entities.size(); i++) {
                    ChunkDelta.SavedEntityState e = entities.get(i);
                    sb.append("        {\"entityId\": ");
                    appendJsonString(sb, e.entityId());
                    sb.append(", \"localX\": ").append(formatFloat(e.localX()))
                            .append(", \"localY\": ").append(formatFloat(e.localY()))
                            .append(", \"health\": ").append(formatFloat(e.health()))
                            .append(", \"stateData\": ");
                    appendJsonString(sb, e.stateData());
                    sb.append('}');
                    if (i + 1 < entities.size()) {
                        sb.append(',');
                    }
                    sb.append('\n');
                }
                sb.append("      ");
            }
            sb.append(']');
        }
        sb.append('\n');
        sb.append("    }");
    }

    /**
     * Decodes and validates a UTF-8 JSON world save byte payload without invoking any I/O
     * or modifying live engine state.
     */
    public static WorldSaveResult decode(byte[] rawBytes) {
        if (rawBytes == null || rawBytes.length == 0) {
            return WorldSaveResult.failure(WorldSaveResult.Status.CORRUPT_FILE, null,
                    "Save payload is empty");
        }
        if (rawBytes.length > MAX_SAVE_FILE_BYTES) {
            return WorldSaveResult.failure(WorldSaveResult.Status.FILE_TOO_LARGE, null,
                    "Save file exceeds limit of " + MAX_SAVE_FILE_BYTES + " bytes (actual=" + rawBytes.length + ")");
        }

        final String jsonText;
        try {
            CharsetDecoder decoder = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT);
            CharBuffer cb = decoder.decode(ByteBuffer.wrap(rawBytes));
            jsonText = cb.toString();
        } catch (CharacterCodingException e) {
            return WorldSaveResult.failure(WorldSaveResult.Status.CORRUPT_FILE, null,
                    "Save payload contains invalid UTF-8 sequence: " + e.getMessage());
        }

        final Object rootAny;
        try {
            StrictJsonParser parser = new StrictJsonParser(jsonText);
            rootAny = parser.parseRoot();
        } catch (JsonSyntaxFailure e) {
            return WorldSaveResult.failure(WorldSaveResult.Status.CORRUPT_FILE, null,
                    "Malformed JSON save file: " + e.getMessage());
        }

        if (!(rootAny instanceof JsonObj root)) {
            return WorldSaveResult.failure(WorldSaveResult.Status.INVALID_SCHEMA, null,
                    "Root JSON value must be an object");
        }

        String format = requireString(root, "format");
        if (!WorldSaveSnapshot.FORMAT_ID.equals(format)) {
            return WorldSaveResult.failure(WorldSaveResult.Status.INVALID_SCHEMA, null,
                    "Missing or unrecognized format header: " + format);
        }

        Integer formatVersion = parseStrictInt(root.fields.get("formatVersion"));
        if (formatVersion == null) {
            return WorldSaveResult.failure(WorldSaveResult.Status.INVALID_SCHEMA, null,
                    "Missing or non-integer formatVersion");
        }
        if (formatVersion != WorldSaveSnapshot.FORMAT_VERSION) {
            return WorldSaveResult.failure(WorldSaveResult.Status.UNSUPPORTED_FORMAT_VERSION, null,
                    "Unsupported save formatVersion=" + formatVersion
                            + " (expected " + WorldSaveSnapshot.FORMAT_VERSION + ")");
        }

        String unknownRootKey = findUnknownKey(root, ROOT_KEYS);
        if (unknownRootKey != null) {
            return WorldSaveResult.failure(WorldSaveResult.Status.INVALID_SCHEMA, null,
                    "Unexpected root property: " + unknownRootKey);
        }

        if (!(root.fields.get("world") instanceof JsonObj worldObj)) {
            return WorldSaveResult.failure(WorldSaveResult.Status.INVALID_SCHEMA, null,
                    "Missing or invalid 'world' header object");
        }
        String unknownWorldKey = findUnknownKey(worldObj, WORLD_KEYS);
        if (unknownWorldKey != null) {
            return WorldSaveResult.failure(WorldSaveResult.Status.INVALID_SCHEMA, null,
                    "Unexpected property in 'world': " + unknownWorldKey);
        }

        Object modeVal = worldObj.fields.get("mode");
        if (!(modeVal instanceof String worldMode)) {
            return WorldSaveResult.failure(WorldSaveResult.Status.INVALID_SCHEMA, null,
                    "Missing or non-string world.mode");
        }
        if (!WorldSaveSnapshot.WORLD_MODE_INFINITE.equals(worldMode)) {
            return WorldSaveResult.failure(WorldSaveResult.Status.UNSUPPORTED_WORLD_MODE, null,
                    "Unsupported world.mode=" + worldMode);
        }

        String seedText = requireString(worldObj, "seed");
        Long parsedSeed = parseStrictSignedDecimalLong(seedText);
        if (parsedSeed == null) {
            return WorldSaveResult.failure(WorldSaveResult.Status.INVALID_PAYLOAD, null,
                    "Invalid 64-bit world.seed string: " + seedText);
        }
        long worldSeed = parsedSeed;

        Integer genVer = parseStrictInt(worldObj.fields.get("generationVersion"));
        if (genVer == null) {
            return WorldSaveResult.failure(WorldSaveResult.Status.INVALID_SCHEMA, null,
                    "Missing or non-integer world.generationVersion");
        }
        if (!TerrainGenerator.isSupportedGenerationVersion(genVer)) {
            return WorldSaveResult.failure(WorldSaveResult.Status.GENERATION_VERSION_MISMATCH, null,
                    "Unsupported world.generationVersion=" + genVer
                            + " (supported: " + TerrainGenerator.SUPPORTED_MIN_GENERATION_VERSION
                            + ".." + TerrainGenerator.SUPPORTED_MAX_GENERATION_VERSION + ")");
        }

        Integer tplVer = parseStrictInt(worldObj.fields.get("templateVersion"));
        if (tplVer == null) {
            return WorldSaveResult.failure(WorldSaveResult.Status.INVALID_SCHEMA, null,
                    "Missing or non-integer world.templateVersion");
        }
        if (tplVer != AncientRuinsLandmarkPlanner.TEMPLATE_VERSION) {
            return WorldSaveResult.failure(WorldSaveResult.Status.TEMPLATE_VERSION_MISMATCH, null,
                    "world.templateVersion mismatch: save=" + tplVer
                            + " engine=" + AncientRuinsLandmarkPlanner.TEMPLATE_VERSION);
        }

        Integer deltaSchemaVer = parseStrictInt(worldObj.fields.get("deltaSchemaVersion"));
        if (deltaSchemaVer == null) {
            return WorldSaveResult.failure(WorldSaveResult.Status.INVALID_SCHEMA, null,
                    "Missing or non-integer world.deltaSchemaVersion");
        }
        if (deltaSchemaVer != ChunkDelta.CURRENT_SCHEMA_VERSION) {
            return WorldSaveResult.failure(WorldSaveResult.Status.UNSUPPORTED_DELTA_SCHEMA, null,
                    "Unsupported world.deltaSchemaVersion=" + deltaSchemaVer
                            + " (expected " + ChunkDelta.CURRENT_SCHEMA_VERSION + ")");
        }

        if (!(root.fields.get("chunks") instanceof JsonArr chunksArr)) {
            return WorldSaveResult.failure(WorldSaveResult.Status.INVALID_SCHEMA, null,
                    "Missing or non-array 'chunks' collection");
        }
        if (chunksArr.items.size() > MAX_CHUNK_RECORDS) {
            return WorldSaveResult.failure(WorldSaveResult.Status.INVALID_PAYLOAD, null,
                    "Chunk record count exceeds maximum " + MAX_CHUNK_RECORDS);
        }

        List<ChunkDelta> decodedDeltas = new ArrayList<>(chunksArr.items.size());
        Set<Long> seenChunkKeys = new HashSet<>(chunksArr.items.size() * 2 + 4);
        for (int i = 0; i < chunksArr.items.size(); i++) {
            Object item = chunksArr.items.get(i);
            if (!(item instanceof JsonObj chunkObj)) {
                return WorldSaveResult.failure(WorldSaveResult.Status.INVALID_SCHEMA, null,
                        "Chunk record #" + i + " must be a JSON object");
            }
            WorldSaveResult recRes = decodeChunkRecord(
                    chunkObj, i, worldSeed, genVer, tplVer, seenChunkKeys, decodedDeltas);
            if (recRes != null) {
                return recRes;
            }
        }

        WorldSaveSnapshot snapshot = new WorldSaveSnapshot(
                formatVersion, worldMode, worldSeed, genVer, tplVer, deltaSchemaVer, decodedDeltas);
        WorldSaveResult postValidation = validateSnapshot(snapshot);
        if (!postValidation.isSuccess()) {
            return postValidation;
        }
        return WorldSaveResult.success(snapshot, null,
                "Decoded " + decodedDeltas.size() + " sparse chunk delta(s)");
    }

    private static WorldSaveResult decodeChunkRecord(
            JsonObj chunkObj, int recordIdx, long worldSeed, int genVer, int tplVer,
            Set<Long> seenChunkKeys, List<ChunkDelta> out) {

        if (chunkObj.fields.containsKey("removedObstacleIndices")) {
            return WorldSaveResult.failure(WorldSaveResult.Status.UNSUPPORTED_DELTA_SCHEMA, null,
                    "Legacy index-based obstacle removals are unsupported in record #" + recordIdx);
        }
        Integer recSchema = parseStrictInt(chunkObj.fields.get("deltaSchemaVersion"));
        if (recSchema == null) {
            return WorldSaveResult.failure(WorldSaveResult.Status.INVALID_SCHEMA, null,
                    "Missing or non-integer deltaSchemaVersion in chunk record #" + recordIdx);
        }
        if (recSchema != ChunkDelta.CURRENT_SCHEMA_VERSION) {
            return WorldSaveResult.failure(WorldSaveResult.Status.UNSUPPORTED_DELTA_SCHEMA, null,
                    "Unsupported chunk deltaSchemaVersion=" + recSchema + " in record #" + recordIdx);
        }

        String unknownChunkKey = findUnknownKey(chunkObj, CHUNK_KEYS);
        if (unknownChunkKey != null) {
            return WorldSaveResult.failure(WorldSaveResult.Status.INVALID_SCHEMA, null,
                    "Unexpected property in chunk record #" + recordIdx + ": " + unknownChunkKey);
        }

        Integer cx = parseStrictInt(chunkObj.fields.get("cx"));
        Integer cy = parseStrictInt(chunkObj.fields.get("cy"));
        if (cx == null || cy == null) {
            return WorldSaveResult.failure(WorldSaveResult.Status.INVALID_PAYLOAD, null,
                    "Invalid signed integer cx/cy in chunk record #" + recordIdx);
        }
        long chunkKey = ChunkKey.of(cx, cy);
        if (!seenChunkKeys.add(chunkKey)) {
            return WorldSaveResult.failure(WorldSaveResult.Status.DUPLICATE_CHUNK_RECORD, null,
                    "Duplicate chunk record for (" + cx + ", " + cy + ")");
        }

        ChunkDelta delta = ChunkDelta.versioned(chunkKey, worldSeed, genVer, tplVer);

        // Tiles
        if (chunkObj.fields.containsKey("tiles")) {
            if (!(chunkObj.fields.get("tiles") instanceof JsonArr tilesArr)) {
                return WorldSaveResult.failure(WorldSaveResult.Status.INVALID_SCHEMA, null,
                        "tiles must be an array in chunk (" + cx + ", " + cy + ")");
            }
            if (tilesArr.items.size() > Chunk.TILE_COUNT) {
                return WorldSaveResult.failure(WorldSaveResult.Status.INVALID_PAYLOAD, null,
                        "tiles count exceeds 1024 in chunk (" + cx + ", " + cy + ")");
            }
            Set<Integer> seenTileCoords = new HashSet<>(tilesArr.items.size() * 2 + 4);
            for (int t = 0; t < tilesArr.items.size(); t++) {
                if (!(tilesArr.items.get(t) instanceof JsonObj tileObj)) {
                    return WorldSaveResult.failure(WorldSaveResult.Status.INVALID_SCHEMA, null,
                            "Tile entry must be an object in chunk (" + cx + ", " + cy + ")");
                }
                String unknownTileKey = findUnknownKey(tileObj, TILE_KEYS);
                if (unknownTileKey != null) {
                    return WorldSaveResult.failure(WorldSaveResult.Status.INVALID_SCHEMA, null,
                            "Unexpected tile key '" + unknownTileKey + "' in chunk (" + cx + ", " + cy + ")");
                }
                Integer lx = parseStrictInt(tileObj.fields.get("lx"));
                Integer ly = parseStrictInt(tileObj.fields.get("ly"));
                String tileName = requireString(tileObj, "tile");
                if (lx == null || ly == null || lx < 0 || lx >= Chunk.CHUNK_TILES
                        || ly < 0 || ly >= Chunk.CHUNK_TILES || tileName == null) {
                    return WorldSaveResult.failure(WorldSaveResult.Status.INVALID_PAYLOAD, null,
                            "Invalid tile coordinates or name in chunk (" + cx + ", " + cy + ")");
                }
                TileType tileType = TILE_BY_NAME.get(tileName);
                if (tileType == null) {
                    return WorldSaveResult.failure(WorldSaveResult.Status.INVALID_PAYLOAD, null,
                            "Unknown TileType '" + tileName + "' in chunk (" + cx + ", " + cy + ")");
                }
                int packed = (ly << 5) | lx;
                if (!seenTileCoords.add(packed)) {
                    return WorldSaveResult.failure(WorldSaveResult.Status.DUPLICATE_TILE_ENTRY, null,
                            "Duplicate tile entry (" + lx + "," + ly + ") in chunk (" + cx + ", " + cy + ")");
                }
                delta.recordTileChange(lx, ly, (byte) tileType.getId());
            }
        }

        // Removed obstacle IDs (strict 64-bit hex)
        if (chunkObj.fields.containsKey("removedObstacleIds")) {
            if (!(chunkObj.fields.get("removedObstacleIds") instanceof JsonArr remArr)) {
                return WorldSaveResult.failure(WorldSaveResult.Status.INVALID_SCHEMA, null,
                        "removedObstacleIds must be an array in chunk (" + cx + ", " + cy + ")");
            }
            if (remArr.items.size() > MAX_REMOVALS_PER_CHUNK) {
                return WorldSaveResult.failure(WorldSaveResult.Status.INVALID_PAYLOAD, null,
                        "removedObstacleIds exceeds limit in chunk (" + cx + ", " + cy + ")");
            }
            Set<Long> seenIds = new HashSet<>(remArr.items.size() * 2 + 4);
            for (Object idAny : remArr.items) {
                if (!(idAny instanceof String idStr)) {
                    return WorldSaveResult.failure(WorldSaveResult.Status.INVALID_PAYLOAD, null,
                            "Obstacle ID must be strict 0x hex string in chunk (" + cx + ", " + cy + ")");
                }
                Long parsedId = parseStrictHexId64(idStr);
                if (parsedId == null || parsedId == Obstacle.NO_STABLE_ID) {
                    return WorldSaveResult.failure(WorldSaveResult.Status.INVALID_PAYLOAD, null,
                            "Invalid or zero 64-bit obstacle tombstone ID '" + idStr
                                    + "' in chunk (" + cx + ", " + cy + ")");
                }
                if (!seenIds.add(parsedId)) {
                    return WorldSaveResult.failure(WorldSaveResult.Status.DUPLICATE_OBSTACLE_ID, null,
                            "Duplicate obstacle tombstone ID " + idStr + " in chunk (" + cx + ", " + cy + ")");
                }
                delta.recordObstacleRemovedById(parsedId);
            }
        }

        // Pickup snapshot contract (omitted vs empty)
        boolean hasPickupFlag = false;
        if (chunkObj.fields.containsKey("hasPickupSnapshot")) {
            Object flagAny = chunkObj.fields.get("hasPickupSnapshot");
            if (!(flagAny instanceof Boolean b)) {
                return WorldSaveResult.failure(WorldSaveResult.Status.INVALID_SCHEMA, null,
                        "hasPickupSnapshot must be boolean in chunk (" + cx + ", " + cy + ")");
            }
            hasPickupFlag = b;
        }
        boolean hasPickupsField = chunkObj.fields.containsKey("persistentPickups");
        if (!hasPickupFlag && hasPickupsField) {
            return WorldSaveResult.failure(WorldSaveResult.Status.INVALID_PAYLOAD, null,
                    "persistentPickups present when hasPickupSnapshot=false in chunk (" + cx + ", " + cy + ")");
        }
        if (hasPickupFlag && !hasPickupsField) {
            return WorldSaveResult.failure(WorldSaveResult.Status.INVALID_PAYLOAD, null,
                    "hasPickupSnapshot=true requires persistentPickups array in chunk (" + cx + ", " + cy + ")");
        }
        if (hasPickupFlag) {
            if (!(chunkObj.fields.get("persistentPickups") instanceof JsonArr pArr)) {
                return WorldSaveResult.failure(WorldSaveResult.Status.INVALID_SCHEMA, null,
                        "persistentPickups must be array in chunk (" + cx + ", " + cy + ")");
            }
            if (pArr.items.size() > MAX_PICKUPS_PER_CHUNK) {
                return WorldSaveResult.failure(WorldSaveResult.Status.INVALID_PAYLOAD, null,
                        "persistentPickups exceeds limit in chunk (" + cx + ", " + cy + ")");
            }
            List<ChunkDelta.SavedPickup> pickups = new ArrayList<>(pArr.items.size());
            for (Object pAny : pArr.items) {
                if (!(pAny instanceof JsonObj pObj)) {
                    return WorldSaveResult.failure(WorldSaveResult.Status.INVALID_SCHEMA, null,
                            "Pickup entry must be object in chunk (" + cx + ", " + cy + ")");
                }
                String unknownPKey = findUnknownKey(pObj, PICKUP_KEYS);
                if (unknownPKey != null) {
                    return WorldSaveResult.failure(WorldSaveResult.Status.INVALID_SCHEMA, null,
                            "Unexpected pickup key '" + unknownPKey + "'");
                }
                Float lx = parseFiniteFloat(pObj.fields.get("localX"));
                Float ly = parseFiniteFloat(pObj.fields.get("localY"));
                String type = requireString(pObj, "pickupType");
                Integer val = parseStrictInt(pObj.fields.get("value"));
                if (lx == null || ly == null || type == null || val == null) {
                    return WorldSaveResult.failure(WorldSaveResult.Status.INVALID_PAYLOAD, null,
                            "Invalid persistentPickup payload in chunk (" + cx + ", " + cy + ")");
                }
                ChunkDelta.SavedPickup pickup = new ChunkDelta.SavedPickup(lx, ly, type, val);
                String pickupErr = validateSavedPickup(pickup);
                if (pickupErr != null) {
                    return WorldSaveResult.failure(WorldSaveResult.Status.INVALID_PAYLOAD, null,
                            pickupErr + " in chunk (" + cx + ", " + cy + ")");
                }
                pickups.add(pickup);
            }
            delta.replacePersistentPickups(pickups);
        }

        // Entity snapshot contract (omitted vs empty)
        boolean hasEntityFlag = false;
        if (chunkObj.fields.containsKey("hasEntitySnapshot")) {
            Object flagAny = chunkObj.fields.get("hasEntitySnapshot");
            if (!(flagAny instanceof Boolean b)) {
                return WorldSaveResult.failure(WorldSaveResult.Status.INVALID_SCHEMA, null,
                        "hasEntitySnapshot must be boolean in chunk (" + cx + ", " + cy + ")");
            }
            hasEntityFlag = b;
        }
        boolean hasEntitiesField = chunkObj.fields.containsKey("persistentEntities");
        if (!hasEntityFlag && hasEntitiesField) {
            return WorldSaveResult.failure(WorldSaveResult.Status.INVALID_PAYLOAD, null,
                    "persistentEntities present when hasEntitySnapshot=false in chunk (" + cx + ", " + cy + ")");
        }
        if (hasEntityFlag && !hasEntitiesField) {
            return WorldSaveResult.failure(WorldSaveResult.Status.INVALID_PAYLOAD, null,
                    "hasEntitySnapshot=true requires persistentEntities array in chunk (" + cx + ", " + cy + ")");
        }
        if (hasEntityFlag) {
            if (!(chunkObj.fields.get("persistentEntities") instanceof JsonArr eArr)) {
                return WorldSaveResult.failure(WorldSaveResult.Status.INVALID_SCHEMA, null,
                        "persistentEntities must be array in chunk (" + cx + ", " + cy + ")");
            }
            if (eArr.items.size() > MAX_ENTITIES_PER_CHUNK) {
                return WorldSaveResult.failure(WorldSaveResult.Status.INVALID_PAYLOAD, null,
                        "persistentEntities exceeds limit in chunk (" + cx + ", " + cy + ")");
            }
            List<ChunkDelta.SavedEntityState> entities = new ArrayList<>(eArr.items.size());
            for (Object eAny : eArr.items) {
                if (!(eAny instanceof JsonObj eObj)) {
                    return WorldSaveResult.failure(WorldSaveResult.Status.INVALID_SCHEMA, null,
                            "Entity entry must be object in chunk (" + cx + ", " + cy + ")");
                }
                String unknownEKey = findUnknownKey(eObj, ENTITY_KEYS);
                if (unknownEKey != null) {
                    return WorldSaveResult.failure(WorldSaveResult.Status.INVALID_SCHEMA, null,
                            "Unexpected entity key '" + unknownEKey + "'");
                }
                String eid = requireString(eObj, "entityId");
                Float lx = parseFiniteFloat(eObj.fields.get("localX"));
                Float ly = parseFiniteFloat(eObj.fields.get("localY"));
                Float hp = parseFiniteFloat(eObj.fields.get("health"));
                String sdata = requireString(eObj, "stateData");
                if (eid == null || lx == null || ly == null || hp == null || sdata == null) {
                    return WorldSaveResult.failure(WorldSaveResult.Status.INVALID_PAYLOAD, null,
                            "Invalid persistentEntity payload in chunk (" + cx + ", " + cy + ")");
                }
                ChunkDelta.SavedEntityState entity = new ChunkDelta.SavedEntityState(eid, lx, ly, hp, sdata);
                String entityErr = validateSavedEntity(entity);
                if (entityErr != null) {
                    return WorldSaveResult.failure(WorldSaveResult.Status.INVALID_PAYLOAD, null,
                            entityErr + " in chunk (" + cx + ", " + cy + ")");
                }
                entities.add(entity);
            }
            delta.replacePersistentEntities(entities);
        }

        if (delta.isEmpty()) {
            return WorldSaveResult.failure(WorldSaveResult.Status.INVALID_PAYLOAD, null,
                    "Empty chunk record (" + cx + ", " + cy + ") is not allowed inside 'chunks'");
        }

        out.add(delta.toFrozenSnapshot());
        return null;
    }

    // =========================================================================
    // Validation & Formatting Helpers
    // =========================================================================

    private static String formatFloat(float v) {
        if (v == 0.0f) {
            return "0.0";
        }
        return Float.toString(v);
    }

    private static void appendJsonString(StringBuilder sb, String s) {
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\b' -> sb.append("\\b");
                case '\f' -> sb.append("\\f");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) {
                        sb.append(String.format(Locale.ROOT, "\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        sb.append('"');
    }

    private static String requireString(JsonObj obj, String key) {
        Object val = obj.fields.get(key);
        return (val instanceof String s && s.length() <= MAX_STRING_LEN) ? s : null;
    }

    private static String findUnknownKey(JsonObj obj, Set<String> allowed) {
        for (String k : obj.fields.keySet()) {
            if (!allowed.contains(k)) {
                return k;
            }
        }
        return null;
    }

    private static Integer parseStrictInt(Object val) {
        if (!(val instanceof JsonNum num)) {
            return null;
        }
        String lex = num.lexeme;
        if (lex.indexOf('.') >= 0 || lex.indexOf('e') >= 0 || lex.indexOf('E') >= 0) {
            return null;
        }
        try {
            return Integer.parseInt(lex);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static Float parseFiniteFloat(Object val) {
        if (!(val instanceof JsonNum num)) {
            return null;
        }
        try {
            float f = Float.parseFloat(num.lexeme);
            return Float.isFinite(f) ? f : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static Long parseStrictSignedDecimalLong(String s) {
        if (s == null || s.isEmpty() || s.length() > 24) {
            return null;
        }
        int start = 0;
        if (s.charAt(0) == '-') {
            if (s.length() == 1) {
                return null;
            }
            start = 1;
        }
        for (int i = start; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < '0' || c > '9') {
                return null;
            }
        }
        if (s.length() > start + 1 && s.charAt(start) == '0') {
            return null;
        }
        try {
            long parsed = Long.parseLong(s);
            return Long.toString(parsed).equals(s) ? parsed : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static Long parseStrictHexId64(String s) {
        if (s == null || s.length() != 18 || s.charAt(0) != '0'
                || (s.charAt(1) != 'x' && s.charAt(1) != 'X')) {
            return null;
        }
        for (int i = 2; i < 18; i++) {
            char c = s.charAt(i);
            boolean hex = (c >= '0' && c <= '9')
                    || (c >= 'a' && c <= 'f')
                    || (c >= 'A' && c <= 'F');
            if (!hex) {
                return null;
            }
        }
        try {
            return Long.parseUnsignedLong(s.substring(2), 16);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    // =========================================================================
    // Minimal Strict RFC-8259 JSON Recursive-Descent Parser
    // =========================================================================

    private static final class JsonObj {
        final Map<String, Object> fields = new LinkedHashMap<>();
    }

    private static final class JsonArr {
        final List<Object> items = new ArrayList<>();
    }

    private static final class JsonNum {
        final String lexeme;

        JsonNum(String lexeme) {
            this.lexeme = lexeme;
        }
    }

    private static final class JsonSyntaxFailure extends RuntimeException {
        JsonSyntaxFailure(String msg) {
            super(msg);
        }
    }

    private static final class StrictJsonParser {
        private final String src;
        private final int len;
        private int pos = 0;

        StrictJsonParser(String src) {
            this.src = src;
            this.len = src.length();
        }

        Object parseRoot() {
            skipWhitespace();
            if (pos >= len) {
                throw new JsonSyntaxFailure("Empty JSON input");
            }
            Object value = parseValue(0);
            skipWhitespace();
            if (pos < len) {
                throw new JsonSyntaxFailure("Unexpected trailing characters at offset " + pos);
            }
            return value;
        }

        private Object parseValue(int depth) {
            if (depth > MAX_JSON_DEPTH) {
                throw new JsonSyntaxFailure("JSON nesting depth exceeds " + MAX_JSON_DEPTH);
            }
            skipWhitespace();
            if (pos >= len) {
                throw new JsonSyntaxFailure("Unexpected end of JSON input");
            }
            char c = src.charAt(pos);
            return switch (c) {
                case '{' -> parseObject(depth + 1);
                case '[' -> parseArray(depth + 1);
                case '"' -> parseString();
                case 't' -> parseLiteral("true", Boolean.TRUE);
                case 'f' -> parseLiteral("false", Boolean.FALSE);
                case 'n' -> parseLiteral("null", null);
                default -> {
                    if (c == '-' || (c >= '0' && c <= '9')) {
                        yield parseNumber();
                    }
                    throw new JsonSyntaxFailure("Unexpected token '" + c + "' at offset " + pos);
                }
            };
        }

        private JsonObj parseObject(int depth) {
            pos++; // '{'
            skipWhitespace();
            JsonObj obj = new JsonObj();
            if (pos < len && src.charAt(pos) == '}') {
                pos++;
                return obj;
            }
            while (true) {
                skipWhitespace();
                if (pos >= len || src.charAt(pos) != '"') {
                    throw new JsonSyntaxFailure("Expected string object key at offset " + pos);
                }
                String key = parseString();
                if (obj.fields.containsKey(key)) {
                    throw new JsonSyntaxFailure("Duplicate JSON object key: '" + key + "'");
                }
                skipWhitespace();
                if (pos >= len || src.charAt(pos) != ':') {
                    throw new JsonSyntaxFailure("Expected ':' after object key at offset " + pos);
                }
                pos++;
                Object val = parseValue(depth);
                obj.fields.put(key, val);
                skipWhitespace();
                if (pos >= len) {
                    throw new JsonSyntaxFailure("Unterminated JSON object");
                }
                char next = src.charAt(pos++);
                if (next == '}') {
                    return obj;
                }
                if (next != ',') {
                    throw new JsonSyntaxFailure("Expected ',' or '}' in object at offset " + (pos - 1));
                }
            }
        }

        private JsonArr parseArray(int depth) {
            pos++; // '['
            skipWhitespace();
            JsonArr arr = new JsonArr();
            if (pos < len && src.charAt(pos) == ']') {
                pos++;
                return arr;
            }
            while (true) {
                Object val = parseValue(depth);
                arr.items.add(val);
                skipWhitespace();
                if (pos >= len) {
                    throw new JsonSyntaxFailure("Unterminated JSON array");
                }
                char next = src.charAt(pos++);
                if (next == ']') {
                    return arr;
                }
                if (next != ',') {
                    throw new JsonSyntaxFailure("Expected ',' or ']' in array at offset " + (pos - 1));
                }
            }
        }

        private String parseString() {
            pos++; // opening quote
            StringBuilder sb = new StringBuilder();
            while (pos < len) {
                char c = src.charAt(pos++);
                if (c == '"') {
                    return sb.toString();
                }
                if (c < 0x20) {
                    throw new JsonSyntaxFailure("Unescaped control character in JSON string");
                }
                if (c == '\\') {
                    if (pos >= len) {
                        throw new JsonSyntaxFailure("Unterminated escape in JSON string");
                    }
                    char esc = src.charAt(pos++);
                    switch (esc) {
                        case '"', '\\', '/' -> sb.append(esc);
                        case 'b' -> sb.append('\b');
                        case 'f' -> sb.append('\f');
                        case 'n' -> sb.append('\n');
                        case 'r' -> sb.append('\r');
                        case 't' -> sb.append('\t');
                        case 'u' -> {
                            if (pos + 4 > len) {
                                throw new JsonSyntaxFailure("Truncated \\u escape in JSON string");
                            }
                            int cp = 0;
                            for (int i = 0; i < 4; i++) {
                                char h = src.charAt(pos++);
                                int d = Character.digit(h, 16);
                                if (d < 0) {
                                    throw new JsonSyntaxFailure("Invalid hex digit in \\u escape");
                                }
                                cp = (cp << 4) | d;
                            }
                            sb.append((char) cp);
                        }
                        default -> throw new JsonSyntaxFailure("Invalid escape '\\" + esc + "'");
                    }
                } else {
                    sb.append(c);
                }
                if (sb.length() > MAX_STRING_LEN) {
                    throw new JsonSyntaxFailure("JSON string exceeds max length " + MAX_STRING_LEN);
                }
            }
            throw new JsonSyntaxFailure("Unterminated JSON string");
        }

        private Object parseLiteral(String literal, Object value) {
            if (pos + literal.length() > len || !src.regionMatches(pos, literal, 0, literal.length())) {
                throw new JsonSyntaxFailure("Invalid literal at offset " + pos);
            }
            pos += literal.length();
            return value;
        }

        private JsonNum parseNumber() {
            int start = pos;
            if (src.charAt(pos) == '-') {
                pos++;
            }
            if (pos >= len) {
                throw new JsonSyntaxFailure("Invalid number at offset " + start);
            }
            char first = src.charAt(pos);
            if (first == '0') {
                pos++;
                if (pos < len && src.charAt(pos) >= '0' && src.charAt(pos) <= '9') {
                    throw new JsonSyntaxFailure("Leading zeros are forbidden in JSON numbers");
                }
            } else if (first >= '1' && first <= '9') {
                pos++;
                while (pos < len && src.charAt(pos) >= '0' && src.charAt(pos) <= '9') {
                    pos++;
                }
            } else {
                throw new JsonSyntaxFailure("Invalid number start at offset " + start);
            }

            if (pos < len && src.charAt(pos) == '.') {
                pos++;
                if (pos >= len || src.charAt(pos) < '0' || src.charAt(pos) > '9') {
                    throw new JsonSyntaxFailure("Invalid fraction in number at offset " + pos);
                }
                while (pos < len && src.charAt(pos) >= '0' && src.charAt(pos) <= '9') {
                    pos++;
                }
            }
            if (pos < len && (src.charAt(pos) == 'e' || src.charAt(pos) == 'E')) {
                pos++;
                if (pos < len && (src.charAt(pos) == '+' || src.charAt(pos) == '-')) {
                    pos++;
                }
                if (pos >= len || src.charAt(pos) < '0' || src.charAt(pos) > '9') {
                    throw new JsonSyntaxFailure("Invalid exponent in number at offset " + pos);
                }
                while (pos < len && src.charAt(pos) >= '0' && src.charAt(pos) <= '9') {
                    pos++;
                }
            }
            return new JsonNum(src.substring(start, pos));
        }

        private void skipWhitespace() {
            while (pos < len) {
                char c = src.charAt(pos);
                if (c == ' ' || c == '\t' || c == '\n' || c == '\r') {
                    pos++;
                } else {
                    break;
                }
            }
        }
    }
}
