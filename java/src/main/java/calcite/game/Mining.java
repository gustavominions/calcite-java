package calcite.game;

import java.io.DataInputStream;
import java.io.IOException;
import java.util.BitSet;
import java.util.List;
import java.util.OptionalInt;
import java.util.function.IntPredicate;

/** Mining speed, block hardness, and reach checks from Calcite's world/digging.calx. */
public final class Mining {
    private Mining() {}

    public record Rule(IntPredicate matchesBlock, Float speed, Boolean correctForDrops) {}
    public record Tool(List<Rule> rules, float speed, int damagePerBlock, boolean creativeDestruction) {
        public Tool { rules = List.copyOf(rules); }
    }

    public interface Attributes {
        double efficiency();
        double breakSpeed();
        double submergedSpeed();
        default void ensureSubmergedSpeed() {}
    }

    public static final class Blocks {
        private final float[] hardness;
        private final BitSet correctRequired;

        private Blocks(float[] hardness, BitSet correctRequired) {
            this.hardness = hardness;
            this.correctRequired = correctRequired;
        }

        public int count() { return hardness.length; }
        public float hardness(int block) { return block >= 0 && block < hardness.length ? hardness[block] : 0; }
        public boolean needsTool(int block) { return block >= 0 && correctRequired.get(block); }
        public boolean correctTool(int block, Tool tool) { return !needsTool(block) || correctForDrops(tool, block); }

        public static Blocks builtin() throws IOException {
            try (var resource = Mining.class.getResourceAsStream("/calcite/game/mining-26.4.1.bin")) {
                if (resource == null) throw new IOException("missing upstream mining facts");
                try (var in = new DataInputStream(resource)) {
                    if (in.readInt() != 0x43474D32) throw new IOException("bad mining facts identifier");
                    int size = in.readInt();
                    if (size < 1 || size > 1_000_000) throw new IOException("invalid block count");
                    var hardness = new float[size];
                    for (int i = 0; i < size; i++) hardness[i] = in.readFloat();
                    var required = new BitSet(size);
                    int n = in.readInt();
                    if (n < 0 || n > size) throw new IOException("invalid tool-required block count");
                    for (int i = 0; i < n; i++) {
                        int id = in.readInt();
                        if (id < 0 || id >= size || required.get(id)) throw new IOException("invalid tool-required ID");
                        required.set(id);
                    }
                    if (in.read() != -1) throw new IOException("trailing mining facts");
                    return new Blocks(hardness, required);
                }
            }
        }

        public float progress(Tool tool, int block, Attributes attrs, boolean wet, boolean grounded,
                              int boost, int fatigue, Float customHardness) {
            float hard = customHardness == null ? hardness(block) : customHardness;
            if (hard == -1) return 0;
            float divisor = correctTool(block, tool) ? 30 : 100;
            return playerSpeed(tool, block, attrs, wet, grounded, boost, fatigue) / hard / divisor;
        }
    }

    public static float speed(Tool tool, int block) {
        if (tool == null) return 1;
        for (Rule r : tool.rules()) if (r.speed() != null && r.matchesBlock().test(block)) return r.speed();
        return tool.speed();
    }

    public static boolean correctForDrops(Tool tool, int block) {
        if (tool == null) return false;
        for (Rule r : tool.rules()) if (r.correctForDrops() != null && r.matchesBlock().test(block)) return r.correctForDrops();
        return false;
    }

    public static boolean canDestroy(Tool tool, boolean instantBuild) {
        return tool == null || tool.creativeDestruction() || !instantBuild;
    }

    public static OptionalInt damagePerBlock(Tool tool) {
        return tool == null ? OptionalInt.empty() : OptionalInt.of(tool.damagePerBlock());
    }

    public static float playerSpeed(Tool tool, int block, Attributes attrs, boolean wet, boolean grounded, int boost, int fatigue) {
        float speed = speed(tool, block);
        if (speed > 1) speed += (float) attrs.efficiency();
        if (boost >= 0) speed *= 1 + (boost + 1) * .2F;
        if (fatigue >= 0) speed *= (float) Math.pow(.3, fatigue + 1);
        speed *= (float) attrs.breakSpeed();
        if (wet) {
            attrs.ensureSubmergedSpeed();
            speed *= (float) attrs.submergedSpeed();
        }
        if (!grounded) speed /= 5;
        return speed;
    }

    public static boolean blockInReach(BlockPos block, Vec3 feet, PlayerPose pose, float scale, double range, double buffer) {
        var b = new Aabb(block.x(), block.y(), block.z(), block.x() + 1, block.y() + 1, block.z() + 1);
        return boxInReach(b, feet, pose, scale, range, buffer);
    }

    public static boolean boxInReach(Aabb box, Vec3 feet, PlayerPose pose, float scale, double range, double buffer) {
        double limit = range + buffer, eye = feet.y() + pose.eyeHeight(scale);
        double dx = axisDistance(box.minX(), box.maxX(), feet.x()), dy = axisDistance(box.minY(), box.maxY(), eye),
                dz = axisDistance(box.minZ(), box.maxZ(), feet.z());
        return dx * dx + dy * dy + dz * dz < limit * limit;
    }

    private static double axisDistance(double lo, double hi, double v) { return Math.max(Math.max(lo - v, v - hi), 0); }
}
