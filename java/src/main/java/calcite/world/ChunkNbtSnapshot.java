package calcite.world;

// Detached read/write ordering port from pinned Calcite storage.chunk (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec.*;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.regex.Pattern;

/**
 * Model of the original detached SerializableChunkData read/write boundary, not the
 * production world's preservation and version-conversion path.
 */
final class ChunkNbtSnapshot {
    private static final String FULL = "minecraft:full", EMPTY = "minecraft:empty";
    private static final Set<String> STATUSES = Set.of(EMPTY, "minecraft:structure_starts", "minecraft:structure_references",
            "minecraft:noise_biomes", "minecraft:biomes", "minecraft:terrain", "minecraft:features",
            "minecraft:initialize_light", "minecraft:light", "minecraft:spawn", FULL);
    private static final Set<String> FLUIDS = Set.of(EMPTY, "minecraft:water", "minecraft:lava");
    private static final Set<String> BEACON_EFFECTS = Set.of("speed", "haste", "resistance", "jump_boost", "strength", "regeneration");
    private static final List<String> HEIGHTMAPS = List.of("WORLD_SURFACE_WG", "WORLD_SURFACE", "OCEAN_FLOOR_WG",
            "OCEAN_FLOOR", "MOTION_BLOCKING", "MOTION_BLOCKING_NO_LEAVES");
    private static final Pattern NAMESPACE = Pattern.compile("[a-z0-9_.-]+"), PATH = Pattern.compile("[a-z0-9/_.-]*");

    private ChunkNbtSnapshot() {}

    static final class Problem extends RuntimeException {
        private static final long serialVersionUID = 1L;
        private final String type;
        Problem(String type, String message) { super(message); this.type = type; }
        String type() { return type; }
    }

    static CompoundTag normalize(CompoundTag input, int min, int sectionCount, Consumer<String> log) {
        Map<String,Tag> fields = input.children();
        if (!(fields.get("status") instanceof StringTag given)) return null;
        var pos = new ChunkPos(nbtInt(fields.get("xPos")), nbtInt(fields.get("zPos")));
        String status;
        try { status = registered(given, "chunk_status", STATUSES::contains); }
        catch (IllegalArgumentException error) { log.accept(fieldError("status", given, error.getMessage())); status = EMPTY; }

        var upgrade = upgrade(fields.get("UpgradeData"), sectionCount, log);
        var blending = optional(fields.get("blending_data"), "blending_data", log, ChunkNbtSnapshot::blending);
        var retrogen = retrogen(fields.get("retrogen"), log);
        var block = ticks(fields.get("block_ticks"), "block_ticks", false, null, pos, log);
        var fluid = ticks(fields.get("fluid_ticks"), "fluid_ticks", true, null, pos, log);
        var sections = new ArrayList<Section>();
        for (CompoundTag section : compounds(fields.get("sections"))) sections.add(section(section, min, sectionCount, pos, log));
        var provider = provider(fields, min, sectionCount, pos, log);
        var output = new HashMap<String,Tag>();
        output.put("DataVersion", new IntTag(MinecraftProtocol.DATA_VERSION));
        output.put("xPos", new IntTag(pos.x()));
        output.put("yPos", new IntTag(min));
        output.put("zPos", new IntTag(pos.z()));
        output.put("LastUpdate", new LongTag(nbtLong(fields.get("LastUpdate"))));
        output.put("InhabitedTime", new LongTag(nbtLong(fields.get("InhabitedTime"))));
        output.put("status", new StringTag(status));
        if (provider != null) output.put("calcite:provider_biomes", provider);
        if (blending != null) output.put("blending_data", blending);
        if (retrogen != null) output.put("retrogen", retrogen);
        if (upgrade != null) output.put("UpgradeData", upgrade);

        var serialized = new ArrayList<Tag>();
        for (Section read : sections) {
            if (read.delayed != null) throw read.delayed;
            if (read.tag != null) serialized.add(read.tag);
        }
        output.put("sections", ChunkSidecarNbt.mixedList(serialized));
        if (nbtByte(fields.get("isLightOn")) != 0) output.put("isLightOn", new ByteTag((byte) 1));
        var blockEntities = compounds(fields.get("block_entities")).stream().<Tag>map(ChunkNbtSnapshot::blockEntity).toList();
        output.put("block_entities", ChunkSidecarNbt.mixedList(blockEntities));
        if (!status.equals(FULL)) output.put("entities", ChunkSidecarNbt.mixedList(new ArrayList<>(compounds(fields.get("entities")))));
        output.put("block_ticks", block);
        output.put("fluid_ticks", fluid);
        output.put("PostProcessing", offsets(fields.get("PostProcessing")));
        var heights = new HashMap<String,Tag>();
        if (fields.get("Heightmaps") instanceof CompoundTag maps) {
            for (String name : HEIGHTMAPS) {
                if (maps.children().get(name) instanceof LongArrayTag stored) heights.put(name, stored);
            }
        }
        output.put("Heightmaps", new CompoundTag(heights));
        output.put("structures", fields.get("structures") instanceof CompoundTag structures ? structures : new CompoundTag(Map.of()));
        return new CompoundTag(output);
    }

