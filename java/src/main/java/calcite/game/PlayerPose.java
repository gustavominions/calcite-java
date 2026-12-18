package calcite.game;

/** Player dimensions from world/collision.calx. The calculations intentionally widen floats after scaling. */
public enum PlayerPose {
    STANDING(0, 0.6F, 1.8F, 1.62F, false),
    FALL_FLYING(1, 0.6F, 0.6F, 0.4F, false),
    SLEEPING(2, 0.2F, 0.2F, 0.2F, true),
    SWIMMING(3, 0.6F, 0.6F, 0.4F, false),
    SPIN_ATTACK(4, 0.6F, 0.6F, 0.4F, false),
    CROUCHING(5, 0.6F, 1.5F, 1.27F, false),
    DYING(7, 0.2F, 0.2F, 1.62F, true);

    private final int wireId;
    private final float width, height, eyes;
    private final boolean fixed;

    PlayerPose(int wireId, float width, float height, float eyes, boolean fixed) {
        this.wireId = wireId;
        this.width = width;
        this.height = height;
        this.eyes = eyes;
        this.fixed = fixed;
    }
    public int wireId() { return wireId; }

    public static PlayerPose fromWireId(int id) {
        return switch (id) {
            case 1 -> FALL_FLYING; case 2 -> SLEEPING; case 3 -> SWIMMING;
            case 4 -> SPIN_ATTACK; case 5 -> CROUCHING; case 7 -> DYING;
            default -> STANDING;
        };
    }

    public float width(float scale) { return fixed ? width : width * scale; }
    public float height(float scale) { return fixed ? height : height * scale; }
    public double eyeHeight(float scale) { return fixed ? eyes : eyes * scale; }

    public Aabb box(Vec3 feet, float scale) {
        double half = width(scale) / 2.0F;
        return new Aabb(feet.x() - half, feet.y(), feet.z() - half,
                feet.x() + half, feet.y() + height(scale), feet.z() + half);
    }

    public Vec3 eyeBlockSample(Vec3 feet, float scale) {
        return new Vec3((int) Math.floor(feet.x()), feet.y() + eyeHeight(scale), (int) Math.floor(feet.z()));
    }
}
