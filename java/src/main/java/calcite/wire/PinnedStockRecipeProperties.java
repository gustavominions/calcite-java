package calcite.wire;

import calcite.world.StockItemData;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static calcite.wire.PlayRecipeBookPackets.*;
import static calcite.wire.StockRecipeUpdate.*;

/** Explicit local stock property inputs, resolved with the authenticated 26.4.1 item tags. */
public final class PinnedStockRecipeProperties {
    private static final int ROW_COUNT = 438;
    private static final int MAX_BYTES = 64 * 1024;
    private static final String ROWS_HASH = "39ab6603bf8c67e3bca66596974f15b0c207add581f7c2c77097285dbf4f0a40";
    private static final String WIRE_HASH = "ca57d10a2469361bd85f7176d2bfcae1bdc949be8b04f34545fd561243ba0c48";
    private static final Set<String> ITEM_TAGS = Set.of(
            "minecraft:leaves", "minecraft:logs_that_burn", "minecraft:netherite_tool_materials",
            "minecraft:smelts_to_glass", "minecraft:trim_materials", "minecraft:trimmable_armor");

    private final List<PlayRecipePackets.ItemSet> itemSets;
    private final byte[] wire;

    private PinnedStockRecipeProperties(List<PlayRecipePackets.ItemSet> itemSets, byte[] wire) {
        this.itemSets = itemSets;
        this.wire = wire;
    }

    public static PinnedStockRecipeProperties load(Path local, PinnedVanillaRegistrySnapshot registry) throws IOException {
        try (var in = Files.newInputStream(local)) { return load(in, registry); }
    }

    public static PinnedStockRecipeProperties load(InputStream source, PinnedVanillaRegistrySnapshot registry)
            throws IOException {
        byte[] bytes = source.readNBytes(MAX_BYTES + 1);
        if (bytes.length > MAX_BYTES) throw new ProtocolException("stock recipe properties export exceeds 64 KiB");
        if (!ROWS_HASH.equals(PinnedVanillaRegistrySnapshot.sha256(bytes)))
            throw new ProtocolException("stock recipe properties export SHA-256 mismatch");
        if (registry == null || !registry.verifiedExport())
            throw new ProtocolException("stock recipe properties require the verified registry export");

        var rows = new ArrayList<Row>(ROW_COUNT);
        String previous = "";
        for (String line : new String(bytes, StandardCharsets.US_ASCII).lines().toList()) {
            String[] fields = line.split("\t", -1);
            if (fields.length < 3) throw new ProtocolException("invalid stock recipe property row");
            String key = stockName(fields[0]);
            if (previous.compareTo(key) >= 0) throw new ProtocolException("unordered stock recipe property row");
            previous = key;
            rows.add(row(fields));
        }
        if (rows.size() != ROW_COUNT) throw new ProtocolException("incorrect stock recipe property row count");

        var sets = propertySets(rows, itemTags(registry));
        var out = new PacketWriter();
        PlayRecipePackets.writeItemSets(out, sets);
        byte[] wire = out.toByteArray();
        if (!WIRE_HASH.equals(PinnedVanillaRegistrySnapshot.sha256(wire)))
            throw new ProtocolException("stock recipe property wire SHA-256 mismatch");
        return new PinnedStockRecipeProperties(sets, wire);
    }

    public List<PlayRecipePackets.ItemSet> itemSets() { return itemSets; }
    /** The count-prefixed property sets only, excluding the packet ID and all stonecutter entries. */
    public byte[] wire() { return wire.clone(); }

    private static Map<String, List<Integer>> itemTags(PinnedVanillaRegistrySnapshot registry) throws ProtocolException {
        var tags = new HashMap<String, List<Integer>>();
        for (var group : ConfigurationPackets.readTags(registry.tagPacket())) {
            if (!"minecraft:item".equals(group.registry())) continue;
            for (var tag : group.tags()) {
                if (ITEM_TAGS.contains(tag.name()) && !tag.ids().isEmpty()) tags.put(tag.name(), tag.ids());
            }
        }
        if (!tags.keySet().equals(ITEM_TAGS)) throw new ProtocolException("stock recipe ingredient tags are incomplete");
        return tags;
    }

    private static Row row(String[] fields) throws ProtocolException {
        return switch (fields[1]) {
            case "smelting" -> cooking(fields, Heat.SMELTING);
            case "blasting" -> cooking(fields, Heat.BLASTING);
            case "smoking" -> cooking(fields, Heat.SMOKING);
            case "campfire_cooking" -> cooking(fields, Heat.CAMPFIRE);
            case "smithing_trim", "smithing_transform" -> {
                width(fields, 5);
                yield new Smithing(ingredient(fields[2]), optional(fields[3]), optional(fields[4]));
            }
            case "brewing" -> {
                width(fields, 4);
                yield new Brewing(ingredient(fields[2]), ingredient(fields[3]));
            }
            default -> throw new ProtocolException("unknown stock recipe property kind");
        };
    }

    private static Cooking cooking(String[] fields, Heat heat) throws ProtocolException {
        width(fields, 3);
        return new Cooking(heat, ingredient(fields[2]));
    }

    private static void width(String[] fields, int expected) throws ProtocolException {
        if (fields.length != expected) throw new ProtocolException("invalid stock recipe property row width");
    }

    private static Optional<Ingredient> optional(String field) throws ProtocolException {
        return field.equals("-") ? Optional.empty() : Optional.of(ingredient(field));
    }

    private static Ingredient ingredient(String field) throws ProtocolException {
        if (field.startsWith("#")) return new NamedTag(stockName(field.substring(1)));
        var ids = new ArrayList<Integer>();
        try {
            for (String name : field.split(",", -1)) ids.add(StockItemData.id(stockName(name)));
        } catch (IllegalArgumentException unknown) {
            throw new ProtocolException("unknown stock recipe ingredient", unknown);
        }
        return new Items(ids);
    }

    private static String stockName(String name) throws ProtocolException {
        if (!name.startsWith("minecraft:") || name.length() == 10 || !name.equals(ConfigurationPackets.id(name)))
            throw new ProtocolException("invalid stock recipe property name");
        return name;
    }
}
