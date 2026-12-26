package calcite.world;

import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.GZIPOutputStream;

/** Native test/random_sequences.calx saved() and the actual unkeyed saved-data owner. */
public final class StockPartialRandomSequencesTest {
    private static final String FILE="data/minecraft/random_sequences.dat";
    private static final String PREFIX="Failed to parse saved data for 'SavedDataType[minecraft:random_sequences]': ";
    private static final String MIXED="{salt:1,sequences:{\"minecraft:a\":{source:[L;1L,2L]},b:{source:[L;3L]},C:{source:[L;4L,5L]},d:5,e:{},f:{source:[L;6L,7L,8L]},g:{source:[1,2]},h:{source:[I;9,10]},i:{source:\"x\"},\"minecraft:j\":{source:[L;1L,1L]},j:{source:[L;2L,2L]},k:{source:[\"x\"]}}}";
    private static final String PACKED="{salt:1,sequences:{\"minecraft:a\":{source:[L;1L,2L]},\"minecraft:f\":{source:[L;6L,7L]},\"minecraft:g\":{source:[L;1L,2L]},\"minecraft:h\":{source:[L;9L,10L]},\"minecraft:j\":{source:[L;2L,2L]}}}";
    private static final String PROBLEMS="Some elements are not longs: [\"x\"]; Duplicate entry for key: 'minecraft:j'; Not a list; Input is not a list of 2 longs; No key source in MapLike[{}]; Not a map: 5; Not a valid resource location: C Non [a-z0-9/._-] character in path of location: minecraft:C; Input is not a list of 2 longs missed input: {C:{source:[L;4L,5L]},b:{source:[L;3L]},d:5,e:{},f:{source:[L;6L,7L,8L]},i:{source:\"x\"},k:{source:[\"x\"]},\"minecraft:j\":{source:[L;1L,1L]}}";
    private static final String FRESH="{salt:0,sequences:{}}";
    private record Check(String from,String error,String packed,boolean dirty){}
    private static void eq(Object expected,Object actual){
        if(!Objects.equals(actual,expected))throw new AssertionError("expected "+expected+", actual "+actual);
    }
    private static void vectors(){
        // Native test/random_sequences.calx saved(): exact full message, SNBT,
        // decoded state and dirty bit. Values are copied from the pinned source.
        var rows=List.of(
                new Check("{salt:1,sequences:{}}",null,"{salt:1,sequences:{}}",false),
                new Check("{sequences:{}}","No key salt in MapLike[{sequences:{}}]",FRESH,true),
                new Check("{salt:1}","No key sequences in MapLike[{salt:1}]",FRESH,true),
                new Check("{salt:\"x\",sequences:{}}","Not a number",FRESH,true),
                new Check("{salt:1,include_world_seed:\"x\",sequences:{}}","Not a number","{salt:1,sequences:{}}",false),
                new Check("{salt:1,sequences:5}","Not a map: 5",FRESH,true),
                new Check(MIXED,PROBLEMS,PACKED,false),
                new Check("{salt:\"x\",sequences:{b:{source:[L;3L]}}}","Input is not a list of 2 longs missed input: {b:{source:[L;3L]}}; Not a number",FRESH,true),
                new Check("{salt:1,sequences:{a:{source:[L;0L,0L]}}}",null,
                        "{salt:1,sequences:{\"minecraft:a\":{source:[L;-7046029254386353131L,7640891576956012809L]}}}",false),
                new Check("{salt:1,sequences:{Q:{source:[L;3L]}}}","Input is not a list of 2 longs; Not a valid resource location: Q Non [a-z0-9/._-] character in path of location: minecraft:Q missed input: {Q:{source:[L;3L]}}","{salt:1,sequences:{}}",false),
                new Check("{salt:1,include_world_seed:\"x\",include_sequence_id:\"y\",sequences:{b:5}}","Not a map: 5 missed input: {b:5}; Not a number; Not a number","{salt:1,sequences:{}}",false));
        for(var row:rows){
            var diagnostics=new ArrayList<String>();
            var values=SavedRandomSequences.load(42,Optional.of(ChunkSidecarNbt.snbt(row.from())),diagnostics::add);
            eq(row.error()==null?List.of():List.of(PREFIX+row.error()),diagnostics);
            eq(row.dirty(),values.dirty());
            eq(row.packed(),ChunkSidecarNbt.render(values.packed(),false));
            var expected=ChunkSidecarNbt.snbt(row.packed());
            eq(expected,values.packed());
            // Exact native fixture order, not merely Map equality or an SNBT
            // renderer that builds another HashMap.
            eq(List.copyOf(expected.children().keySet()),List.copyOf(values.packed().children().keySet()));
            var expectedRows=(CompoundTag)expected.children().get("sequences");
            var actualRows=(CompoundTag)values.packed().children().get("sequences");
            eq(List.copyOf(expectedRows.children().keySet()),List.copyOf(actualRows.children().keySet()));
        }
        // Extra values test Codec.INT/LONG/BOOL, not NumericTag.*Value.
        var numeric=SavedRandomSequences.load(42,Optional.of(new CompoundTag(Map.of(
                "salt",new DoubleTag(-1.99),"include_world_seed",new FloatTag(-0f),
                "include_sequence_id",new DoubleTag(Double.NaN),"sequences",new CompoundTag(Map.of(
                        "a",new CompoundTag(Map.of("source",new ListTag(6,List.of(new DoubleTag(-1.9),new DoubleTag(2.9))))),
                        "b",new CompoundTag(Map.of("source",new ByteArrayTag(new byte[]{-4,5}))),
                        "..:bad",new CompoundTag(Map.of("source",new LongArrayTag(new long[]{5,6}))),
                        "",new CompoundTag(Map.of("source",new LongArrayTag(new long[]{7,8})))))))),ignored->{});
        eq(ChunkSidecarNbt.snbt("{include_world_seed:0b,salt:-1,sequences:{\"minecraft:a\":{source:[L;-1L,2L]},\"minecraft:b\":{source:[L;-4L,5L]},\"minecraft:\":{source:[L;7L,8L]}}}"),numeric.packed());
        assert !numeric.dirty();
        // The entire source list must be numeric, even after the first two values.
        var badTail=ChunkSidecarNbt.mixedList(List.of(new IntTag(1),new IntTag(2),new StringTag("bad tail")));
        var tail=SavedRandomSequences.load(42,Optional.of(new CompoundTag(Map.of("salt",new IntTag(1),"sequences",
                new CompoundTag(Map.of("a",new CompoundTag(Map.of("source",badTail))))))),ignored->{});
        eq(ChunkSidecarNbt.snbt("{salt:1,sequences:{}}"),tail.packed());
        assert !tail.dirty();
    }
    private static void write(Path file,String data)throws Exception{
        Files.createDirectories(file.getParent());
        var tag=new CompoundTag(Map.of("DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION),
                "data",ChunkSidecarNbt.snbt(data),"fixture:root",new StringTag("keep")));
        try(var zip=new GZIPOutputStream(Files.newOutputStream(file))){
            zip.write(NbtCodec.writeNamed(new Named("partial sequences",tag)));
        }
    }
    private static CompoundTag data(Path file)throws Exception{
        var doc=WorldTimeFiles.document(WorldTimeFiles.Image.capture(file));
        eq("partial sequences",doc.name());
        var root=(CompoundTag)doc.tag();
        eq(new StringTag("keep"),root.children().get("fixture:root"));
        return (CompoundTag)root.children().get("data");
    }
    public static void main(String[] args)throws Exception{
        vectors();
        var scratch=Files.createTempDirectory("stock-partial-sequence");
        try{
            var world=Files.createDirectory(scratch.resolve("world"));
            var logs=Files.createDirectory(scratch.resolve("logs"));
            SavedWorldStartTest.setUp(world);
            var file=world.resolve(FILE);write(file,MIXED);
            var before=Files.readAllBytes(file);
            var expected=SavedRandomSequences.load(42,Optional.of(ChunkSidecarNbt.snbt(PACKED)),ignored->{});
            byte[] after;
            try(var owner=SavedWorldStart.openWithRescueJournal(world,logs,"world",16L<<20)){
                var sequences=owner.prepareStockRandomSequences();
                eq(expected.packed(),sequences.values().packed());
                assert !sequences.values().dirty();
                sequences.checkpoint();assert Arrays.equals(before,Files.readAllBytes(file));
                owner.rescueTick(82);
                // Real named sequence owner advances a retained partial and
                // a retained duplicate winner; only its dirty save repairs.
                eq(expected.draw("f",97),sequences.values().draw("f",97));
                eq(expected.draw("j",113),sequences.values().draw("j",113));
                sequences.checkpoint();assert !sequences.values().dirty();
                eq(expected.packed(),data(file));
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
                var sequences=owner.prepareStockRandomSequences();
                assert !sequences.values().dirty();
                eq(expected.packed(),sequences.values().packed());
                eq(expected.draw("f",97),sequences.values().draw("f",97));
            }
            // A missing required field is native fresh+dirty. It doesn't
            // rewrite at load, only after the real owner executes checkpoint.
            write(file,"{sequences:{lost:{source:[L;1L,2L]}}}");
            before=Files.readAllBytes(file);
            try(var owner=SavedWorldStart.open(world)){
                var sequences=owner.prepareStockRandomSequences();
                assert sequences.values().dirty();
                eq(ChunkSidecarNbt.snbt(FRESH),sequences.values().packed());
                assert Arrays.equals(before,Files.readAllBytes(file));
                sequences.checkpoint();
                assert !sequences.values().dirty();
                eq(ChunkSidecarNbt.snbt(FRESH),data(file));
            }
            System.out.println("stock partial random sequences: 11 source diagnostic/state vectors, numeric and invalid-tail semantics, physical dirty/journal/cold recovery");
        }finally{try(var paths=Files.walk(scratch)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}
