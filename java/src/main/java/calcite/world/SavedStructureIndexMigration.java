package calcite.world;

// Saved structure index fixes from pinned Calcite datafix/{saved,chunk,chunk_flattening}.calx (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.NbtCodec.*;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.UnaryOperator;

/** Historical starts in detached saved structure indexes, not chunk or world writes. */
public final class SavedStructureIndexMigration {
    private record Rule(int version, UnaryOperator<Tag> fix) {}
    private record Templates(String piece, Map<String, String> names) {}
    private static final List<Rule> RULES = List.of(
            new Rule(1488, SavedStructureIndexMigration::igloo),
            new Rule(1492, SavedStructureIndexMigration::templates),
            new Rule(1920, SavedStructureIndexMigration::village),
            new Rule(2211, SavedStructureIndexMigration::references),
            new Rule(2701, SavedStructureIndexMigration::featureStart));
    private static final Map<String, Templates> TEMPLATES = Map.of(
            "EndCity", new Templates("ECP", Map.of("second_floor", "second_floor_1", "third_floor", "third_floor_1", "third_floor_c", "third_floor_2")),
            "Mansion", new Templates("WMP", Map.of("carpet_south", "carpet_south_1", "carpet_west", "carpet_west_1",
                    "indoors_door", "indoors_door_1", "indoors_wall", "indoors_wall_1")),
            "Igloo", new Templates("Iglu", Map.of("minecraft:igloo/igloo_bottom", "minecraft:igloo/bottom",
                    "minecraft:igloo/igloo_middle", "minecraft:igloo/middle", "minecraft:igloo/igloo_top", "minecraft:igloo/top")),
            "Ocean_Ruin", new Templates("ORP", oceanTemplates()));
    private static final Set<String> JIGSAW_PIECES = Set.of(
            "minecraft:jigsaw", "minecraft:nvi", "minecraft:pcp", "minecraft:bastionremnant", "minecraft:runtime");

    private SavedStructureIndexMigration() {}

    public static CompoundTag upgrade(CompoundTag root, int version, int to) {
        if (!(field(root, "data") instanceof CompoundTag data)
                || !(field(data, "Features") instanceof CompoundTag index)) return root;
        int floor = Math.max(1343, version);
        var fixed = new HashMap<String, Tag>();
        index.children().forEach((position, start) -> {
            Tag next = start;
            for (var rule : RULES)
                if (floor < rule.version && rule.version <= to) next = rule.fix.apply(next);
            fixed.put(position, next);
        });
        var features = new CompoundTag(fixed);
        if (features.equals(index)) return root;
        return with(root, "data", with(data, "Features", features));
    }

    private static Tag igloo(Tag start) {
        if (!(start instanceof CompoundTag compound)) return start;
        var children = ChunkSidecarNbt.elements(field(compound, "Children"));
        if (children == null) return start;
        boolean all = children.stream().allMatch(child -> string(field(child, "id")).equals("Iglu"));
        if (!all) {
            var kept = children.stream().filter(child -> !string(field(child, "id")).equals("Iglu")).toList();
            return with(compound, "Children", ChunkSidecarNbt.mixedList(kept));
        }
        var fields = new HashMap<>(compound.children());
        fields.put("id", new StringTag("Igloo"));
        fields.remove("Children");
        return new CompoundTag(fields);
    }

    private static Tag templates(Tag start) {
        if (!(start instanceof CompoundTag compound) || !compound.children().containsKey("Children")) return start;
        Tag original = field(compound, "Children");
        var children = ChunkSidecarNbt.elements(original);
        var previous = children;
        if (children == null) children = List.of();
        var rule = TEMPLATES.get(string(field(compound, "id")));
        if (rule != null) children = children.stream().map(child -> {
            if (!(child instanceof CompoundTag piece) || !string(field(piece, "id")).equals(rule.piece)) return child;
            String name = string(field(piece, "Template"));
            return with(piece, "Template", new StringTag(rule.names.getOrDefault(name, name)));
        }).toList();
        if (original instanceof ListTag && children.equals(previous)) return start;
        return with(compound, "Children", ChunkSidecarNbt.mixedList(children));
    }

    private static Map<String, String> oceanTemplates() {
        var names = new HashMap<String, String>();
        for (String kind : List.of("brick", "cracked", "mossy")) {
            for (int n : new int[]{1, 2, 3, 8}) {
                names.put("minecraft:ruin/big_ruin" + n + "_" + kind, "minecraft:underwater_ruin/big_" + kind + "_" + n);
                names.put("minecraft:ruin/big_" + kind + "_" + n, "minecraft:underwater_ruin/big_" + kind + "_" + n);
            }
            for (int n = 1; n < 9; n++) names.put("minecraft:ruin/ruin" + n + "_" + kind, "minecraft:underwater_ruin/" + kind + "_" + n);
        }
        for (int n = 4; n < 8; n++) {
            names.put("minecraft:ruin/big_ruin_warm" + n, "minecraft:underwater_ruin/big_warm_" + n);
            names.put("minecraft:ruin/big_warm_" + n, "minecraft:underwater_ruin/big_warm_" + n);
        }
        for (int n = 1; n < 9; n++) names.put("minecraft:ruin/ruin_warm" + n, "minecraft:underwater_ruin/warm_" + n);
        return Map.copyOf(names);
    }

