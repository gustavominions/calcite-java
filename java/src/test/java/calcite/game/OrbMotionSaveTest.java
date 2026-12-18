package calcite.game;

import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.world.ChunkPos;
import calcite.world.EntityChunkData;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class OrbMotionSaveTest {
    private static final StringTag ID = new StringTag("minecraft:experience_orb");
    private static final ExperienceOrb.World OPEN = area -> List.of();

    public static void main(String[] args) throws IOException {
        try (var stream = OrbMotionSaveTest.class.getResourceAsStream("/calcite/game/orb-motion-save-calcite.tsv")) {
            if (stream == null) throw new IOException("missing saved motion fixture");
            var rows = new String(stream.readAllBytes(), StandardCharsets.UTF_8).split("\n");
            equal(5, rows.length);
            var entity = new CompoundTag(Map.of("id", ID, "Age", new IntTag(35), "Value", new ShortTag((short) 3),
                    "Pos", new ListTag(10, List.of(anonymous(new DoubleTag(-16.25)), anonymous(new StringTag("skip")),
                            anonymous(new IntTag(65)), anonymous(new FloatTag(113.25F)), anonymous(new IntTag(8)))),
                    "Motion", new ListTag(6, List.of(new DoubleTag(.15), new DoubleTag(-.04), new DoubleTag(.005)))));
            var orb = reopen(entity);
            equal(rows[0], observe("saved", orb));
            equal(true, orb.syncRequired());
            orb.tick(OPEN, 50, List.of(), List.of());
            equal(rows[1], observe("step1", orb));
            var saved = new LinkedHashMap<>(entity.children());
            orb.saveMotionFields(saved);
            orb.saveTickFields(saved);
            equal(6, ((ListTag) saved.get("Pos")).elementType());
            equal(6, ((ListTag) saved.get("Motion")).elementType());

            orb = reopen(new CompoundTag(saved));
            equal(36, orb.age());
            orb.tick(OPEN, 51, List.of(), List.of());
            equal(rows[2], observe("step2", orb));
            equal(37, orb.age());

            var extreme = new CompoundTag(Map.of("id", ID,
                    "Pos", new IntArrayTag(new int[]{40000000, -40000000, -40000000}),
                    "Motion", new ListTag(6, List.of(new DoubleTag(10), new DoubleTag(-10.25), new DoubleTag(-0.0)))));
            equal(rows[3], observe("limited", reopen(extreme)));
            var partial = new CompoundTag(Map.of("id", ID, "Pos", new LongArrayTag(new long[]{1, 2}),
                    "Motion", new ByteArrayTag(new byte[]{1, -2, 3, 4})));
            equal(rows[4], observe("partial", reopen(partial)));

            var invalid = new CompoundTag(Map.of("Pos", new ListTag(6,
                    List.of(new DoubleTag(Double.NaN), new DoubleTag(0), new DoubleTag(0)))));
            equal(false, orb.restoreMotionFields(invalid));
            System.out.println("Saved orb motion: 5 exact Calx rows and nonzero movement across an entity-section reload.");
        }
    }

    private static CompoundTag anonymous(Tag number) { return new CompoundTag(Map.of("", number)); }

    private static ExperienceOrb reopen(CompoundTag entity) throws IOException {
        var pos = new ChunkPos(-2, 7);
        var payload = NbtCodec.writeNamed(new Named("", EntityChunkData.writeCurrent(pos, List.of(entity))));
        var root = (CompoundTag) NbtCodec.readNamed(payload, NbtCodec.DEFAULT_LIMITS).tag();
        var decoded = EntityChunkData.readCurrent(pos, root);
        equal(List.of(), decoded.diagnostics());
        var orb = new ExperienceOrb(2, 172, new Vec3(0, 0, 0), 0);
        var fields = decoded.entities().getFirst();
        equal(true, orb.restoreMotionFields(fields));
        orb.restoreTickFields(fields);
        return orb;
    }

    private static String observe(String label, ExperienceOrb orb) {
        var p = orb.position();
        var v = orb.velocity();
        return String.join("\t", label, bits(p.x()), bits(p.y()), bits(p.z()), bits(v.x()), bits(v.y()), bits(v.z()));
    }

    private static String bits(double v) { return Long.toUnsignedString(Double.doubleToRawLongBits(v)); }

    private static void equal(Object expected, Object actual) {
        if (!Objects.equals(expected, actual)) throw new AssertionError("expected " + expected + ", got " + actual);
    }
}
