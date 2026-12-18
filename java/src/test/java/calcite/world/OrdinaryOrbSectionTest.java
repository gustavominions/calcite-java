package calcite.world;

import calcite.game.ExperienceOrb;
import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

public final class OrdinaryOrbSectionTest {
    private static final ChunkPos SECTION = new ChunkPos(-2, 7);

    public static void main(String[] args) throws IOException {
        try (var stream = OrdinaryOrbSectionTest.class.getResourceAsStream("/calcite/game/ordinary-orb-section-calcite.snbt")) {
            if (stream == null) throw new IOException("missing native orb section fixture");
            var rows = new String(stream.readAllBytes(), StandardCharsets.UTF_8).split("\n");
            equal(2, rows.length);
            accepted(ChunkSidecarNbt.snbt(rows[0]), false);
            var floating = ChunkSidecarNbt.snbt(rows[1]);
            accepted(floating, true);
            distinctions(floating);
            System.out.println("Ordinary orb section: 2 native typed snapshots, with absent/empty/unreadable still distinct.");
        }
    }

    private static void accepted(CompoundTag root, boolean floating) throws IOException {
        byte[] bytes = ChunkSidecarNbt.write(root);
        var raw = ChunkSidecarNbt.read(bytes);
        var evidence = classify(raw);
        if (!(evidence instanceof OrdinaryOrbSection.Orb orb)) throw new AssertionError(evidence);
        equal(SECTION, orb.section());
        equal(new UUID(8589934590L, 17179869180L), orb.uuid());
        equal(new Vec3(-16.25, 65, 113.25), orb.position());
        equal(new Vec3(.125, -.0625, 0), orb.motion());
        equal(34F, orb.yaw());
        equal(0F, orb.pitch());
        equal(floating, orb.noGravity());
        equal(new ExperienceOrb.Saved((short) 5, (short) 5998, (short) 3, 1), orb.tickFields());
        equal(raw, EntityChunkData.writeCurrent(SECTION, List.of(orb.original())));
    }

    private static void distinctions(CompoundTag nativeSection) {
        equal(OrdinaryOrbSection.Status.ABSENT, OrdinaryOrbSection.classify(SECTION, OrdinaryOrbSection.NoSection.ABSENT));
        equal(OrdinaryOrbSection.Status.UNREADABLE, OrdinaryOrbSection.classify(SECTION, OrdinaryOrbSection.NoSection.UNREADABLE));
        equal(OrdinaryOrbSection.Status.EMPTY, classify(EntityChunkData.writeCurrent(SECTION, List.of())));
        equal(OrdinaryOrbSection.Status.INCOMPATIBLE_SECTION,
                classify(updated(nativeSection, "Entities", null)));
        equal(OrdinaryOrbSection.Status.INCOMPATIBLE_SECTION,
                classify(updated(nativeSection, "Position", new IntArrayTag(new int[]{-1, 7}))));
        equal(OrdinaryOrbSection.Status.INCOMPATIBLE_SECTION,
                classify(updated(nativeSection, "DataVersion", new IntTag(5000))));

        var record = EntityChunkData.readCurrent(SECTION, nativeSection).entities().getFirst();
        equal(OrdinaryOrbSection.Status.OUTSIDE_PROFILE, classify(EntityChunkData.writeCurrent(SECTION, List.of(record, record))));
        equal(OrdinaryOrbSection.Status.OUTSIDE_PROFILE,
                classify(EntityChunkData.writeCurrent(SECTION, List.of(updated(record, "OnGround", new ByteTag((byte) 1))))));
        equal(OrdinaryOrbSection.Status.OUTSIDE_PROFILE,
                classify(EntityChunkData.writeCurrent(SECTION, List.of(updated(record, "UUID", new IntArrayTag(new int[]{1, 2}))))));
        equal(OrdinaryOrbSection.Status.OUTSIDE_PROFILE,
                classify(EntityChunkData.writeCurrent(SECTION, List.of(updated(record, "Pos",
                        new ListTag(6, List.of(new DoubleTag(-15.75), new DoubleTag(65), new DoubleTag(113.25))))))));
    }

    private static OrdinaryOrbSection.Evidence classify(CompoundTag root) {
        return OrdinaryOrbSection.classify(SECTION, new OrdinaryOrbSection.SavedSection(root));
    }

    private static CompoundTag updated(CompoundTag original, String key, Tag value) {
        var fields = new LinkedHashMap<>(original.children());
        if (value == null) fields.remove(key);
        else fields.put(key, value);
        return new CompoundTag(fields);
    }

    private static void equal(Object expected, Object actual) {
        if (!Objects.equals(expected, actual)) throw new AssertionError("expected " + expected + ", got " + actual);
    }
}