    private record Section(CompoundTag tag, Problem delayed) {}

    private static Section section(CompoundTag raw, int min, int count, ChunkPos pos, Consumer<String> log) {
        var in = raw.children();
        byte y = nbtByte(in.get("Y"));
        Problem pending = null;
        var boxed = new HashMap<String, Tag>();
        if (y >= min && y < min + count) {
            String point = "[" + pos.x() + ", " + y + ", " + pos.z() + "]";
            var blocks = ChunkNbtPalettes.parse(in.get("block_states"), RuntimePalette.Kind.BLOCK_STATES, point, log);
            var biomes = ChunkNbtPalettes.parse(in.get("biomes"), RuntimePalette.Kind.BIOMES, point, log);
            var noise = in.get("noise_biomes") instanceof CompoundTag n
                    ? ChunkNbtPalettes.parse(n, RuntimePalette.Kind.NOISE_BIOMES, point, log) : null;
            if (blocks.delayed() != null) throw blocks.delayed();
            boxed.put("block_states", blocks.tag());
            pending = biomes.delayed();
            if (pending == null) boxed.put("biomes", biomes.tag());
            if (noise != null) {
                if (pending == null) pending = noise.delayed();
                if (noise.tag() != null) boxed.put("noise_biomes", noise.tag());
            }
        }
        copyLight(in, boxed, "BlockLight");
        copyLight(in, boxed, "SkyLight");
        if (boxed.isEmpty()) return new Section(null, pending);
        boxed.put("Y", new ByteTag(y));
        return new Section(new CompoundTag(boxed), pending);
    }

    private static void copyLight(Map<String,Tag> input, Map<String,Tag> output, String field) {
        if (!(input.get(field) instanceof ByteArrayTag light)) return;
        int length = light.value().length;
        if (length != 2048) throw new Problem("IllegalArgumentException", "DataLayer should be 2048 bytes not: " + length);
        output.put(field, light);
    }

    private static List<CompoundTag> compounds(Tag value) {
        if (!(value instanceof ListTag list)) return List.of();
        var output = new ArrayList<CompoundTag>();
        for (int i = 0; i < list.elements().size(); i++) {
            if (ChunkSidecarNbt.item(list, i) instanceof CompoundTag compound) output.add(compound);
        }
        return output;
    }

    private static ListTag offsets(Tag tag) {
        var out = new ArrayList<Tag>();
        if (tag instanceof ListTag list) {
            for (int i = 0; i < list.elements().size(); i++) {
                var value = ChunkSidecarNbt.item(list, i);
                var values = new ArrayList<Tag>();
                if (value instanceof ListTag inner) for (int j = 0; j < inner.elements().size(); j++)
                    values.add(new ShortTag(nbtShort(ChunkSidecarNbt.item(inner,j))));
                out.add(ChunkSidecarNbt.mixedList(values));
            }
        }
        return ChunkSidecarNbt.mixedList(out);
    }

