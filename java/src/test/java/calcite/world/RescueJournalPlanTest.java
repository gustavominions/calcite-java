package calcite.world;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.CRC32C;

public final class RescueJournalPlanTest {
    private static final String SAVER = "journal-2.bin", THREAD = "entities-minecraft_overworld-1.bin";
    private static final String DIM = "dimensions/minecraft/overworld/";
    private static final String A = DIM + "region/c.-3.40.chunk";
    private static final String PLAYER = "players/data/0b4f7c5e-2c51-4d6e-9a43-3d2a5f1e6b70.dat";

    public static void main(String[] args) throws Exception {
        var fixture = new LinkedHashMap<String,byte[]>();
        try (var in = RescueJournalPlanTest.class.getResourceAsStream("rescue-plan-5141.txt")) {
            for (var row : new String(in.readAllBytes(), StandardCharsets.US_ASCII).lines().toList()) {
                int split = row.indexOf('=');
                fixture.put(row.substring(0,split),HexFormat.of().parseHex(row.substring(split + 1)));
            }
        }
        byte[] bytes = fixture.get(SAVER), originalLevel = fixture.get("base");
        var logs = new LinkedHashMap<String,byte[]>();
        logs.put(SAVER,bytes);
        logs.put(THREAD,fixture.get(THREAD));
        var full = RescueJournalPlan.plan("world",originalLevel,logs);
        require(full.tick() == 130 && full.batches() == 3 && full.tornBytes() == 0,"batch coverage");
        require(full.files().stream().map(RescueJournalPlan.FileWrite::key).toList()
                .equals(List.of(PLAYER,"level.dat")),"first keys preserve file order");
        same(fixture.get("player"),full.files().getFirst().payload(),"files follow journal, not record tick");
        same(fixture.get("level"),full.files().getLast().payload(),"native level");
        require(full.regions().stream().map(RescueJournalPlan.RegionWrites::folder).toList()
                .equals(List.of(DIM + "entities",DIM + "region")),"entities then region grouping");
        var entities = full.regions().getFirst();
        require(entities.entities() && entities.edits().size() == 2,"two entity changes");
        same(fixture.get("entity-e"),entities.edits().getFirst().payload(),"saver wins an equal tick");
        require(entities.edits().getLast().position().equals(new ChunkPos(2,2))
                && entities.edits().getLast().delete(),"empty entity record deletes");
        var terrain = full.regions().getLast();
        require(!terrain.entities() && terrain.edits().stream().map(RescueJournalPlan.RegionEdit::position)
                .toList().equals(List.of(new ChunkPos(33,7),new ChunkPos(-3,40))),
                "older empty region record does not erase, newer empty leaves saved");
        same(fixture.get("terrain-c"),terrain.edits().getFirst().payload(),"newer entity thread region record");
        same(fixture.get("terrain-a"),terrain.edits().getLast().payload(),"newer record tick, not the NBT LastUpdate");
        var cloned = terrain.edits().getFirst().payload();
        cloned[0] ^= 1;
        same(fixture.get("terrain-c"),terrain.edits().getFirst().payload(),"immutable plan bytes");

        var resumed = RescueJournalPlan.plan("world",fixture.get("level"),logs);
        same(fixture.get("player"),resumed.files().getFirst().payload(),"current level can be a journaled after-image");
        refuses("current level.dat", () -> RescueJournalPlan.plan("world",new byte[] {1},logs));
        refuses("current level.dat", () -> RescueJournalPlan.plan("world",null,logs));
        refuses("different level", () -> RescueJournalPlan.plan("other",originalLevel,logs));
        refuses("player UUID", () -> RescueJournalPlan.plan("world",originalLevel,Map.of(SAVER,fixture.get("bad-player"))));
        refuses("thread's log holds a file", () -> RescueJournalPlan.plan("world",originalLevel,Map.of(THREAD,bytes)));
        refuses("not an ordinary", () -> RescueJournalPlan.plan("world",originalLevel,
                Map.of("entities-provider-overworld-1.bin",bytes)));

        int headerEnd = frameEnd(bytes,15), firstEnd = frameEnd(bytes,headerEnd);
        byte[] header = Arrays.copyOf(bytes,headerEnd);
        var cut = RescueJournalPlan.plan("world",originalLevel,Map.of(SAVER,Arrays.copyOf(bytes,bytes.length - 1)));
        require(cut.batches() == 1 && cut.tornBytes() == bytes.length - firstEnd - 1
                && cut.tick() == 40,"truncated final frame leaves complete plan");
        var none = RescueJournalPlan.plan("world",null,Map.of(SAVER,header));
        require(none.batches() == 0 && none.files().isEmpty() && none.regions().isEmpty(),
                "header alone does not require a world");
        var damaged = bytes.clone();
        damaged[headerEnd + 16] ^= 1;
        refuses("damaged", () -> RescueJournalPlan.plan("world",originalLevel,Map.of(SAVER,damaged)));
        refuses("invalid journal key", () -> one(originalLevel,header,"../level.dat",fixture.get("level"),1));
        refuses("unsupported stock", () -> one(originalLevel,header,"players/stats/owner.json",new byte[0],1));
        refuses("non-file record", () -> one(originalLevel,header,PLAYER,fixture.get("player"),5));
        refuses("terrain position", () -> one(originalLevel,header,A,fixture.get("terrain-c"),1));
        var malformed = fixture.get("terrain-a").clone();
        malformed[0] ^= 1;
        refuses("buffer length", () -> one(originalLevel,header,A,malformed,1));
        var external = fixture.get("terrain-a").clone();
        external[4] |= (byte)128;
        refuses("unsupported Anvil compression", () -> one(originalLevel,header,A,external,1));

        var high = withFrame(header,frame(A,fixture.get("terrain-a"),1,-1L,-1L));
        var after = withFrame(header,frame(A,new byte[0],1,128,128));
        var unsigned = RescueJournalPlan.plan("world",originalLevel,
                Map.of("journal-18446744073709551615.bin",after,"journal-2.bin",high));
        require(unsigned.tick() == -1L && unsigned.regions().getFirst().edits().size() == 1,"unsigned batch and row ticks");
        throwsOnAlias(originalLevel,header);
        System.out.println("RescueJournalPlanTest: native level and player bytes, two terrain regions, entity tie and deletion, refusal before planning");
    }

