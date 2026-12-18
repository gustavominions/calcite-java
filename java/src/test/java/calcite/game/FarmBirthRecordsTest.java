package calcite.game;

import calcite.game.FarmBreeding.Animal;
import calcite.game.FarmBreeding.Birth;
import calcite.game.FarmBreeding.Kind;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.world.ChunkPos;
import calcite.world.EntityChunkData;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Random;
import java.util.stream.Collectors;

public final class FarmBirthRecordsTest {
    private static final Vec3 AT = new Vec3(-16.25, 64.5, 113);
    private static final List<String> VARIANTS = List.of("minecraft:temperate", "minecraft:warm", "minecraft:cold");
    private static final IntArrayTag OWNER = new IntArrayTag(new int[]{1, 2, 3, 4});

    public static void main(String[] args) throws IOException {
        try (var reference = FarmBirthRecordsTest.class.getResourceAsStream("/calcite/game/farm-birth-records-calcite.tsv")) {
            if (reference == null) throw new IOException("missing farm birth records fixture");
            var fixture = new String(reference.readAllBytes(), StandardCharsets.UTF_8).split("\n");
            equal(5, fixture.length);
            closeCycle(fixture[0]);
            for (int i = 1; i < fixture.length; i++) variants(fixture[i]);
            System.out.println("Farm birth records: 5 exact Calx rows and persisted parent/newborn continuation.");
        }
    }

    private static void closeCycle(String expected) throws IOException {
        var starting = roundTrip(List.of(adult("minecraft:cow", 592), adult("minecraft:cow", 581)));
        var parent = animal(21, AT, 0, starting.get(0));
        var childAt = new Vec3(AT.x() - 1, AT.y(), AT.z());
        var partner = animal(22, childAt, 1, starting.get(1));
        var goal = new FarmBreeding(1);
        List<Animal> nearest = List.of(partner);
        equal(true, goal.canStart(parent, nearest));
        var rng = new Random(5184);
        for (int tick = 1; tick < 30; tick++) equal(null, goal.tick(parent, nearest, 40, p -> {}, true, rng));
        var birth = goal.tick(parent, nearest, 40, p -> {}, true, rng);
        equal(3, birth.xp());
        var applied = FarmBirthRecords.apply(birth, starting.getFirst(), Optional.of(starting.getLast()),
                template("minecraft:cow"), VARIANTS);
        var stored = roundTrip(List.of(applied.parent(), applied.partner().orElseThrow(), applied.newborn()));
        equal(expected, clocks(stored.get(0)) + "\t" + clocks(stored.get(1)) + "\t" + clocks(stored.get(2))
                + "\t" + select(stored.get(2), "Pos", "Rotation"));
        equal(OWNER, stored.getFirst().children().get("LoveCause"));
        equal(OWNER, stored.get(1).children().get("LoveCause"));
        equal(new IntTag(5), stored.getFirst().children().get("ForcedAge"));
        equal(new IntTag(5), stored.get(1).children().get("ForcedAge"));
        equal(new FloatTag(8), stored.getLast().children().get("Health"));
        equal(false, stored.getLast().children().containsKey("LoveCause"));
        equal(new StringTag("minecraft:warm"), stored.getLast().children().get("variant"));

        var grown = AnimalGrowth.readFields(stored.getFirst()).orElseThrow();
        var newborn = AnimalGrowth.readFields(stored.getLast()).orElseThrow();
        grown.tick(true, AT, .9F, 1.4F, rng);
        newborn.tick(true, AT, .9F, 1.4F, rng);
        equal(5999, grown.saved().age());
        equal(-23999, newborn.saved().age());
        equal(true, newborn.baby());
    }

    private static void variants(String line) {
        var row = line.split("\t");
        int variant = Integer.parseInt(row[0]);
        var ordinary = FarmBirthRecords.apply(new Birth(2, Kind.PIG, AT, variant, 0, 6000),
                adult("minecraft:pig", 50), Optional.empty(), template("minecraft:pig"), VARIANTS);
        var mooshroom = FarmBirthRecords.apply(new Birth(2, Kind.MOOSHROOM, AT, variant, 0, 6000),
                adult("minecraft:mooshroom", 50), Optional.empty(),
                new CompoundTag(Map.of("id", new StringTag("minecraft:mooshroom"), "Type", new StringTag("red"))), List.of());
        equal(true, ordinary.partner().isEmpty());
        equal(false, mooshroom.newborn().children().containsKey("variant"));
        var namedVariant = ordinary.newborn().children().get("variant");
        String fields = "{Type:" + format(mooshroom.newborn().children().get("Type"));
        if (namedVariant != null) fields += ",variant:" + format(namedVariant);
        equal(row[1], fields + "}");
    }

    private static Animal animal(int id, Vec3 feet, int variant, CompoundTag stored) {
        return new Animal(id, Kind.COW, feet, .85F,
                new Aabb(feet.x() - .45, feet.y(), feet.z() - .45, feet.x() + .45, feet.y() + 1.4, feet.z() + .45),
                1, true, AnimalGrowth.readFields(stored).orElseThrow().saved().inLove() > 0, false, variant);
    }

    private static CompoundTag adult(String type, int love) {
        return new CompoundTag(Map.of("id", new StringTag(type), "Age", new IntTag(0), "ForcedAge", new IntTag(5),
                "InLove", new IntTag(love), "LoveCause", OWNER));
    }

    private static CompoundTag template(String type) {
        return new CompoundTag(Map.of("id", new StringTag(type), "Health", new FloatTag(8),
                "variant", new StringTag("minecraft:cold"), "Rotation", new ListTag(5, List.of(new FloatTag(24), new FloatTag(14)))));
    }

    private static List<CompoundTag> roundTrip(List<CompoundTag> records) throws IOException {
        var at = new ChunkPos(-2, 7);
        byte[] bytes = NbtCodec.writeNamed(new Named("", EntityChunkData.writeCurrent(at, records)));
        var read = EntityChunkData.readCurrent(at, (CompoundTag) NbtCodec.readNamed(bytes, NbtCodec.DEFAULT_LIMITS).tag());
        equal(List.of(), read.diagnostics());
        return read.entities();
    }

    private static String clocks(CompoundTag row) { return select(row, "Age", "InLove"); }

    private static String select(CompoundTag row, String... fields) {
        var rendered = new ArrayList<String>();
        for (String key : fields) rendered.add(key + ":" + format(row.children().get(key)));
        return "{" + String.join(",", rendered) + "}";
    }

    private static String format(Tag tag) {
        return switch (tag) {
            case IntTag n -> Integer.toString(n.value());
            case FloatTag n -> n.value() + "f";
            case DoubleTag n -> n.value() + "d";
            case StringTag name -> "\"" + name.value() + "\"";
            case ListTag list -> list.elements().stream().map(FarmBirthRecordsTest::format).collect(Collectors.joining(",", "[", "]"));
            default -> throw new AssertionError("unexpected " + tag);
        };
    }

    private static void equal(Object expected, Object actual) {
        if (!Objects.equals(expected, actual)) throw new AssertionError("expected " + expected + ", got " + actual);
    }
}