    // Also used for the stock FULL owner's detached, partial tick-row repair.
    static ListTag ticks(Tag input, String key, boolean fluid, String fallback, ChunkPos where, Consumer<String> log) {
        if (input == null) return ChunkSidecarNbt.mixedList(List.of());
        var output = new ArrayList<Tag>();
        var errors = new ArrayDeque<String>();
        var entries = ChunkSidecarNbt.elements(input);
        if (entries == null) errors.add("Not a list: " + ChunkSidecarNbt.render(input,false));
        else for (Tag entry : entries) {
            if (!(entry instanceof CompoundTag tick)) {
                errors.addFirst("Not a map: " + ChunkSidecarNbt.render(entry,false));
                continue;
            }
            var problems = new ArrayDeque<String>();
            String name = null;
            Tag id = tick.children().get("i");
            if (id == null) problems.addFirst(missing("i", tick));
            else try {
                name = fluid ? registered(id, "fluid", FLUIDS::contains) : registered(id, "block",
                        n -> VanillaWorldRegistries.v26_4_1().definedBlock(n) != null);
            } catch (IllegalArgumentException ex) {
                if (fallback == null) problems.addFirst(ex.getMessage());
                else name = fallback;
            }
            int x = intField(tick,"x",problems), y = intField(tick,"y",problems), z = intField(tick,"z",problems);
            int t = intField(tick,"t",problems), p = Math.clamp(intField(tick,"p",problems), -3, 3);
            if (!problems.isEmpty()) errors.addFirst(String.join("; ", problems));
            else if (where == null || (x >> 4 == where.x() && z >> 4 == where.z())) {
                var fields = new HashMap<String,Tag>();
                fields.put("i", new StringTag(name));
                fields.put("x", new IntTag(x));
                fields.put("y", new IntTag(y));
                fields.put("z", new IntTag(z));
                fields.put("t", new IntTag(t));
                fields.put("p", new IntTag(p));
                output.add(new CompoundTag(fields));
            }
        }
        if (!errors.isEmpty()) log.accept(fieldError(key, input, String.join("; ", errors)));
        return ChunkSidecarNbt.mixedList(output);
    }

    private static CompoundTag upgrade(Tag input, int count, Consumer<String> log) {
        if (!(input instanceof CompoundTag c)) return null;
        var fields = c.children();
        var indices = new HashMap<String,Tag>();
        boolean hasIndex = false;
        if (fields.get("Indices") instanceof CompoundTag supplied) for (int i = 0; i < count; i++) {
            String key = Integer.toString(i);
            if (supplied.children().get(key) instanceof IntArrayTag v) {
                hasIndex = true;
                if (v.value().length > 0) indices.put(key,v);
            }
        }
        byte sides = (byte) nbtInt(fields.get("Sides"));
        var block = ticks(fields.get("neighbor_block_ticks"), "neighbor_block_ticks", false, "minecraft:air", null, log);
        var fluid = ticks(fields.get("neighbor_fluid_ticks"), "neighbor_fluid_ticks", true, EMPTY, null, log);
        if (!hasIndex && sides == 0) return null;
        var out = new HashMap<String,Tag>();
        if (!indices.isEmpty()) out.put("Indices", new CompoundTag(indices));
        out.put("Sides", new ByteTag(sides));
        if (!block.elements().isEmpty()) out.put("neighbor_block_ticks",block);
        if (!fluid.elements().isEmpty()) out.put("neighbor_fluid_ticks",fluid);
        return new CompoundTag(out);
    }

    private interface Decoder { CompoundTag read(Tag input); }

