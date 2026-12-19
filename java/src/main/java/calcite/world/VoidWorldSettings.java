package calcite.world;

import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.ByteTag;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.IntTag;
import calcite.wire.NbtCodec.ListTag;
import calcite.wire.NbtCodec.LongTag;
import calcite.wire.NbtCodec.Named;
import calcite.wire.NbtCodec.StringTag;
import calcite.wire.NbtCodec.Tag;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPOutputStream;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardOpenOption.WRITE;
import static java.util.Map.entry;

final class VoidWorldSettings {
    private static final String OVERWORLD = "minecraft:overworld", NETHER = "minecraft:the_nether", END = "minecraft:the_end";
    private static final ByteTag OFF = new ByteTag((byte)0), ON = new ByteTag((byte)1);

    private VoidWorldSettings() {}

    static boolean matches(CompoundTag data, long seed) {
        return settings(seed).children().get("data").equals(data);
    }

    static void writeNew(Path world, long seed) throws IOException {
        var root = world.toAbsolutePath().normalize();
        for (var component = root; component != null; component = component.getParent()) requireDirectory(component);
        if (!Files.notExists(root.resolve("level.dat"), NOFOLLOW_LINKS)
                || !Files.notExists(root.resolve("level.dat_old"), NOFOLLOW_LINKS))
            throw new IOException("world already has level metadata");
        var dir = makeDirectory(makeDirectory(root.resolve("data")).resolve("minecraft"));
        var path = dir.resolve("world_gen_settings.dat");
        byte[] nbt = NbtCodec.writeNamed(new Named("", settings(seed)));
        var staged = Files.createTempFile(dir, "world-gen-", ".pending");
        try {
            try (var out = new GZIPOutputStream(Files.newOutputStream(staged, WRITE, NOFOLLOW_LINKS))) {
                out.write(nbt);
            }
            try (var channel = FileChannel.open(staged, WRITE, NOFOLLOW_LINKS)) {
                channel.force(true);
            }
            // publish complete bytes without ever replacing an existing save.
            Files.createLink(path, staged);
        } finally {
            Files.deleteIfExists(staged);
        }
    }

    private static Path makeDirectory(Path dir) throws IOException {
        try { Files.createDirectory(dir); }
        catch (FileAlreadyExistsException exists) { requireDirectory(dir); }
        return dir;
    }

    private static void requireDirectory(Path path) throws IOException {
        if (!Files.isDirectory(path, NOFOLLOW_LINKS)) throw new IOException("expected a real directory: " + path);
    }

    private static CompoundTag settings(long seed) {
        var air = compound(entry("height", new IntTag(1)), entry("block", name("minecraft:air")));
        var voidSettings = compound(
                entry("structure_overrides", new ListTag(0, List.of())), entry("layers", new ListTag(10, List.of(air))),
                entry("lakes", OFF), entry("features", ON), entry("biome", name("minecraft:the_void")));
        var flat = compound(entry("type", name("minecraft:flat")), entry("settings", voidSettings));
        var nether = noise("minecraft:nether", compound(entry("type", name("minecraft:multi_noise")),
                entry("preset", name("minecraft:nether"))));
        var end = noise("minecraft:end", compound(entry("type", name(END))));
        var dimensions = compound(entry(OVERWORLD, stem(OVERWORLD, flat)), entry(NETHER, stem(NETHER, nether)),
                entry(END, stem(END, end)));
        var data = compound(entry("seed", new LongTag(seed)), entry("generate_structures", OFF),
                entry("bonus_chest", OFF), entry("dimensions", dimensions));
        return compound(entry("data", data), entry("DataVersion", new IntTag(MinecraftProtocol.DATA_VERSION)));
    }

    private static CompoundTag stem(String type, CompoundTag generator) {
        return compound(entry("type", name(type)), entry("generator", generator));
    }

    private static CompoundTag noise(String settings, CompoundTag source) {
        return compound(entry("type", name("minecraft:noise")), entry("settings", name(settings)), entry("biome_source", source));
    }

    private static StringTag name(String value) { return new StringTag(value); }

    // the original saved-data codec iterates Java hash buckets.
    @SafeVarargs
    private static CompoundTag compound(Map.Entry<String, Tag>... entries) {
        var fields = new HashMap<String, Tag>();
        for (var field : entries) fields.put(field.getKey(), field.getValue());
        return new CompoundTag(fields);
    }
}
