package calcite.world;

// Port of pinned Calcite's map-data rules in datafix/saved.calx (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.IntArrayTag;
import calcite.wire.NbtCodec.ListTag;
import calcite.wire.NbtCodec.StringTag;
import calcite.wire.NbtCodec.Tag;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;

/** Current-target map-marker NBT migration, without opening or modifying any world files. */
public final class SavedMapMigration {
    private SavedMapMigration() {}

    public static CompoundTag upgrade(CompoundTag root, int from, int to) {
        return upgrade(root, from, to, label -> HistoricalTextLabels.upgrade(label, from, to, false));
    }

    public static CompoundTag upgrade(CompoundTag root, int version, UnaryOperator<Tag> label) {
        return upgrade(root, version, Integer.MAX_VALUE, label);
    }

    private static CompoundTag upgrade(CompoundTag root, int version, int to, UnaryOperator<Tag> label) {
        int from = Math.max(1343, version);
        if (from >= Math.min(to, 5125) || !(root.children().get("data") instanceof CompoundTag data)) return root;
        var fields = new LinkedHashMap<>(data.children());
        Number dimension = from < 2537 && to >= 2537 ? ChunkSidecarNbt.number(fields.get("dimension")) : null;
        if (dimension != null) {
            String name = switch (dimension.intValue()) {
                case -1 -> "minecraft:the_nether";
                case 1 -> "minecraft:the_end";
                default -> "minecraft:overworld";
            };
            fields.put("dimension", new StringTag(name));
        }
        if (from <= 3807 && to >= 3808 && compoundList(fields.get("banners")))
            fields.computeIfPresent("banners", (key, tag) -> map(tag, SavedMapMigration::bannerPosition));
        if (from < 3813 && to >= 3813) {
            fields.computeIfPresent("frames", (key, tag) -> map(tag, SavedMapMigration::frameFields));
            fields.computeIfPresent("banners", (key, tag) -> map(tag, SavedMapMigration::bannerFields));
        }
        if (to >= 4290 && compoundList(fields.get("banners"))) fields.computeIfPresent("banners", (key, tag) -> map(tag, banner -> {
            var marker = new LinkedHashMap<>(((CompoundTag)banner).children());
            marker.computeIfPresent("name", (name, text) -> label.apply(text));
            marker.computeIfPresent("Name", (name, text) -> label.apply(text));
            return new CompoundTag(marker);
        }));
        if (fields.equals(data.children())) return root;
        var save = new LinkedHashMap<>(root.children());
        save.put("data", new CompoundTag(fields));
        return new CompoundTag(save);
    }

    private static boolean compoundList(Tag tag) {
        return tag instanceof ListTag && ChunkSidecarNbt.elements(tag).stream().allMatch(CompoundTag.class::isInstance);
    }

    private static ListTag map(Tag tag, UnaryOperator<Tag> transform) {
        List<Tag> elements = ChunkSidecarNbt.elements(tag);
        return ChunkSidecarNbt.mixedList(elements == null ? List.of() : elements.stream().map(transform).toList());
    }

    private static Tag bannerPosition(Tag tag) {
        if (!(tag instanceof CompoundTag marker)) return tag;
        var fields = new LinkedHashMap<>(marker.children());
        fields.computeIfPresent("Pos", (key, value) -> position(value));
        return new CompoundTag(fields);
    }

    private static Tag frameFields(Tag tag) {
        if (!(tag instanceof CompoundTag marker)) return tag;
        var fields = new LinkedHashMap<>(marker.children());
        Tag pos = fields.remove("Pos");
        if (pos != null) fields.put("pos", position(pos));
        rename(fields, "Rotation", "rotation");
        rename(fields, "EntityId", "entity_id");
        return new CompoundTag(fields);
    }

    private static Tag bannerFields(Tag tag) {
        if (!(tag instanceof CompoundTag marker)) return tag;
        var fields = new LinkedHashMap<>(marker.children());
        rename(fields, "Pos", "pos");
        rename(fields, "Color", "color");
        rename(fields, "Name", "name");
        return new CompoundTag(fields);
    }

    private static void rename(Map<String, Tag> marker, String source, String target) {
        Tag value = marker.remove(source);
        if (value != null) marker.put(target, value);
    }

    private static Tag position(Tag tag) {
        if (!(tag instanceof CompoundTag pos)) return tag;
        Number x = ChunkSidecarNbt.number(pos.children().get("X"));
        Number y = ChunkSidecarNbt.number(pos.children().get("Y"));
        Number z = ChunkSidecarNbt.number(pos.children().get("Z"));
        return x == null || y == null || z == null ? tag : new IntArrayTag(new int[]{x.intValue(), y.intValue(), z.intValue()});
    }
}
