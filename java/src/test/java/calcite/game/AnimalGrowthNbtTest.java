package calcite.game;

import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.world.ChunkPos;
import calcite.world.EntityChunkData;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;

public final class AnimalGrowthNbtTest {
    private static final ChunkPos SECTION = new ChunkPos(-1, 7);
    private static final Vec3 FEET = new Vec3(-2, 64, 113);

    public static void main(String[] args) throws IOException {
        var records = roundTrip(List.of(
                new CompoundTag(Map.of("id", new StringTag("minecraft:sniffer"), "Age", new DoubleTag(-.25),
                        "AgeLocked", new FloatTag(-.25F), "ForcedAge", new LongTag(4294967306L),
                        "PersistenceRequired", new ByteTag((byte) 1), "InLove", new FloatTag(13.75F),
                        "LoveCause", new IntArrayTag(new int[]{1, -2, 3, -4, 5}), "NoAI", new ByteTag((byte) 1))),
                new CompoundTag(Map.of("id", new StringTag("minecraft:cow"), "Age", new StringTag("unused"),
                        "AgeLocked", new IntTag(256), "PersistenceRequired", new IntTag(256),
                        "LoveCause", new StringTag("unused"))),
                new CompoundTag(Map.of("id", new StringTag("minecraft:armor_stand")))));
        var sniffer = AnimalGrowth.readFields(records.get(0)).orElseThrow();
        var cow = AnimalGrowth.readFields(records.get(1)).orElseThrow();
        equal(true, AnimalGrowth.readFields(records.get(2)).isEmpty());
        var lockFields = saved(records.get(0), sniffer);
        var defaultFields = saved(records.get(1), cow);
        try (var expected = AnimalGrowthNbtTest.class.getResourceAsStream("/calcite/game/animal-growth-nbt-calcite.txt")) {
            if (expected == null) throw new IOException("missing pinned animal NBT fixture");
            equal(new String(expected.readAllBytes(), StandardCharsets.UTF_8),
                    fields(lockFields) + "\n" + fields(defaultFields) + "\n");
        }
        equal(new ByteTag((byte) 1), lockFields.children().get("NoAI"));

        var restored = AnimalGrowth.readFields(roundTrip(List.of(lockFields)).getFirst()).orElseThrow();
        var random = new Random(148);
        equal(false, restored.tick(true, FEET, 1.9F, 1.75F, random).becameAdult());
        equal(-1, restored.saved().age());
        equal(0, restored.saved().inLove());
        equal(AnimalGrowth.Lock.UNLOCKED, restored.useGoldenDandelion(true, false));
        equal(-48000, restored.saved().age());
        equal(true, restored.saved().persistent());
        equal(40, restored.lockParticleTicks());
        var interrupted = AnimalGrowth.readFields(roundTrip(List.of(saved(lockFields, restored))).getFirst()).orElseThrow();
        equal(0, interrupted.lockParticleTicks());
        interrupted.tick(true, FEET, 1.9F, 1.75F, random);
        equal(-47999, interrupted.saved().age());

        UUID player = new UUID(15, 28);
        equal(AnimalGrowth.Feeding.STARTED_LOVE, cow.feed(true, true, true, player));
        for (int i = 0; i < 10; i++) cow.tick(true, FEET, .9F, 1.4F, random);
        var adult = AnimalGrowth.readFields(roundTrip(List.of(saved(defaultFields, cow))).getFirst()).orElseThrow();
        equal(590, adult.saved().inLove());
        equal(player, adult.saved().loveCause());
        adult.finishBreeding();
        var coolingDown = AnimalGrowth.readFields(roundTrip(List.of(saved(defaultFields, adult))).getFirst()).orElseThrow();
        coolingDown.tick(true, FEET, .9F, 1.4F, random);
        equal(5999, coolingDown.saved().age());
        equal(0, coolingDown.saved().inLove());
        System.out.println("Animal growth NBT: two exact Calx rows and entity-section restart continuation.");
    }

    private static CompoundTag saved(CompoundTag original, AnimalGrowth animal) {
        var fields = new LinkedHashMap<>(original.children());
        animal.saveFields(fields);
        return new CompoundTag(fields);
    }

    private static String fields(CompoundTag record) {
        var fields = new TreeMap<>(record.children());
        fields.remove("id");
        fields.remove("NoAI");
        return fields.entrySet().stream().map(field -> field.getKey() + ":" + switch (field.getValue()) {
            case ByteTag value -> value.value() + "b";
            case IntTag value -> Integer.toString(value.value());
            case IntArrayTag value -> "[I;" + Arrays.toString(value.value()).replace(" ", "").substring(1);
            default -> throw new AssertionError("noncanonical field " + field);
        }).collect(Collectors.joining(",", "{", "}"));
    }

    private static List<CompoundTag> roundTrip(List<CompoundTag> records) throws IOException {
        byte[] bytes = NbtCodec.writeNamed(new Named("", EntityChunkData.writeCurrent(SECTION, records)));
        var section = (CompoundTag) NbtCodec.readNamed(bytes, NbtCodec.DEFAULT_LIMITS).tag();
        var result = EntityChunkData.readCurrent(SECTION, section);
        equal(EntityChunkData.Placement.RIGHT, result.placement());
        equal(List.of(), result.diagnostics());
        return result.entities();
    }

    private static void equal(Object expected, Object actual) {
        if (!Objects.equals(expected, actual)) throw new AssertionError("expected " + expected + ", got " + actual);
    }
}
