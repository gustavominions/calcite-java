package calcite.world;

// Moving border state from pinned Calcite world/border.calx (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.game.BlockRaycast;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.DoubleTag;
import calcite.wire.NbtCodec.IntTag;
import calcite.wire.NbtCodec.LongTag;
import calcite.wire.NbtCodec.Tag;
import calcite.wire.PlayLevelInfoPackets;
import java.util.LinkedHashMap;
import java.util.Objects;

/** One level's border. The owner calls tick only when its simulation runs. */
public final class PreparedWorldBorder {
    public static final double MAX_CENTER = 29_999_984.0;
    public static final double MAX_SIZE = 59_999_968.0;

    public record Settings(double x, double z, double damagePerBlock, double safeZone,
                           int warningBlocks, int warningTime, double size, long lerpTime, double target) {
        public static Settings defaults() {
            return new Settings(0, 0, .2, 5, 5, 300, MAX_SIZE, 0, 0);
        }
    }

    private final double x, z, damagePerBlock, safeZone;
    private final int warningBlocks, warningTime, absoluteMaxSize;
    private double size, previous, from, to, duration;
    private long progress;
    private boolean moving, dirty = true;

    public PreparedWorldBorder(Settings settings, int absoluteMaxSize) {
        Objects.requireNonNull(settings);
        x = settings.x(); z = settings.z(); damagePerBlock = settings.damagePerBlock(); safeZone = settings.safeZone();
        warningBlocks = settings.warningBlocks(); warningTime = settings.warningTime();
        this.absoluteMaxSize = absoluteMaxSize;
        size = settings.size();
        if (settings.lerpTime() > 0) lerp(size, settings.target(), settings.lerpTime());
    }

    public void lerp(double from, double to, long ticks) {
        dirty = true;
        if (from == to) {
            moving = false;
            size = to;
            return;
        }
        moving = true;
        this.from = from; this.to = to;
        duration = (double) ticks; progress = ticks;
        size = calculate();
        previous = size;
    }

    private double calculate() {
        double done = (duration - (double) progress) / duration;
        return done < 1.0 ? from + done * (to - from) : to;
    }

    public void tick() {
        if (!moving) return;
        progress--;
        previous = size;
        size = calculate();
        dirty = true;
        if (progress <= 0) {
            moving = false;
            size = to;
        }
    }

    public boolean dirty() { return dirty; }
    public double size() { return size; }
    public long lerpTime() { return moving ? progress : 0; }
    public double target() { return moving ? to : size; }

    private double edge(double center, boolean greater) {
        double extent = moving ? previous + 0.0 * (size - previous) : size;
        double value = greater ? center + extent / 2 : center - extent / 2;
        return value < -absoluteMaxSize ? -absoluteMaxSize : Math.min(value, absoluteMaxSize);
    }

    /** Tick-start collision bounds, clipped to the absolute reach. */
    public BlockRaycast.Border bounds() {
        return new BlockRaycast.Border(edge(x, false), edge(z, false), edge(x, true), edge(z, true));
    }

    public double distance(double px, double pz) {
        var b = bounds();
        return Math.min(Math.min(px - b.west(), b.east() - px), Math.min(pz - b.north(), b.south() - pz));
    }

    public Settings settings() {
        return new Settings(x, z, damagePerBlock, safeZone, warningBlocks, warningTime, size, lerpTime(), target());
    }

    public PlayLevelInfoPackets.Border packet() {
        return new PlayLevelInfoPackets.Border(x, z, size, target(), lerpTime(), absoluteMaxSize, warningBlocks, warningTime);
    }

    /** The data compound within world_border.dat. */
    public CompoundTag pack() {
        var fields = new LinkedHashMap<String, Tag>();
        fields.put("center_x", new DoubleTag(x)); fields.put("center_z", new DoubleTag(z));
        fields.put("damage_per_block", new DoubleTag(damagePerBlock)); fields.put("safe_zone", new DoubleTag(safeZone));
        fields.put("warning_blocks", new IntTag(warningBlocks)); fields.put("warning_time", new IntTag(warningTime));
        fields.put("size", new DoubleTag(size)); fields.put("lerp_time", new LongTag(lerpTime()));
        fields.put("lerp_target", new DoubleTag(target()));
        return new CompoundTag(fields);
    }
}
