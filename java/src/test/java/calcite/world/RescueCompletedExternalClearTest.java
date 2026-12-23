package calcite.world;

import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Random;

public final class RescueCompletedExternalClearTest {
    public static void main(String[] args)throws Exception {
        Path root=Files.createTempDirectory("rescue-external-clear-");
        try {
            Path world=Files.createDirectory(root.resolve("world"));
            SavedWorldStartTest.setUp(world);
            Path rescue=Files.createDirectory(root.resolve("rescue"));
            Path log=rescue.resolve("journal-9.bin");
            Path dir=world.resolve("dimensions/minecraft/overworld/entities");
            var at=new ChunkPos(0,1);
            var neighbor=new ChunkPos(1,1);
            String key="dimensions/minecraft/overworld/entities/c.0.1.chunk";
            byte[] a=new byte[650_000],b=new byte[650_000];
            var rng=new Random(2940);rng.nextBytes(a);rng.nextBytes(b);
            var large=new CompoundTag(Map.of("id",new StringTag("minecraft:pig"),
                    "a",new ByteArrayTag(a),"b",new ByteArrayTag(b)));
            var small=new CompoundTag(Map.of("id",new StringTag("minecraft:pig")));
            var store=new ItemEntityAnvil(dir);
            store.write(Map.of(at,store.read(at),neighbor,store.read(neighbor)),
                    Map.of(at,List.of(large),neighbor,List.of(small)),11,()->{});
            Path regionPath=dir.resolve(at.regionFilename()), sidecar=dir.resolve(at.externalFilename());
            byte[] external=Files.readAllBytes(sidecar), sibling, prior;
            assert external.length > 255*4096;
            try(var region=AnvilRegionFile.openReadOnly(dir,0,0)) {
                sibling=region.readJournalRecord(neighbor).orElseThrow();
                prior=region.readJournalRecord(at).orElseThrow();
            }
            byte[] level=Files.readAllBytes(world.resolve("level.dat"));
            var header=new RescueJournalFrames.Header("world",MinecraftProtocol.DATA_VERSION,
                    "00000000000000000000000000000009",SavedWorldWritePlan.digest(level),1);
            try(var journal=RescueJournalFile.create(log,header)) {
                journal.append(20,List.of(new RescueJournalFrames.Record(1,20,key,new byte[0])));
            }
            // Durable header clear, then crash before the sidecar unlink. Preserve the old stream.
            try(var file=FileChannel.open(regionPath,StandardOpenOption.WRITE)) {
                writeInt(file,at.regionIndex()*4L,0);
                writeInt(file,4096L+at.regionIndex()*4L,19);
                file.force(true);
            }
            byte[] published=Files.readAllBytes(regionPath);
            try(var owner=SavedWorldStart.openWithRescueJournal(world,rescue,"world",16L<<20)) {
                assert owner.metadata().name().equals("Earlier world");
            }
            assert Files.notExists(log);
            assert Arrays.equals(published,Files.readAllBytes(regionPath));
            assert Arrays.equals(external,Files.readAllBytes(sidecar));
            assert Arrays.equals(level,Files.readAllBytes(world.resolve("level.dat")));
            try(var region=AnvilRegionFile.openReadOnly(dir,0,0)) {
                assert !region.hasChunk(at)&&region.timestamp(at)==19;
                assert Arrays.equals(sibling,region.readJournalRecord(neighbor).orElseThrow());
                assert region.timestamp(neighbor)==11;
            }

            // An unrelated write is not allowed to overwrite the unknown external stream.
            var unrelated=rescue.resolve("journal-10.bin");
            try(var journal=RescueJournalFile.create(unrelated,header)) {
                journal.append(21,List.of(new RescueJournalFrames.Record(1,21,key,prior)));
            }
            try(var replay=StockRescueReplay.lockPrivateCopy(world)) {
                try {
                    replay.apply("world",Map.of("journal-10.bin",Files.readAllBytes(unrelated)),22);
                    throw new AssertionError("accepted orphan for non-clear");
                } catch(IOException expected) {
                    assert expected.getMessage().contains("not a referenced slot") : expected;
                }
            }
            assert Arrays.equals(published,Files.readAllBytes(regionPath));
            assert Arrays.equals(external,Files.readAllBytes(sidecar));
            assert Files.exists(unrelated);
        } finally {
            try(var paths=Files.walk(root)) {
                for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);
            }
        }
        System.out.println("RescueCompletedExternalClearTest: actual durable clear boundary accepted, unknown stream retained");
    }
    private static void writeInt(FileChannel file,long at,int value)throws IOException {
        var buf=ByteBuffer.allocate(4).putInt(value).flip();
        while(buf.hasRemaining()){
            int written=file.write(buf,at);
            if(written<=0)throw new IOException("fixture made no write progress");
            at+=written;
        }
    }
}
