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
import calcite.wire.PlayBorderPackets;
import calcite.wire.PlayJoinPackets;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Objects;

/** One level's border. The owner calls tick only when its simulation runs. */
public final class PreparedWorldBorder {
    public static final double MAX_CENTER = 29_999_984.0;
    public static final double MAX_SIZE = 59_999_968.0;

    public record Settings(double x, double z, double damagePerBlock, double safeZone,
                           int warningBlocks, int warningTime, double size, long lerpTime, double target,
                           Boolean pvp, Boolean spawning, PlayJoinPackets.Difficulty difficulty) {
        public Settings(double x,double z,double damagePerBlock,double safeZone,int warningBlocks,int warningTime,
                        double size,long lerpTime,double target) {
            this(x,z,damagePerBlock,safeZone,warningBlocks,warningTime,size,lerpTime,target,null,null,null);
        }
        public Settings(double x,double z,double damagePerBlock,double safeZone,int warningBlocks,int warningTime,
                        double size,long lerpTime,double target,Boolean pvp,Boolean spawning) {
            this(x,z,damagePerBlock,safeZone,warningBlocks,warningTime,size,lerpTime,target,pvp,spawning,null);
        }
        public static Settings defaults() {
            return new Settings(0, 0, .2, 5, 5, 300, MAX_SIZE, 0, 0);
        }
    }

    private double x, z, damagePerBlock, safeZone;
    private int warningBlocks, warningTime;
    private final int absoluteMaxSize;
    @FunctionalInterface private interface Update { byte[] encode() throws IOException; }
    private final List<Update> updates = new ArrayList<>();
    private void queue(PlayBorderPackets.Update update) { updates.add(update::encode); }
    private PlayJoinPackets.Difficulty difficulty;
    private double size, previous, from, to, duration;
    private long progress;
    private boolean moving, dirty = true;
    private Boolean pvp, spawning;

    public PreparedWorldBorder(Settings settings, int absoluteMaxSize) {
        Objects.requireNonNull(settings);
        x = settings.x(); z = settings.z(); damagePerBlock = settings.damagePerBlock(); safeZone = settings.safeZone();
        warningBlocks = settings.warningBlocks(); warningTime = settings.warningTime();
        this.absoluteMaxSize = absoluteMaxSize;
        size = settings.size();
        pvp = settings.pvp(); spawning = settings.spawning(); difficulty = settings.difficulty();
        if (settings.lerpTime() > 0) lerp(size, settings.target(), settings.lerpTime());
    }

