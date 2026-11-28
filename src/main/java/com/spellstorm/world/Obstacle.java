package com.spellstorm.world;

import com.badlogic.gdx.math.Rectangle;
import com.spellstorm.assets.BiomeArtRegistry.BiomePropId;
import com.spellstorm.math.CollisionUtils;
import com.spellstorm.math.Vector2D;

import java.util.Objects;

/**
 * Immutable representation of a placed environmental decoration/obstacle.
 *
 * Models visual bounds for frustum culling and collision circles for physics/navigation.
 * The anchor position represents the bottom-center of the object on the ground plane.
 */
public final class Obstacle {

    public static final long NO_STABLE_ID = 0L;

    private final DecoType type;
    private final Vector2D position;
    private final Vector2D collisionCenter;
    private final float collisionRadius;
    private final Vector2D collisionOffset;
    private final Rectangle visualBounds;
    private final boolean isSolid;
    private final long stableId;
    private final boolean landmarkProp;
    private final BiomePropId visualPropId;

    public Obstacle(DecoType type, Vector2D position, boolean solid) {
        this(type, position != null ? position.x : 0.0f, position != null ? position.y : 0.0f,
                solid, NO_STABLE_ID, false, null);
    }

    public Obstacle(DecoType type, Vector2D position, boolean solid, long stableId) {
        this(type, position != null ? position.x : 0.0f, position != null ? position.y : 0.0f,
                solid, stableId, false, null);
    }

    public Obstacle(DecoType type, float posX, float posY, boolean solid) {
        this(type, posX, posY, solid, NO_STABLE_ID, false, null);
    }

    public Obstacle(DecoType type, float posX, float posY, boolean solid, long stableId) {
        this(type, posX, posY, solid, stableId, false, null);
    }

    public Obstacle(DecoType type, float posX, float posY, boolean solid, long stableId,
                    boolean landmarkProp, BiomePropId visualPropId) {
        this.type = Objects.requireNonNull(type, "DecoType cannot be null");
        this.position = new Vector2D(posX, posY);
        this.isSolid = solid;
        this.stableId = stableId;
        this.landmarkProp = landmarkProp;
        this.visualPropId = visualPropId;

        this.collisionOffset = type.getCollisionOffset();
        this.collisionRadius = solid ? type.getDefaultCollisionRadius() : 0.0f;
        this.collisionCenter = new Vector2D(posX + collisionOffset.x, posY + collisionOffset.y);

        float w = type.getWidth();
        float h = type.getHeight();
        this.visualBounds = new Rectangle(posX - w * 0.5f, posY - h, w, h);
    }

    public Obstacle(DecoType type, Vector2D position) {
        this(type, position, type != null && type.isDefaultSolid(), NO_STABLE_ID);
    }

    public Obstacle(DecoType type, float posX, float posY) {
        this(type, posX, posY, type != null && type.isDefaultSolid(), NO_STABLE_ID);
    }

    public DecoType getType() {
        return type;
    }

    public Vector2D getPosition() {
        return position;
    }

    public Vector2D getCollisionCenter() {
        return collisionCenter;
    }

    public float getCollisionRadius() {
        return collisionRadius;
    }

    public Vector2D getCollisionOffset() {
        return collisionOffset;
    }

    public Rectangle getVisualBounds() {
        return visualBounds;
    }

    public boolean isSolid() {
        return isSolid;
    }

    public long getStableId() {
        return stableId;
    }

    public boolean hasStableId() {
        return stableId != NO_STABLE_ID;
    }

    public boolean isLandmarkProp() {
        return landmarkProp;
    }

    public BiomePropId getVisualPropId() {
        return visualPropId;
    }

    /**
     * Populates {@code out} with the effective world-space visual bounding rectangle
     * covering both canonical {@link DecoType} bounds and any larger MA.2 {@link BiomePropId}
     * sprite canvas (including its visual-only {@code groundingOffsetY}) for accurate frustum culling.
     * Zero allocations.
     */
    public Rectangle computeEffectiveVisualBounds(Rectangle out) {
        Rectangle target = (out != null) ? out : new Rectangle();
        target.set(visualBounds);
        if (visualPropId != null) {
            float vx = position.x - visualPropId.getPivotX();
            float vy = position.y - visualPropId.getPivotY() + visualPropId.getGroundingOffsetY();
            float vw = visualPropId.getWidth();
            float vh = visualPropId.getHeight();
            float minX = Math.min(target.x, vx);
            float minY = Math.min(target.y, vy);
            float maxX = Math.max(target.x + target.width, vx + vw);
            float maxY = Math.max(target.y + target.height, vy + vh);
            target.set(minX, minY, maxX - minX, maxY - minY);
        }
        return target;
    }

    /**
     * Returns a copy of this obstacle translated to the supplied coordinates while preserving identity.
     */
    public Obstacle withPosition(float newPosX, float newPosY) {
        return new Obstacle(type, newPosX, newPosY, isSolid, stableId, landmarkProp, visualPropId);
    }

    /**
     * Tests circle-circle collision against an entity circle using CollisionUtils.
     */
    public boolean collidesWith(Vector2D entityCenter, float entityRadius) {
        if (!isSolid || collisionRadius <= 0.0f || entityCenter == null || entityRadius < 0.0f) {
            return false;
        }
        return CollisionUtils.checkCircleVsCircle(
                collisionCenter.x, collisionCenter.y, collisionRadius,
                entityCenter.x, entityCenter.y, entityRadius
        );
    }

    public boolean collidesWith(float entityX, float entityY, float entityRadius) {
        if (!isSolid || collisionRadius <= 0.0f || entityRadius < 0.0f) {
            return false;
        }
        return CollisionUtils.checkCircleVsCircle(
                collisionCenter.x, collisionCenter.y, collisionRadius,
                entityX, entityY, entityRadius
        );
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        Obstacle obstacle = (Obstacle) o;
        return Float.compare(obstacle.collisionRadius, collisionRadius) == 0 &&
                isSolid == obstacle.isSolid &&
                stableId == obstacle.stableId &&
                type == obstacle.type &&
                Objects.equals(position, obstacle.position);
    }

    @Override
    public int hashCode() {
        return Objects.hash(type, position, collisionRadius, isSolid, stableId);
    }

    @Override
    public String toString() {
        return "Obstacle{" +
                "type=" + type +
                ", pos=" + position +
                ", colRadius=" + collisionRadius +
                ", solid=" + isSolid +
                (hasStableId() ? ", stableId=0x" + Long.toHexString(stableId) : "") +
                '}';
    }
}
