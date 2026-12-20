package calcite.runtime;

import calcite.wire.NbtCodec.*;
import calcite.world.BlockPos;
import java.util.Map;
import java.util.Optional;
import java.util.Objects;

/** The player's saved respawn point, in the format used by Player's respawn data. */
public record PlayerBedSpawn(String dimension, BlockPos position, float yaw, float pitch, boolean forced) {
    public PlayerBedSpawn {
        Objects.requireNonNull(dimension);
        Objects.requireNonNull(position);
        if (!dimension.matches("[a-z0-9_.-]+:[a-z0-9_./-]+") || !Float.isFinite(yaw)
                || !Float.isFinite(pitch) || yaw < -180 || yaw > 180 || pitch < -90 || pitch > 90)
            throw new IllegalArgumentException("invalid player respawn point");
    }

    public CompoundTag save() {
        return new CompoundTag(Map.of("dimension", new StringTag(dimension),
                "pos", new IntArrayTag(new int[]{position.x(), position.y(), position.z()}),
                "yaw", new FloatTag(yaw), "pitch", new FloatTag(pitch), "forced", new ByteTag((byte)(forced ? 1 : 0))));
    }

    public static Optional<PlayerBedSpawn> read(Tag raw) {
        if (!(raw instanceof CompoundTag tag)) return Optional.empty();
        var fields = tag.children();
        if (!(fields.get("dimension") instanceof StringTag dimension)
                || !(fields.get("pos") instanceof IntArrayTag pos) || pos.value().length != 3)
            return Optional.empty();
        int[] p = pos.value();
        Number yaw = number(fields.get("yaw"));
        Number pitch = number(fields.get("pitch"));
        Number forced = number(fields.get("forced"));
        try {
            return Optional.of(new PlayerBedSpawn(dimension.value(), new BlockPos(p[0], p[1], p[2]),
                    yaw == null ? 0 : yaw.floatValue(), pitch == null ? 0 : pitch.floatValue(), forced != null && forced.intValue() != 0));
        } catch (IllegalArgumentException invalid) { return Optional.empty(); }
    }

    private static Number number(Tag tag) {
        if (tag == null) return null;
        return switch (tag) {
            case ByteTag n -> n.value();
            case ShortTag n -> n.value();
            case IntTag n -> n.value();
            case LongTag n -> n.value();
            case FloatTag n -> n.value();
            case DoubleTag n -> n.value();
            default -> null;
        };
    }
}