    public synchronized void lerp(double from, double to, long ticks) {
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

    /** Apply a size change and queue the client update for this dimension. */
    public synchronized boolean setSize(double diameter, long ticks) {
        if (!Double.isFinite(diameter) || diameter < 1 || diameter > MAX_SIZE || ticks < 0)
            throw new IllegalArgumentException("invalid border size or duration");
        if (size == diameter) return false;
        double current = size;
        if (ticks > 0) {
            lerp(current, diameter, ticks);
            queue(new PlayBorderPackets.LerpSize(current, diameter, ticks));
        } else {
            moving = false;
            size = diameter;
            dirty = true;
            queue(new PlayBorderPackets.Size(diameter));
        }
        return true;
    }

    /** Native owner setter (WorldChange.Size), unlike /worldborder's no-op
     * checks. In particular setting the current diameter cancels a lerp. */
    public synchronized void setNativeLocalSize(double diameter,int ticks){
        if(!Double.isFinite(diameter)||diameter<1||diameter>MAX_SIZE||ticks<0)throw new IllegalArgumentException("invalid border size or duration");
        double current=size;
        if(ticks>0){
            lerp(current,diameter,ticks);
            if(moving)queue(new PlayBorderPackets.LerpSize(current,diameter,ticks));else queue(new PlayBorderPackets.Size(target()));
        }else{
            moving=false;size=diameter;dirty=true;queue(new PlayBorderPackets.Size(diameter));
        }
    }
    public synchronized boolean setCenter(double x, double z) {
        if (!Double.isFinite(x) || !Double.isFinite(z) || Math.abs(x) > MAX_CENTER || Math.abs(z) > MAX_CENTER)
            throw new IllegalArgumentException("invalid border center");
        if (this.x == x && this.z == z) return false;
        this.x = x; this.z = z; dirty = true;
        queue(new PlayBorderPackets.Center(x, z));
        return true;
    }

    public synchronized boolean setWarning(boolean time, int value) {
        if (value < 0) throw new IllegalArgumentException("invalid border warning");
        if ((time ? warningTime : warningBlocks) == value) return false;
        if (time) { warningTime = value; queue(new PlayBorderPackets.WarningDelay(value)); }
        else { warningBlocks = value; queue(new PlayBorderPackets.WarningDistance(value)); }
        dirty = true;
        return true;
    }

    public synchronized boolean setDamage(boolean buffer, double value) {
        if (!Double.isFinite(value) || value < 0) throw new IllegalArgumentException("invalid border damage");
        if ((buffer ? safeZone : damagePerBlock) == value) return false;
        if (buffer) safeZone = value; else damagePerBlock = value;
        dirty = true;
        return true;
    }

    /** Drain only after an owner has accepted a change. Encoding precedes removal. */
    public synchronized List<byte[]> drainUpdates() throws IOException {
        var packets = new ArrayList<byte[]>(updates.size());
        for (var update : updates) packets.add(update.encode());
        updates.clear();
        return List.copyOf(packets);
    }

    private double calculate() {
        double done = (duration - (double) progress) / duration;
        return done < 1.0 ? from + done * (to - from) : to;
    }

    public synchronized void tick() {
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

    public synchronized boolean pvp(boolean fallback) { return pvp == null ? fallback : pvp; }
    public synchronized boolean spawning(boolean fallback) { return spawning == null ? fallback : spawning; }
    public synchronized void setPvp(boolean enabled) { pvp = enabled; dirty = true; }
    public synchronized void setSpawning(boolean enabled) { spawning = enabled; dirty = true; }

    synchronized void restoreDifficulty(PlayJoinPackets.Difficulty saved) { difficulty = saved; }
    public synchronized boolean hasDifficulty() { return difficulty != null; }
    public synchronized PlayJoinPackets.DifficultyChange difficulty(PlayJoinPackets.DifficultyChange global) {
        return difficulty == null ? global : new PlayJoinPackets.DifficultyChange(difficulty,global.locked());
    }
    public synchronized void setDifficulty(PlayJoinPackets.Difficulty wanted,boolean hardcore,boolean locked) {
        difficulty = hardcore ? PlayJoinPackets.Difficulty.HARD : Objects.requireNonNull(wanted);
        var result = new PlayJoinPackets.DifficultyChange(difficulty,locked);
        updates.add(()->PlayJoinPackets.writeDifficulty(result));
        dirty = true;
    }

    public synchronized boolean dirty() { return dirty; }
    public synchronized double size() { return size; }
    public synchronized long lerpTime() { return moving ? progress : 0; }
    public synchronized double target() { return moving ? to : size; }

    private double edge(double center, boolean greater) {
        double extent = moving ? previous + 0.0 * (size - previous) : size;
        double value = greater ? center + extent / 2 : center - extent / 2;
        return value < -absoluteMaxSize ? -absoluteMaxSize : Math.min(value, absoluteMaxSize);
    }

    /** Tick-start collision bounds, clipped to the absolute reach. */
    public synchronized BlockRaycast.Border bounds() {
        return new BlockRaycast.Border(edge(x, false), edge(z, false), edge(x, true), edge(z, true));
    }

    public synchronized double distance(double px, double pz) {
        var b = bounds();
        return Math.min(Math.min(px - b.west(), b.east() - px), Math.min(pz - b.north(), b.south() - pz));
    }

    /** Outside-border damage for a player's current box, using the safe zone around the edge. */
    public synchronized float damage(calcite.game.Aabb box, double px, double pz) {
        var b = bounds();
        double epsilon = (double) 1.0e-5F;
        boolean within = box.minX() >= b.west() && box.minZ() >= b.north()
                && box.maxX() - epsilon < b.east() && box.maxZ() - epsilon < b.south();
        double past = distance(px, pz) + safeZone;
        if (within || past >= 0 || damagePerBlock <= 0) return 0;
        return Math.max(1, (int) Math.floor(-past * damagePerBlock));
    }

    public synchronized Settings settings() {
        return new Settings(x, z, damagePerBlock, safeZone, warningBlocks, warningTime, size, lerpTime(), target(), pvp, spawning, difficulty);
    }

    public synchronized PlayLevelInfoPackets.Border packet() {
        return new PlayLevelInfoPackets.Border(x, z, size, target(), lerpTime(), absoluteMaxSize, warningBlocks, warningTime);
    }

    /** The data compound within world_border.dat. */
    public synchronized CompoundTag pack() {
        var fields = new LinkedHashMap<String, Tag>();
        fields.put("center_x", new DoubleTag(x)); fields.put("center_z", new DoubleTag(z));
        fields.put("damage_per_block", new DoubleTag(damagePerBlock)); fields.put("safe_zone", new DoubleTag(safeZone));
        fields.put("warning_blocks", new IntTag(warningBlocks)); fields.put("warning_time", new IntTag(warningTime));
        fields.put("size", new DoubleTag(size)); fields.put("lerp_time", new LongTag(lerpTime()));
        fields.put("lerp_target", new DoubleTag(target()));
        return new CompoundTag(fields);
    }

    public static CompoundTag pack(Settings settings) {
        return new PreparedWorldBorder(settings, (int) MAX_CENTER).pack();
    }
}
