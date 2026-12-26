package calcite.world;

import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.GZIPOutputStream;

/** CAL-1424 and fresh_data stopwatches, with physical ordinary world owner and cold recovery. */
public final class StockPartialStopwatchPersistenceTest {
    private static final String FILE="data/minecraft/stopwatches.dat";
    private static final String PREFIX="Failed to parse saved data for 'SavedDataType[minecraft:stopwatches]': ";
    private static final String MIXED="{stopwatches:{\"minecraft:good\":500L,bare:100,\"Bad Key\":200L,\"minecraft:bad_val\":\"nope\",good:999L}}";
    private static final String PARTIAL="{stopwatches:{\"minecraft:good\":500L,\"minecraft:bare\":100L}}";
    private static final StringTag EXTRA=new StringTag("opaque stopwatch fixture");

    private static void eq(Object want,Object got){
        if(!Objects.equals(want,got))throw new AssertionError("expected "+want+", got "+got);
    }
    private static SavedStopwatches load(String text,List<String> logs){
        return SavedStopwatches.load(Optional.of(ChunkSidecarNbt.snbt(text)),logs::add);
    }
    private static void vectors(){
        var logs=new ArrayList<String>();
        var watches=load(MIXED,logs);
        // test/cal_1424.calx item 8: same parsed values, same duplicate winner,
        // and one saved-data error that includes every rejected row.
        eq(1,logs.size());var message=logs.getFirst();
        assert message.startsWith(PREFIX);
        for(String clue:List.of("Not a valid resource location: Bad Key","Not a number: \"nope\"",
                "Duplicate entry for key: 'minecraft:good'","missed input:"))assert message.contains(clue):message;
        eq(ChunkSidecarNbt.snbt(PARTIAL),watches.packed());
        watches.handedMillis(1000);
        eq(500L,watches.elapsedMillis("good").orElseThrow());
        eq(100L,watches.elapsedMillis("bare").orElseThrow());
        eq(Set.of("minecraft:good","minecraft:bare"),Set.copyOf(watches.ids()));
        watches.handedMillis(1250);eq(750L,watches.elapsedMillis("good").orElseThrow());

        // test/fresh_data.calx: clean valid empty and fresh on missing map.
        logs.clear();
        var fresh=SavedStopwatches.load(Optional.empty(),logs::add);
        assert fresh.needsSave()&&logs.isEmpty();
        eq(ChunkSidecarNbt.snbt("{stopwatches:{}}"),fresh.packed());
        var valid=load("{stopwatches:{\"minecraft:race\":1234L}}",logs);
        eq("{stopwatches:{\"minecraft:race\":1234L}}",ChunkSidecarNbt.render(valid.packed(),false));
        assert logs.isEmpty();
        var missing=load("{}",logs);assert missing.needsSave();
        eq(List.of(PREFIX+"No key stopwatches in MapLike[{}]"),logs);
        eq(ChunkSidecarNbt.snbt("{stopwatches:{}}"),missing.packed());
        logs.clear();
        var wrong=load("{stopwatches:5}",logs);assert wrong.needsSave();
        eq(List.of(PREFIX+"Not a map: 5"),logs);
        logs.clear();
        var empty=load("{stopwatches:{}}",logs);assert !empty.needsSave()&&logs.isEmpty();

        // An all-invalid partial is clean, not an implicit overwrite. Both
        // key and value errors in a row remain in native order.
        var allBad=load("{stopwatches:{\"Bad Key\":\"x\"}}",logs);
        eq(List.of(PREFIX+"Not a number: \"x\"; Not a valid resource location: Bad Key Non [a-z0-9/._-] character in path of location: minecraft:Bad Key missed input: {\"Bad Key\":\"x\"}"),logs);
        assert allBad.ids().isEmpty()&&!allBad.needsSave();

        // Codec.LONG truncates floating NBT. Stored signed durations and
        // elapsed arithmetic wrap as Watch.elapsed_ms does.
        logs.clear();
        var numeric=SavedStopwatches.load(Optional.of(new CompoundTag(Map.of("stopwatches",new CompoundTag(Map.of(
                "fraction",new DoubleTag(-1.9),"nan",new FloatTag(Float.NaN),"positive",new DoubleTag(Double.POSITIVE_INFINITY),
                "negative",new DoubleTag(Double.NEGATIVE_INFINITY),"byte",new ByteTag((byte)-5),"",new LongTag(3),
                "..:bad",new LongTag(4)))))),logs::add);
        assert logs.size()==1&&logs.getFirst().contains("Non [a-z0-9_.-] character in namespace");
        numeric.handedMillis(100);
        eq(-1L,numeric.elapsedMillis("fraction").orElseThrow());
        eq(0L,numeric.elapsedMillis("nan").orElseThrow());
        eq(Long.MAX_VALUE,numeric.elapsedMillis("positive").orElseThrow());
        eq(Long.MIN_VALUE,numeric.elapsedMillis("negative").orElseThrow());
        eq(-5L,numeric.elapsedMillis("byte").orElseThrow());eq(3L,numeric.elapsedMillis("").orElseThrow());
        numeric.handedMillis(101);eq(Long.MIN_VALUE,numeric.elapsedMillis("positive").orElseThrow());
    }
    private static void write(Path path,String text)throws Exception{
        Files.createDirectories(path.getParent());
        var fields=new LinkedHashMap<>(ChunkSidecarNbt.snbt(text).children());fields.put("fixture:payload",EXTRA);
        var root=new CompoundTag(Map.of("DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION),
                "data",new CompoundTag(fields),"fixture:root",EXTRA));
        try(var gzip=new GZIPOutputStream(Files.newOutputStream(path))){
            gzip.write(NbtCodec.writeNamed(new Named("partial stopwatches",root)));
        }
    }
    private static CompoundTag packed(Path path)throws Exception{
        var doc=WorldTimeFiles.document(WorldTimeFiles.Image.capture(path));
        eq("partial stopwatches",doc.name());
        var root=(CompoundTag)doc.tag();eq(EXTRA,root.children().get("fixture:root"));
        var data=(CompoundTag)root.children().get("data");eq(EXTRA,data.children().get("fixture:payload"));
        return (CompoundTag)data.children().get("stopwatches");
    }
    public static void main(String[] args)throws Exception{
        vectors();
        var scratch=Files.createTempDirectory("stock-partial-stopwatches");
        try{
            var world=Files.createDirectory(scratch.resolve("world"));
            var logs=Files.createDirectory(scratch.resolve("logs"));
            SavedWorldStartTest.setUp(world);
            var file=world.resolve(FILE);
            // All malformed rows from a valid map do not become a dirty
            // fresh save. Even an explicit owner checkpoint is a no-op.
            write(file,"{stopwatches:{\"Bad Key\":\"x\"}}");var allBad=Files.readAllBytes(file);
            try(var owner=SavedWorldStart.open(world)){
                var watches=owner.prepareStockStopwatches();watches.handedMillis(100);
                assert watches.ids().isEmpty();watches.checkpoint();
                assert Arrays.equals(allBad,Files.readAllBytes(file));
            }

            write(file,MIXED);byte[] before=Files.readAllBytes(file),after;
            try(var owner=SavedWorldStart.openWithRescueJournal(world,logs,"world",16L<<20)){
                var watches=owner.prepareStockStopwatches();watches.handedMillis(1000);
                eq(500L,watches.elapsedMillis("good").orElseThrow());
                eq(100L,watches.elapsedMillis("bare").orElseThrow());
                assert Arrays.equals(before,Files.readAllBytes(file));
                watches.handedMillis(1250);owner.rescueTick(82);
                watches.checkpoint();
                eq(new CompoundTag(Map.of("minecraft:good",new LongTag(750),"minecraft:bare",new LongTag(350))),packed(file));
                after=Files.readAllBytes(file);
                var journal=RescueJournalFrames.read(Files.readAllBytes(logs.resolve("journal-1.bin")));
                assert journal.problem()==null&&journal.torn()==0&&journal.batches().size()==1;
                var batch=journal.batches().getFirst();assert batch.tick()==82&&batch.records().size()==1;
                var record=batch.records().getFirst();eq(FILE,record.key());
                assert Arrays.equals(after,record.payload());
            }
            Files.write(file,before);
            try(var owner=SavedWorldStart.openWithRescueJournal(world,logs,"world",16L<<20)){
                assert Arrays.equals(after,Files.readAllBytes(file));
                var watches=owner.prepareStockStopwatches();watches.handedMillis(90_000);
                eq(750L,watches.elapsedMillis("good").orElseThrow());
                watches.handedMillis(90_125);eq(875L,watches.elapsedMillis("good").orElseThrow());
                eq(475L,watches.elapsedMillis("bare").orElseThrow());
            }
            // A malformed required map does become fresh, but only the
            // owner save publishes its replacement.
            write(file,"{stopwatches:5}");before=Files.readAllBytes(file);
            try(var owner=SavedWorldStart.open(world)){
                var watches=owner.prepareStockStopwatches();watches.handedMillis(100);
                assert Arrays.equals(before,Files.readAllBytes(file));
                watches.checkpoint();eq(new CompoundTag(Map.of()),packed(file));
            }
            System.out.println("stock partial stopwatches: CAL-1424 and fresh_data vectors, signed codec/wrapping handoff, actual clean/dirty owner writes and cold journal");
        }finally{try(var walk=Files.walk(scratch)){for(var path:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(path);}}
    }
}