    static Tag village(Tag start) {
        if (!(start instanceof CompoundTag compound)) return start;
        String id = string(field(compound, "id"));
        return Set.of("new_village", ":new_village", "minecraft:new_village").contains(id)
                ? with(compound, "id", new StringTag("minecraft:village")) : start;
    }

    static Tag references(Tag start) {
        if (!(start instanceof CompoundTag compound) || !compound.children().containsKey("references")) return start;
        Number value = ChunkSidecarNbt.number(field(compound, "references"));
        return with(compound, "references", new IntTag(Math.max(1, value == null ? 0 : value.intValue())));
    }

    static Tag featureStart(Tag start) {
        if (!(start instanceof CompoundTag compound) || !(field(compound, "Children") instanceof ListTag children)) return start;
        var previous = ChunkSidecarNbt.elements(children);
        var fixed = previous.stream().map(SavedStructureIndexMigration::featurePiece).toList();
        if (fixed.equals(previous)) return start;
        return with(compound, "Children", ChunkSidecarNbt.mixedList(fixed));
    }

    private static Tag featurePiece(Tag child) {
        if (!(child instanceof CompoundTag piece) || !JIGSAW_PIECES.contains(string(field(piece, "id")))
                || !(field(piece, "pool_element") instanceof CompoundTag pool)
                || !string(field(pool, "element_type")).equals("minecraft:feature_pool_element")) return child;
        Tag feature = field(pool, "feature");
        if (feature == null) return child;
        String replacement = featureId(feature);
        return replacement.isEmpty() ? child : with(piece, "pool_element", with(pool, "feature", new StringTag(replacement)));
    }

    private static String featureId(Tag feature) {
        String kind = string(field(feature, "type"));
        if (kind.isEmpty()) {
            kind = string(field(feature, "name"));
            if (kind.equals("minecraft:normal_tree")) kind = "minecraft:tree";
        }
        Tag config = field(feature, "config");
        Tag provider = field(config, "state_provider");
        String providerType = string(field(provider, "type"));
        String state = string(field(field(provider, "state"), "Name"));
        Tag entries = field(provider, "entries");
        Tag first = entries instanceof ListTag list && !list.elements().isEmpty() ? ChunkSidecarNbt.item(list, 0) : null;
        String firstState = string(field(field(first, "data"), "Name"));
        return switch (kind) {
            case "minecraft:random_patch" -> switch (providerType) {
                case "minecraft:simple_state_provider" -> switch (state) {
                    case "minecraft:sweet_berry_bush" -> "minecraft:patch_berry_bush";
                    case "minecraft:cactus" -> "minecraft:patch_cactus";
                    default -> "";
                };
                case "minecraft:weighted_state_provider" ->
                        firstState.equals("minecraft:grass") || firstState.equals("minecraft:fern") ? "minecraft:patch_taiga_grass" : "";
                default -> "";
            };
            case "minecraft:block_pile" -> switch (providerType) {
                case "minecraft:simple_state_provider", "minecraft:rotated_block_provider" -> switch (state) {
                    case "minecraft:hay_block" -> "minecraft:pile_hay";
                    case "minecraft:melon" -> "minecraft:pile_melon";
                    case "minecraft:snow" -> "minecraft:pile_snow";
                    default -> "";
                };
                case "minecraft:weighted_state_provider" -> switch (firstState) {
                    case "minecraft:packed_ice", "minecraft:blue_ice" -> "minecraft:pile_ice";
                    case "minecraft:jack_o_lantern", "minecraft:pumpkin" -> "minecraft:pile_pumpkin";
                    default -> "";
                };
                default -> "";
            };
            case "minecraft:flower" -> "minecraft:flower_plain";
            case "minecraft:tree" -> switch (string(field(field(config, "foliage_placer"), "type"))) {
                case "minecraft:acacia_foliage_placer" -> "minecraft:acacia";
                case "minecraft:blob_foliage_placer" ->
                        string(field(field(field(config, "leaves_provider"), "state"), "Name")).equals("minecraft:oak_leaves") ? "minecraft:oak" : "";
                case "minecraft:pine_foliage_placer" -> "minecraft:pine";
                case "minecraft:spruce_foliage_placer" -> "minecraft:spruce";
                default -> "";
            };
            default -> "";
        };
    }

    private static Tag field(Tag tag, String name) {
        return tag instanceof CompoundTag compound ? compound.children().get(name) : null;
    }

    private static String string(Tag tag) {
        return tag instanceof StringTag value ? value.value() : "";
    }

    private static CompoundTag with(CompoundTag compound, String field, Tag value) {
        var fields = new HashMap<>(compound.children());
        fields.put(field, value);
        return new CompoundTag(fields);
    }
}
