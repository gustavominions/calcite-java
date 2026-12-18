package calcite.world;

import calcite.game.ExperienceOrb;
import calcite.game.Vec3;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class PreparedOrbRecordTest {
    private static final ExperienceOrb.World OPEN = area -> List.of();
    private static final ChunkPos CHUNK = new ChunkPos(0, 0);
    private static final Vec3 FEET = new Vec3(.5, 64, .5);

    public static void main(String[] args) throws IOException {
        var saved = new CompoundTag(Map.of("id", new StringTag("minecraft:experience_orb"), "Age", new ShortTag((short) 5998),
                "NoGravity", new ByteTag((byte) 1), "Value", new ShortTag((short) 3),
                "Pos", new ListTag(6, List.of(new DoubleTag(.5), new DoubleTag(64), new DoubleTag(.5))),
                "Motion", new ListTag(6, List.of(new DoubleTag(0), new DoubleTag(0), new DoubleTag(0)))));
        var decoded = decode(List.of(saved)).getFirst();
        var orb = orb(decoded);
        // The native persistent-entity manager installs decoded arrivals at the end of the pass.
        unchanged(decoded, orb, tick(orb, decoded, true, false, 31, 100));
        unchanged(decoded, orb, tick(orb, decoded, false, true, 31, 100));
        // Block ticking is not entity ticking.
        unchanged(decoded, orb, tick(orb, decoded, true, true, 32, 101));
        var first = tick(orb, decoded, true, true, 31, 102);
        equal(true, first.changed());
        equal(FEET, orb.position());
        equal(5999, orb.age());
        var snapshot = first.entity().orElseThrow();
        var reloaded = decode(List.of(snapshot)).getFirst();
        var resumed = orb(reloaded);
        equal(5999, resumed.age());
        equal(FEET, resumed.position());
        var expired = tick(resumed, reloaded, true, true, 31, 103);
        equal(true, expired.changed());
        equal(true, expired.entity().isEmpty());
        equal(true, resumed.removed());
        // Empty entity-section NBT is only a snapshot representation, not a region-file clear.
        equal(List.of(), decode(expired.entity().stream().toList()));
        System.out.println("Prepared orb record: owner gate preserves resident bytes, next tick survives reload, then despawns.");
    }

    private static PreparedOrbRecord.Step tick(ExperienceOrb orb, CompoundTag saved, boolean normal,
                                               boolean listed, int level, long time) {
        return PreparedOrbRecord.tick(orb, saved, normal, listed, level, time, OPEN, List.of(), List.of());
    }

    private static void unchanged(CompoundTag tag, ExperienceOrb orb, PreparedOrbRecord.Step skipped) {
        equal(false, skipped.changed());
        if (skipped.entity().orElseThrow() != tag) throw new AssertionError("inactive tick must keep the original record");
        equal(5998, orb.age());
        equal(FEET, orb.position());
    }

    private static ExperienceOrb orb(CompoundTag tag) {
        var orb = new ExperienceOrb(2, 172, FEET, 3);
        equal(true, orb.restoreMotionFields(tag));
        orb.restoreTickFields(tag);
        return orb;
    }

    private static List<CompoundTag> decode(List<CompoundTag> records) throws IOException {
        byte[] bytes = NbtCodec.writeNamed(new Named("", EntityChunkData.writeCurrent(CHUNK, records)));
        var reopened = (CompoundTag) NbtCodec.readNamed(bytes, NbtCodec.DEFAULT_LIMITS).tag();
        var section = EntityChunkData.readCurrent(CHUNK, reopened);
        equal(EntityChunkData.Placement.RIGHT, section.placement());
        equal(List.of(), section.diagnostics());
        return section.entities();
    }

    private static void equal(Object expected, Object actual) {
        if (!Objects.equals(expected, actual)) throw new AssertionError("expected " + expected + ", got " + actual);
    }
}