    private static CompoundTag optional(Tag tag, String key, Consumer<String> log, Decoder decode) {
        if (tag == null) return null;
        try { return decode.read(tag); }
        catch (IllegalArgumentException error) { log.accept(fieldError(key, tag, error.getMessage())); return null; }
    }

    private static CompoundTag blending(Tag tag) {
        if (!(tag instanceof CompoundTag c)) throw new IllegalArgumentException("Not a map: " + ChunkSidecarNbt.render(tag,false));
        var errors = new ArrayDeque<String>();
        int min = intField(c,"min_section",errors), max = intField(c,"max_section",errors);
        if (!errors.isEmpty()) throw new IllegalArgumentException(String.join("; ",errors));
        var out = new HashMap<String, Tag>();
        out.put("min_section",new IntTag(min));
        out.put("max_section",new IntTag(max));
        var elements = ChunkSidecarNbt.elements(c.children().get("heights"));
        var heights = new ArrayList<Tag>();
        if (elements != null) {
            for (Tag item : elements) {
                Number number = ChunkSidecarNbt.number(item);
                if (number == null) return new CompoundTag(out);
                heights.add(new FloatTag(number.floatValue() + 0.0f));
            }
            if (heights.size() != 16) throw new IllegalArgumentException("heights has to be of length 16");
            out.put("heights",ChunkSidecarNbt.mixedList(heights));
        }
        return new CompoundTag(out);
    }

    static CompoundTag savedRetrogen(CompoundTag input) {
        return retrogen(input, message -> System.getLogger("calcite.world.retrogen")
                .log(System.Logger.Level.WARNING, message));
    }

    private static CompoundTag retrogen(Tag input, Consumer<String> log) {
        if (input == null) return null;
        if (!(input instanceof CompoundTag tag)) {
            log.accept(fieldError("retrogen", input, "Not a map: " + ChunkSidecarNbt.render(input,false)));
            return null;
        }
        var fields = tag.children();
        var errors = new ArrayDeque<String>();
        String status = null;
        var target = fields.get("target_status");
        if (target == null) errors.addFirst(missing("target_status",tag));
        else try { status = nonemptyStatus(target); }
        catch (IllegalArgumentException e) { errors.addFirst(e.getMessage()); }

        Tag givenRerun = fields.get("statuses_to_rerun");
        var supplied = ChunkSidecarNbt.elements(givenRerun);
        var rerun = new ArrayList<Tag>();
        if (givenRerun == null) errors.addFirst(missing("statuses_to_rerun",tag));
        else if (supplied == null) errors.addFirst("Not a list: " + ChunkSidecarNbt.render(givenRerun,false));
        else for (var element : supplied) {
            try { rerun.add(new StringTag(nonemptyStatus(element))); }
            catch (IllegalArgumentException e) { errors.addFirst(e.getMessage()); }
        }

        boolean belowZero = false;
        if (fields.containsKey("has_below_zero_retrogen")) {
            var number = ChunkSidecarNbt.number(fields.get("has_below_zero_retrogen"));
            if (number == null) errors.addFirst("Not a number");
            else belowZero = number.doubleValue() != 0.0;
        }
        if (!errors.isEmpty()) log.accept(fieldError("retrogen", tag, String.join("; ",errors)));
        if (status == null || supplied == null) return null;
        var out = new HashMap<String,Tag>();
        out.put("target_status",new StringTag(status));
        out.put("statuses_to_rerun",ChunkSidecarNbt.mixedList(rerun));
        if (belowZero) out.put("has_below_zero_retrogen", new ByteTag((byte)1));
        long[] bedrock = longs(fields.get("missing_bedrock"));
        if (bedrock != null) {
            int length = bedrock.length;
            while (length > 0 && bedrock[length-1] == 0) length--;
            if (length != 0) out.put("missing_bedrock",new LongArrayTag(Arrays.copyOf(bedrock,length)));
        }
        return new CompoundTag(out);
    }

