package calcite.world;

// Typed slice of pinned Calcite storage/filefix.calx and datafix/fixes.calx (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.NbtCodec.*;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

/** Plans extraction of a plain embedded player, without item or entity migrations. */
final class EmbeddedPlayerFileFix {
    static final String NIL_PATH = "players/data/00000000-0000-0000-0000-000000000000.dat";
    private static final int LAYOUT = 4772;

    private EmbeddedPlayerFileFix() {}

    record Plan(IntArrayTag uuid, Optional<CompoundTag> nilFile) {}

    static Plan plan(Tag embedded) {
        if (!(embedded instanceof CompoundTag player)) throw outside();
        var fields = player.children();
        int version = -1;
        if (fields.containsKey("DataVersion")) {
            if (!(fields.get("DataVersion") instanceof IntTag savedVersion)
                    || savedVersion.value() < 99 || savedVersion.value() > LAYOUT) throw outside();
            version = savedVersion.value();
        }
        for (var field : fields.entrySet())
            if (!EmbeddedPlayerRespawn.field(field.getKey()) && !supported(field.getKey(), field.getValue()))
                throw outside();
        var respawn = EmbeddedPlayerRespawn.plan(fields, version);

        if (fields.containsKey("UUIDMost") || fields.containsKey("UUIDLeast")) {
            if (version >= 2514 || fields.containsKey("UUID")
                    || !(fields.get("UUIDMost") instanceof LongTag most) || most.value() == 0
                    || !(fields.get("UUIDLeast") instanceof LongTag least) || least.value() == 0) throw outside();
            return new Plan(LegacyLevelUuids.integers(most.value(), least.value()), Optional.empty());
        }
        if (fields.get("UUID") instanceof IntArrayTag uuid) return new Plan(uuid, Optional.empty());

        if (fields.keySet().stream().allMatch(key -> key.equals("DataVersion") || key.equals("id") || key.equals("equipment")))
            throw outside();
        var state = new HashMap<>(fields);
        respawn.ifPresent(point -> EmbeddedPlayerRespawn.replace(state, point));
        if (version < 4303 && state.remove("FallDistance") instanceof FloatTag distance)
            state.put("fall_distance", new DoubleTag(distance.value()));
        if (version < 4312) state.put("equipment", new CompoundTag(Map.of()));
        state.put("DataVersion", new IntTag(LAYOUT));
        return new Plan(new IntArrayTag(new int[4]), Optional.of(new CompoundTag(state)));
    }

    private static boolean supported(String name, Tag tag) {
        return switch (name) {
            case "DataVersion", "foodLevel", "XpLevel", "XpTotal" -> tag instanceof IntTag;
            case "UUID" -> tag instanceof IntArrayTag uuid && uuid.value().length == 4;
            case "UUIDMost", "UUIDLeast" -> tag instanceof LongTag;
            case "id" -> tag instanceof StringTag id && id.value().equals("minecraft:player");
            case "Health", "foodSaturationLevel", "XpP", "FallDistance" ->
                    tag instanceof FloatTag number && Float.isFinite(number.value());
            case "fall_distance" -> tag instanceof DoubleTag number && Double.isFinite(number.value());
            case "equipment" -> tag instanceof CompoundTag slots && slots.children().isEmpty();
            default -> false;
        };
    }

    private static UnsupportedOperationException outside() {
        return new UnsupportedOperationException("outside the typed embedded player filefix slice");
    }
}