    private static void throwsOnAlias(byte[] base, byte[] header) throws Exception {
        refuses("duplicate journal ordinal", () -> RescueJournalPlan.plan("world",base,
                Map.of("journal-02.bin",header,"journal-2.bin",header)));
    }

    private static void one(byte[] base,byte[] header,String key,byte[] payload,int kind) throws IOException {
        RescueJournalPlan.plan("world",base,Map.of(SAVER,withFrame(header,frame(key,payload,kind,1,1))));
    }

    private static byte[] withFrame(byte[] header, byte[] frame) {
        byte[] combined = Arrays.copyOf(header,header.length + frame.length);
        System.arraycopy(frame,0,combined,header.length,frame.length);
        return combined;
    }

    private static byte[] frame(String path, byte[] payload,int kind,long batch,long row) {
        byte[] key = path.getBytes(StandardCharsets.UTF_8);
        var out = ByteBuffer.allocate(8 + 20 + 15 + key.length + payload.length).order(ByteOrder.LITTLE_ENDIAN);
        out.putInt(out.capacity() - 8).putInt(0).putLong(1).putLong(batch).putInt(1);
        out.put((byte)kind).putLong(row).putShort((short)key.length).put(key).putInt(payload.length).put(payload);
        var crc = new CRC32C();
        crc.update(out.array(),8,out.capacity() - 8);
        out.putInt(4,(int)crc.getValue());
        return out.array();
    }

    private static int frameEnd(byte[] journal,int offset) {
        return offset + 8 + ByteBuffer.wrap(journal).order(ByteOrder.LITTLE_ENDIAN).getInt(offset);
    }

    private interface Run { void call() throws Exception; }

    private static void refuses(String message, Run run) throws Exception {
        try { run.call(); }
        catch (IOException refused) {
            require(refused.getMessage().contains(message), "expected " + message + " in " + refused);
            return;
        }
        throw new AssertionError("did not refuse: " + message);
    }

    private static void require(boolean test,String message) {
        if (!test) throw new AssertionError(message);
    }

    private static void same(byte[] expected,byte[] got,String message) {
        require(Arrays.equals(expected,got),message);
    }
}
