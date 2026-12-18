package calcite.game;

import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.world.ChunkPos;
import calcite.world.EntityChunkData;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class PassiveEntityChunkTest {
    private static final ChunkPos CHUNK = new ChunkPos(0, 0);
    private static final Vec3 POSITION = new Vec3(.5, 64, .5);
    private static final Vec3 STILL = new Vec3(0, 0, 0);
    private static final ExperienceOrb.World EMPTY = area -> List.of();

    public static void main(String[] args) throws IOException {
        var records = persisted(List.of(new CompoundTag(Map.of(
                        "id", new StringTag("minecraft:item"),
                        "Item", new CompoundTag(Map.of("id", new StringTag("minecraft:stone"))),
                        "Age", new IntTag(5998), "PickupDelay", new IntTag(2))),
                new CompoundTag(Map.of(
                        "id", new StringTag("minecraft:experience_orb"),
                        "Age", new DoubleTag(5998.75), "Health", new LongTag(65541),
                        "Value", new DoubleTag(3.75), "Count", new DoubleTag(2.75),
                        "NoGravity", new FloatTag(-.25F)))));
        var item = drop(records.get(0));
        var orb = orb(records.get(1));
        equal(3, orb.value(), "value read as short");
        equal(2, orb.count(), "count read as int");
        equal(5, orb.health(), "health keeps low short");

        step(item, orb, 4000);
        var itemData = new LinkedHashMap<String, Tag>(Map.of("id", new StringTag("minecraft:item")));
        var orbData = new LinkedHashMap<String, Tag>(Map.of("id", new StringTag("minecraft:experience_orb")));
        item.saveFields(itemData);
        orb.saveTickFields(orbData);
        equal(new ByteTag((byte) 1), orbData.get("NoGravity"), "canonical gravity flag");
        equal(new IntTag(2), orbData.get("Count"), "canonical count tag");
        equal(new ShortTag((short) 3), orbData.get("Value"), "canonical value tag");
        equal(new ShortTag((short) 5999), orbData.get("Age"), "orb first tick");
        equal(new ShortTag((short) 5999), itemData.get("Age"), "item first tick");
        equal(new ShortTag((short) 1), itemData.get("PickupDelay"), "pickup countdown");
        equal(false, item.removed(), "item present when saved");
        equal(false, orb.removed(), "orb present when saved");

        records = persisted(List.of(new CompoundTag(itemData), new CompoundTag(orbData)));
        item = drop(records.get(0));
        orb = orb(records.get(1));
        step(item, orb, 4001);
        equal(0, item.pickupDelay(), "reloaded item completes countdown");
        equal(true, item.removed(), "item expires at 6000");
        equal(true, orb.removed(), "orb expires at 6000");
        equal(POSITION, orb.position(), "gravity stays off across reload");

        var ordinary = orb(new CompoundTag(Map.of("NoGravity", new IntTag(256), "Count", new IntTag(-2))));
        ordinary.tick(EMPTY, 4001, List.of(), List.of());
        equal(new Vec3(.5, 64 - .03, .5), ordinary.position(), "flag uses low byte");
        equal(1, ordinary.count(), "invalid orb count defaults to one");
        ordinary.saveTickFields(orbData);
        equal(false, orbData.containsKey("NoGravity"), "gravity defaults on in the next save");
        System.out.println("Passive entity chunk: exact drop and orb NBT continuation and expiry.");
    }

    private static DroppedItem drop(CompoundTag tag) {
        return DroppedItem.read(tag, (CompoundTag) tag.children().get("Item"));
    }

    private static ExperienceOrb orb(CompoundTag tag) {
        // The detached host supplies the known body position and motion, not an entity loader.
        var result = new ExperienceOrb(2, 172, POSITION, 0);
        result.setVelocity(STILL);
        result.restoreTickFields(tag);
        return result;
    }

    private static void step(DroppedItem item, ExperienceOrb orb, long time) {
        equal(true, item.beginTick(), "live drop begins its tick");
        item.beforeMove();
        item.finishTick(() -> {});
        orb.tick(EMPTY, time, List.of(), List.of());
    }

    private static List<CompoundTag> persisted(List<CompoundTag> records) throws IOException {
        var chunk = EntityChunkData.writeCurrent(CHUNK, records);
        byte[] bytes = NbtCodec.writeNamed(new Named("", chunk));
        var reopened = (CompoundTag) NbtCodec.readNamed(bytes, NbtCodec.DEFAULT_LIMITS).tag();
        var decoded = EntityChunkData.readCurrent(CHUNK, reopened);
        equal(EntityChunkData.Placement.RIGHT, decoded.placement(), "section position");
        equal(List.of(), decoded.diagnostics(), "no entity chunk errors");
        return decoded.entities();
    }

    private static void equal(Object expected, Object actual, String label) {
        if (!Objects.equals(expected, actual)) throw new AssertionError(label + ": expected " + expected + ", got " + actual);
    }
}
