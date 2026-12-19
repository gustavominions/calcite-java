package calcite.world;

// Typed respawn stages from pinned Calcite datafix/fixes.calx (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.NbtCodec.*;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** The 4314 inline point and 4548 angle changes for ordinary stock player respawns. */
final class EmbeddedPlayerRespawn {
    private static final Set<String> INLINE = Set.of("SpawnX", "SpawnY", "SpawnZ", "SpawnAngle",
            "SpawnDimension", "SpawnForced");
    private static final Set<String> EARLIER = Set.of("pos", "angle", "dimension", "forced");
    private static final Set<String> CURRENT = Set.of("pos", "yaw", "pitch", "dimension", "forced");
    private static final Set<String> DIMENSIONS = Set.of("minecraft:overworld", "minecraft:the_nether", "minecraft:the_end");

    private EmbeddedPlayerRespawn() {}

    static boolean field(String name) {
        return name.equals("respawn") || INLINE.contains(name);
    }

    static Optional<CompoundTag> plan(Map<String, Tag> player, int from) {
        boolean inline = player.keySet().stream().anyMatch(INLINE::contains);
        Tag nested = player.get("respawn");
        if (!inline && nested == null) return Optional.empty();

        Map<String, Tag> point;
        if (inline) {
            if (from >= 4314 || nested != null || !(player.get("SpawnX") instanceof IntTag x)
                    || !(player.get("SpawnY") instanceof IntTag y) || !(player.get("SpawnZ") instanceof IntTag z))
                throw outside();
            point = new HashMap<>();
            point.put("pos", new IntArrayTag(new int[]{x.value(), y.value(), z.value()}));
            transfer(player, point, "SpawnAngle", "angle");
            transfer(player, point, "SpawnDimension", "dimension");
            transfer(player, point, "SpawnForced", "forced");
        } else {
            if (from < 4314 || !(nested instanceof CompoundTag compound)) throw outside();
            point = new HashMap<>(compound.children());
        }
        if (!(point.get("pos") instanceof IntArrayTag pos) || pos.value().length != 3) throw outside();
        if (point.containsKey("forced") && !(point.get("forced") instanceof ByteTag forced
                && (forced.value() == 0 || forced.value() == 1))) throw outside();
        if (point.containsKey("dimension") && !(point.get("dimension") instanceof StringTag dimension
                && DIMENSIONS.contains(dimension.value()))) throw outside();

        if (from < 4548) {
            if (!EARLIER.containsAll(point.keySet())) throw outside();
            Tag angle = point.remove("angle");
            if (angle != null && !finiteFloat(angle)) throw outside();
            point.putIfAbsent("dimension", new StringTag("minecraft:overworld"));
            point.put("yaw", angle == null ? new FloatTag(0) : angle);
            point.put("pitch", new FloatTag(0));
        } else if (!CURRENT.containsAll(point.keySet()) || !point.containsKey("dimension")
                || !finiteFloat(point.get("yaw")) || !finiteFloat(point.get("pitch"))) throw outside();
        return Optional.of(new CompoundTag(point));
    }

    static void replace(Map<String, Tag> player, CompoundTag packed) {
        INLINE.forEach(player::remove);
        player.put("respawn", packed);
    }

    private static void transfer(Map<String, Tag> from, Map<String, Tag> to, String old, String name) {
        if (from.containsKey(old)) to.put(name, from.get(old));
    }

    private static boolean finiteFloat(Tag tag) {
        return tag instanceof FloatTag number && Float.isFinite(number.value());
    }

    private static UnsupportedOperationException outside() {
        return new UnsupportedOperationException("outside the typed embedded player respawn slice");
    }
}