    private static String nonemptyStatus(Tag input) {
        String status = registered(input,"chunk_status", STATUSES::contains);
        if (status.equals(EMPTY)) throw new IllegalArgumentException("target_status cannot be empty");
        return status;
    }

    /** Shared native loaded field semantics for the four stock metadata codecs. */
    static CompoundTag loadedStockMetadata(CompoundTag input){
        if(!(input.children().get("id") instanceof StringTag id))return input;
        return switch(id.value()){
            case "minecraft:crafter","minecraft:end_gateway","minecraft:beacon","minecraft:vault" -> blockEntity(input);
            default -> input;
        };
    }

    private static CompoundTag blockEntity(CompoundTag input) {
        if (!(input.children().get("id") instanceof StringTag id)) return input;
        var out = new HashMap<String,Tag>();
        input.children().forEach(out::put);
        switch (id.value()) {
            case "minecraft:beacon" -> {
                if (out.containsKey("Levels")) out.put("Levels", new IntTag(0));
                for (String field : List.of("primary_effect", "secondary_effect")) {
                    if (!out.containsKey(field)) continue;
                    String name = out.get(field) instanceof StringTag raw ? raw.value() : "";
                    String bare = name.startsWith("minecraft:") ? name.substring(10) : name;
                    if (BEACON_EFFECTS.contains(bare)) out.put(field, new StringTag("minecraft:" + bare));
                    else out.remove(field);
                }
            }
            case "minecraft:vault" -> {
                if (!(out.get("server_data") instanceof CompoundTag c) || !c.children().containsKey("total_ejections_needed")) return input;
                var server = new HashMap<String,Tag>();
                c.children().forEach(server::put);
                server.remove("total_ejections_needed");
                out.put("server_data", new CompoundTag(server));
            }
            case "minecraft:crafter" -> {
                if (!(out.get("disabled_slots") instanceof IntArrayTag list)) return input;
                boolean[] filled = new boolean[256], disabled = new boolean[9];
                for (CompoundTag item : compounds(out.get("Items"))) {
                    var slot = item.children().get("Slot");
                    Number number = slot == null ? 0 : ChunkSidecarNbt.number(slot);
                    if (number != null) filled[number.intValue() & 255] = true;
                }
                for (int index : list.value()) if (index >= 0 && index < disabled.length && !filled[index]) disabled[index] = true;
                var values = new int[9];
                int size = 0;
                for (int slot = 0; slot < 9; slot++) if (disabled[slot]) values[size++] = slot;
                out.put("disabled_slots", new IntArrayTag(Arrays.copyOf(values, size)));
            }
            case "minecraft:end_gateway" -> {
                if (!out.containsKey("exit_portal")) return input;
                int[] coords = ChunkSidecarNbt.fixedInts(out.remove("exit_portal"), 3).numbers();
                if (coords != null && coords[0] >= -30_000_000 && coords[0] < 30_000_000
                        && coords[1] >= -20_000_000 && coords[1] < 20_000_000
                        && coords[2] >= -30_000_000 && coords[2] < 30_000_000) out.put("exit_portal",new IntArrayTag(coords));
            }
            default -> { return input; }
        }
        return new CompoundTag(out);
    }

    /** Server-only preserved quart-provider palette; stock vanilla has no equivalent tag. */
    private static ListTag provider(Map<String,Tag> fields, int min, int count, ChunkPos pos, Consumer<String> log) {
        if (!(fields.get("calcite:provider_biomes") instanceof ListTag list)
                || list.elements().size() != count || nbtInt(fields.get("yPos")) != min) return null;
        var out = new ArrayList<Tag>();
        for (int i = 0; i < count; i++) {
            if (!(ChunkSidecarNbt.item(list,i) instanceof CompoundTag container)) return null;
            try {
                var read = ChunkNbtPalettes.parse(container, RuntimePalette.Kind.NOISE_BIOMES,
                        "[" + pos.x() + ", " + (min+i) + ", " + pos.z() + "]",log);
                if (read.delayed() != null) return null;
                out.add(read.tag());
            } catch (Problem rejected) { return null; }
        }
        return ChunkSidecarNbt.mixedList(out);
    }

