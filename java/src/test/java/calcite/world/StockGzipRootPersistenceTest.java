package calcite.world;

import calcite.runtime.PlayerSaveFiles;
import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.io.*;
import java.nio.file.*;
import java.time.Clock;
import java.util.*;
import java.util.zip.GZIPOutputStream;

/** Native #596: real persisted readers stop after a complete bounded NBT root. */
public final class StockGzipRootPersistenceTest {
    private static final String SEQUENCES="data/minecraft/random_sequences.dat";
    private static final byte[] TAIL=new byte[12<<20];
    public static void main(String[] args)throws Exception{
        prefixLimits();
        var scratch=Files.createTempDirectory("calcite-gzip-root");
        try{
            var root=Files.createDirectory(scratch.resolve("world"));SavedWorldStartTest.setUp(root);
            var logs=Files.createDirectory(scratch.resolve("rescue"));
            var level=root.resolve("level.dat");
            var metadata=LevelDatFile.readCurrent(root);
            var levelRoot=WorldTimeFiles.document(WorldTimeFiles.Image.capture(level));
            var levelWithTail=gzip(NbtCodec.writeNamed(levelRoot),TAIL,true);
            Files.write(level,levelWithTail);
            assert metadata.equals(LevelDatFile.readCurrent(root)):"valid level root refused before unread gzip tail";
            var generation=root.resolve("data/minecraft/world_gen_settings.dat");
            var generationRoot=WorldTimeFiles.document(WorldTimeFiles.Image.capture(generation));
            Files.write(generation,gzip(NbtCodec.writeNamed(generationRoot),TAIL,false));

            var independent=SavedRandomSequences.load(42,Optional.empty());
            independent.draw("fixture:sequence",97);
            var sequences=root.resolve(SEQUENCES);
            var envelope=new CompoundTag(Map.of("DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION),
                    "data",independent.packed(),"fixture_root",new StringTag("keep")));
            // A valid root followed by a broken subsequent gzip member.
            var savedWithTail=gzip(NbtCodec.writeNamed(new Named("fixture",envelope)),new byte[0],false);
            byte[] later=new byte[savedWithTail.length+4];System.arraycopy(savedWithTail,0,later,0,savedWithTail.length);
            later[savedWithTail.length]=31;later[savedWithTail.length+1]=(byte)139;
            Files.write(sequences,later);
            byte[] finalSequence;
            try(var world=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20)){
                assert world.metadata().equals(metadata)&&world.commandSeed()==42;
                var save=world.prepareStockRandomSequences();
                assert save.values().draw("fixture:sequence",97)==independent.draw("fixture:sequence",97);
                world.rescueTick(91);save.checkpoint();
                finalSequence=Files.readAllBytes(sequences);
                var doc=WorldTimeFiles.document(WorldTimeFiles.Image.capture(sequences));
                assert doc.name().equals("fixture");
                assert ((CompoundTag)doc.tag()).children().get("fixture_root").equals(new StringTag("keep"));
                assert ((CompoundTag)doc.tag()).children().get("data").equals(independent.packed());
                var journal=RescueJournalFrames.read(Files.readAllBytes(logs.resolve("journal-1.bin")));
                assert journal.problem()==null&&journal.batches().size()==1;
                var batch=journal.batches().getFirst();assert batch.tick()==91&&batch.records().size()==1;
                assert batch.records().getFirst().key().equals(SEQUENCES);
                assert Arrays.equals(batch.records().getFirst().payload(),finalSequence);
            }
            Files.delete(sequences);
            try(var world=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20)){
                assert Arrays.equals(finalSequence,Files.readAllBytes(sequences));
                assert world.prepareStockRandomSequences().values().draw("fixture:sequence",97)
                        ==independent.draw("fixture:sequence",97);
            }
            // Use a fresh exclusive lease without a rescue writer for standalone level.dat save.
            // Real metadata backup rotation retains the entire original compressed image.
            try(var world=SavedWorldStart.open(root)){
                LevelDatFile.saveCurrent(root,metadata,System.currentTimeMillis());
                assert Arrays.equals(levelWithTail,Files.readAllBytes(root.resolve("level.dat_old")));
                assert LevelDatFile.readCurrent(root).equals(metadata);
            }
            player(root);
            // An oversized but otherwise valid root must not be reclassified as
            // corruption for explicit recovery/archival of level.dat.
            var large=new LinkedHashMap<>(((CompoundTag)levelRoot.tag()).children());
            for(int i=0;i<9;i++)large.put("fixture_large_"+i,new ByteArrayTag(new byte[1<<20]));
            Files.write(level,gzip(NbtCodec.writeNamed(new Named(levelRoot.name(),new CompoundTag(large))),new byte[0],false));
            reject(()->LevelDatFile.previousRecoveryArchivesPrimary(root));
            // A truncated NBT compound is still corrupt even if its gzip wrapper is complete.
            byte[] raw=NbtCodec.writeNamed(levelRoot);
            Files.write(level,gzip(Arrays.copyOf(raw,raw.length-1),new byte[0],false));
            reject(()->LevelDatFile.readCurrent(root));
            System.out.println("StockGzipRootPersistenceTest: valid disk root only, actual level backup, saved RNG journal/reopen, player current/checkpoint/fallback, root quotas and strict packet EOF");
        }finally{try(var files=Files.walk(scratch)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }

    private static void player(Path root)throws Exception{
        var id=new UUID(984,12);var folder=root.resolve("players/data");
        var store=new PlayerSaveFiles(folder,Clock.systemUTC());
        var data=new CompoundTag(Map.of("DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION),
                "fixture",new IntTag(1)));
        var raw=NbtCodec.writeNamed(new Named("fixture-player",data));
        var bytes=gzip(raw,TAIL,true);
        var primary=folder.resolve(id+".dat");var previous=folder.resolve(id+".dat_old");
        Files.write(primary,bytes);
        var loaded=store.load(id).orElseThrow();
        assert loaded.from()==PlayerSaveFiles.From.CURRENT&&loaded.currentWarning().isEmpty()&&loaded.data().equals(data);
        try(var listed=Files.list(folder)){assert listed.noneMatch(p->p.getFileName().toString().startsWith(id+"_corrupted_"));}
        var capture=store.captureCheckpoint(id);assert capture.current().orElseThrow().equals(data);
        var changed=new CompoundTag(Map.of("DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION),
                "fixture",new IntTag(2)));
        var ready=PlayerSaveFiles.prepareCheckpoint(capture.source(),changed);
        store.publishCheckpoint(ready,()->{});
        assert Arrays.equals(bytes,Files.readAllBytes(previous));
        assert Arrays.equals(ready.bytes(),Files.readAllBytes(primary));
        assert NbtCodec.readCompressedNamed(Files.newInputStream(primary),NbtCodec.DEFAULT_LIMITS).name().equals("fixture-player");
        assert new PlayerSaveFiles(folder,Clock.systemUTC()).load(id).orElseThrow().data().equals(changed);
        Files.write(primary,gzip(Arrays.copyOf(raw,raw.length-1),new byte[0],false));
        var fallback=store.load(id).orElseThrow();
        assert fallback.from()==PlayerSaveFiles.From.PREVIOUS&&fallback.currentWarning().isPresent()&&fallback.data().equals(data);
    }

    private static void prefixLimits()throws Exception{
        var compound=new CompoundTag(Map.of("text",new StringTag("hello"),"number",new LongTag(-37),
                "array",new IntArrayTag(new int[]{5,-7,0}),"list",new ListTag(10,List.of(new CompoundTag(Map.of("x",new FloatTag(3.5f)))))));
        var root=new Named("test",compound);
        byte[] raw=NbtCodec.writeNamed(root);
        var tail=new byte[1<<20];new Random(91).nextBytes(tail);
        byte[] stored=gzip(raw,tail,true);
        var input=new Counted(stored);
        assert NbtCodec.readCompressedNamed(input,NbtCodec.DEFAULT_LIMITS).equals(root);
        assert input.count<stored.length/4:"decoder consumed the irrelevant gzip stream";
        System.out.println("actual gzip source read "+input.count+" / "+stored.length+" compressed bytes");
        reject(()->NbtCodec.readCompressedNamed(new ByteArrayInputStream(stored),
                new Limits(64,65536,raw.length-1,1048576)));
        reject(()->NbtCodec.readCompressedNamed(new ByteArrayInputStream(stored),
                new Limits(64,1,raw.length,1048576)));
        reject(()->NbtCodec.readCompressedNamed(new ByteArrayInputStream(stored),
                new Limits(64,65536,raw.length,1)));
        reject(()->NbtCodec.readCompressedNamed(new ByteArrayInputStream(gzip(
                Arrays.copyOf(raw,raw.length-1),new byte[0],false)),NbtCodec.DEFAULT_LIMITS));
        reject(()->NbtCodec.readCompressedNamed(new ByteArrayInputStream(gzip(new byte[]{99,0,0},
                new byte[0],false)),NbtCodec.DEFAULT_LIMITS));
        byte[] trailing=Arrays.copyOf(raw,raw.length+1);
        reject(()->NbtCodec.readNamed(trailing,NbtCodec.DEFAULT_LIMITS));
        byte[] packet=NbtCodec.writeNetwork(compound);
        reject(()->NbtCodec.readNetwork(Arrays.copyOf(packet,packet.length+1)));
        assert NbtCodec.readNetwork(packet).equals(compound);
    }
    private static final class Counted extends ByteArrayInputStream {
        long count;
        Counted(byte[] bytes){super(bytes);}
        @Override public synchronized int read(byte[] bytes,int offset,int length){
            int n=super.read(bytes,offset,length);if(n>0)count+=n;return n;
        }
        @Override public synchronized int read(){int b=super.read();if(b>=0)count++;return b;}
        @Override public synchronized long skip(long n){long gone=super.skip(n);count+=gone;return gone;}
    }
    @FunctionalInterface private interface Attempt{void run()throws IOException;}
    private static void reject(Attempt attempt)throws Exception{
        try{attempt.run();throw new AssertionError("invalid root was admitted");}
        catch(IOException expected){}
    }
    private static byte[] gzip(byte[] root,byte[] tail,boolean badTrailer)throws IOException{
        var out=new ByteArrayOutputStream();
        try(var gzip=new GZIPOutputStream(out)){
            gzip.write(root);gzip.write(tail);
        }
        var bytes=out.toByteArray();if(badTrailer)bytes[bytes.length-8]^=1;
        return bytes;
    }
}
