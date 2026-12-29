package calcite.pack;

import calcite.data.JsonReader;
import calcite.data.JsonReader.NumberToken;
import calcite.wire.NbtCodec.*;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Read-only view of worldgen definitions supplied by the selected packs. */
public final class ServerWorldgenBindings {
    private final ServerDataPacks packs;

    public ServerWorldgenBindings(ServerDataPacks packs) { this.packs = java.util.Objects.requireNonNull(packs); }

    /** A pack definition, if present. Stock definitions remain with the stock asset owner. */
    public Optional<Map<?, ?>> definition(String registry, String id) {
        String key = OrdinaryRegistryCodec.identifier(id);
        int colon = key.indexOf(':');
        String group = registry.startsWith("worldgen/") ? registry : "worldgen/" + registry;
        var bytes = packs.resource(key.substring(0, colon), group + "/" + key.substring(colon + 1) + ".json");
        if (bytes.isEmpty()) return Optional.empty();
        Object parsed = JsonReader.parseDocument(new String(bytes.orElseThrow(), StandardCharsets.UTF_8));
        if (!(parsed instanceof Map<?, ?> fields)) throw new IllegalArgumentException("invalid " + group + " " + key);
        return Optional.of(fields);
    }

    /** Bind selected block tags against the caller's exact declared block type order.
     * The supplied stock layer is the original nested declarations, so pack replaces,
     * optional references and filters still go through the ordinary pack/tag owners. */
    public calcite.registry.RegistryTags.Binding bindBlockTags(
            PackResourceStacks.Pack<byte[]> stock,List<PackResourceStacks.Id> blockIds) {
        return packs.tags("block",List.of(stock)).tags().bind(blockIds,false);
    }

    /** Bind only the existing stock fluid IDs through the same selected tag layers. */
    public calcite.registry.RegistryTags.Binding bindFluidTags(
            PackResourceStacks.Pack<byte[]> stock,List<PackResourceStacks.Id> fluidIds) {
        return packs.tags("fluid",List.of(stock)).tags().bind(fluidIds,false);
    }

    /** The fields used by Calcite's level metadata, when explicitly supplied. */
    public record NoiseShape(Optional<Integer> seaLevel, Optional<Integer> minY, Optional<Integer> height,
                             Optional<Boolean> legacyRandomSource) {}

    public Optional<NoiseShape> noiseShape(String id) {
        return definition("noise_settings", id).map(fields -> {
            Map<?, ?> shape = fields.get("noise") instanceof Map<?, ?> noise ? noise : Map.of();
            return new NoiseShape(integer(fields.get("sea_level")), integer(shape.get("min_y")),
                    integer(shape.get("height")), fields.get("legacy_random_source") instanceof Boolean b
                    ? Optional.of(b) : Optional.empty());
        });
    }

    /** Dimensions written by a custom world preset, as in WorldGenSettings.of_preset. */
    public Optional<CompoundTag> worldPreset(String id) {
        return definition("world_preset", id).map(fields -> {
            if (!(fields.get("dimensions") instanceof Map<?, ?> dimensions))
                throw new IllegalArgumentException("world preset has no dimensions: " + id);
            var out = new LinkedHashMap<String, Tag>();
            dimensions.forEach((name, value) -> out.put(OrdinaryRegistryCodec.identifier((String)name), jsonTag(value)));
            return new CompoundTag(out);
        });
    }

    private static Optional<Integer> integer(Object value) {
        if (!(value instanceof NumberToken n)) return Optional.empty();
        try { return Optional.of(new BigDecimal(n.text()).intValueExact()); }
        catch (ArithmeticException | NumberFormatException invalid) { return Optional.empty(); }
    }

    // Tag.from_json chooses the smallest exact numeric representation.
    static Tag jsonTag(Object value) {
        if (value instanceof String s) return new StringTag(s);
        if (value instanceof Boolean b) return new ByteTag((byte)(b ? 1 : 0));
        if (value instanceof NumberToken n) {
            var d = new BigDecimal(n.text());
            try {
                long l = d.longValueExact();
                if (l >= Byte.MIN_VALUE && l <= Byte.MAX_VALUE) return new ByteTag((byte)l);
                if (l >= Short.MIN_VALUE && l <= Short.MAX_VALUE) return new ShortTag((short)l);
                if (l >= Integer.MIN_VALUE && l <= Integer.MAX_VALUE) return new IntTag((int)l);
                return new LongTag(l);
            } catch (ArithmeticException fractional) {
                double v = d.doubleValue();
                float f = (float)v;
                if (!Double.isFinite(v)) throw new IllegalArgumentException("nonfinite worldgen number");
                return (double)f == v ? new FloatTag(f) : new DoubleTag(v);
            }
        }
        if (value instanceof Map<?, ?> fields) {
            var out = new LinkedHashMap<String, Tag>();
            fields.forEach((key, child) -> out.put((String)key, jsonTag(child)));
            return new CompoundTag(out);
        }
        if (value instanceof List<?> list) {
            var items = new ArrayList<Tag>();
            for (Object child : list) items.add(jsonTag(child));
            if (items.isEmpty()) return new ListTag(0, List.of());
            int type = items.getFirst().type();
            if (items.stream().allMatch(t -> t.type() == type)) return new ListTag(type, items);
            var wrapped = new ArrayList<Tag>();
            for (Tag t : items) wrapped.add(t instanceof CompoundTag c && !c.children().containsKey("")
                    ? t : new CompoundTag(Map.of("", t)));
            return new ListTag(10, wrapped);
        }
        throw new IllegalArgumentException("unsupported worldgen value");
    }
}