    static long[] longs(Tag tag) {
        if (tag instanceof LongArrayTag stored) return stored.value();
        var values = ChunkSidecarNbt.elements(tag);
        if (values == null) return null;
        var out = new long[values.size()];
        for (int i = 0; i < out.length; i++) {
            var value = ChunkSidecarNbt.number(values.get(i));
            if (value == null) return null;
            out[i] = value.longValue();
        }
        return out;
    }

    private static int intField(CompoundTag fields, String key, ArrayDeque<String> errors) {
        Tag value = fields.children().get(key);
        if (value == null) { errors.addFirst(missing(key, fields)); return 0; }
        var number = ChunkSidecarNbt.number(value);
        if (number == null) { errors.addFirst("Not a number"); return 0; }
        return number.intValue();
    }

    static String missing(String key, CompoundTag fields) {
        return "No key " + key + " in MapLike[" + ChunkSidecarNbt.render(fields,false) + "]";
    }

    private static String fieldError(String key, Tag tag, String reason) {
        return "Failed to read field (" + key + "=" + ChunkSidecarNbt.render(tag,true) + "): " + reason;
    }

    static String registered(Tag input, String name, Predicate<String> known) {
        if (!(input instanceof StringTag text)) throw new IllegalArgumentException("Not a string");
        String raw = text.value();
        int colon = raw.indexOf(':');
        String namespace = colon <= 0 ? "minecraft" : raw.substring(0,colon);
        String path = colon < 0 ? raw : raw.substring(colon+1);
        String id = namespace + ":" + path;
        String invalid = null;
        if (namespace.equals("..") || !NAMESPACE.matcher(namespace).matches())
            invalid = "Non [a-z0-9_.-] character in namespace of identifier: " + id;
        else if (!PATH.matcher(path).matches())
            invalid = "Non [a-z0-9/._-] character in path of location: " + id;
        if (invalid != null) throw new IllegalArgumentException("Not a valid resource location: " + raw + " " + escape(invalid));
        if (!known.test(id)) throw new IllegalArgumentException(
                "Unknown registry key in ResourceKey[minecraft:root / minecraft:" + name + "]: " + id);
        return id;
    }

    private static String escape(String value) {
        var out = new StringBuilder();
        String hex = "0123456789ABCDEF";
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '\r' -> out.append("\\r");
                case '\n' -> out.append("\\n");
                case '\b' -> out.append("\\b");
                case '\t' -> out.append("\\t");
                case '\f' -> out.append("\\f");
                case '\\' -> out.append("\\\\");
                case '"' -> out.append("\\\"");
                default -> {
                    if (c < 32 || c > 127) {
                        out.append("\\u");
                        for (int j = 12; j >= 0; j -= 4) out.append(hex.charAt((c >> j) & 15));
                    } else out.append(c);
                }
            }
        }
        return out.toString();
    }

    private static boolean floating(Tag tag) { return tag instanceof FloatTag || tag instanceof DoubleTag; }
    private static int nbtInt(Tag tag) {
        var n = ChunkSidecarNbt.number(tag);
        return n == null ? 0 : floating(tag) ? (int) Math.floor(n.doubleValue()) : n.intValue();
    }
    private static long nbtLong(Tag tag) {return ChunkSidecarNbt.longValue(tag,0L);}
    static byte nbtByte(Tag tag) {
        int value = nbtInt(tag);
        return (byte) (floating(tag) ? Math.clamp(value,Byte.MIN_VALUE,Byte.MAX_VALUE) : value);
    }
    static short nbtShort(Tag tag) {
        int value = nbtInt(tag);
        return (short) (floating(tag) ? Math.clamp(value,Short.MIN_VALUE,Short.MAX_VALUE) : value);
    }
}
