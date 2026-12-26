package calcite.world;

import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.zip.GZIPOutputStream;

/** CAL-1305 native saved timer partial; callbacks are observed references, not executed. */
public final class StockPartialScheduledFunctionsTest {
    private static final String FILE="data/minecraft/scheduled_events.dat";
    private static final String PREFIX="Failed to parse saved data for 'SavedDataType[minecraft:scheduled_events]': ";
    private static final String MIXED="""
            {events:[{callback:{id:"rig:a",type:"minecraft:function"},id:"rig:a",trigger_time:5L},{callback:{id:"rig:b",type:"minecraft:timer"},id:"rig:b",trigger_time:6L},{id:7,trigger_time:"x"},5,{callback:{id:"rig:c",type:"minecraft:function_tag"},id:"#rig:c",trigger_time:4L}]}
            """.trim();
    private static final String PACKED="""
            {events:[{callback:{id:"rig:c",type:"minecraft:function_tag"},id:"#rig:c",trigger_time:4L},{callback:{id:"rig:a",type:"minecraft:function"},id:"rig:a",trigger_time:5L}]}
            """.trim();
    private static final String ERRORS="Not a map: 5; No key callback in MapLike[{id:7,trigger_time:\"x\"}]; Not a string; Not a number; Unknown element id: minecraft:timer";
    private static final StringTag EXTRA=new StringTag("opaque schedule root");

    private static void eq(Object want,Object got){
        if(!Objects.equals(want,got))throw new AssertionError("expected "+want+", got "+got);
    }
    private static SavedScheduledFunctions load(String snbt,List<String> logs){
        return SavedScheduledFunctions.load(Optional.of(ChunkSidecarNbt.snbt(snbt)),logs::add);
    }
    private static List<String> due(SavedScheduledFunctions queue,long now){
        var out=new ArrayList<String>();
        queue.runDue(now,ref->out.add((ref.kind()==SavedScheduledFunctions.Kind.FUNCTION_TAG?"#":"")+ref.id()));
        return out;
    }
    private static void vectors(){
        var logs=new ArrayList<String>();
        assert SavedScheduledFunctions.load(Optional.empty(),logs::add).dirty()&&logs.isEmpty();
        // Native test/scheduled.calx: missing required field makes fresh.
        var missing=load("{}",logs);assert missing.dirty();
        eq(List.of(PREFIX+"No key events in MapLike[{}]"),logs);
        eq(ChunkSidecarNbt.snbt("{events:[]}"),missing.packed());
        logs.clear();
        var wrong=load("{events:5}",logs);assert wrong.dirty();
        eq(List.of(PREFIX+"Not a list: 5"),logs);
        logs.clear();
        var empty=load("{events:[]}",logs);assert !empty.dirty()&&logs.isEmpty();
        // Exact pinned source message and the two valid siblings.
        var partial=load(MIXED,logs);assert partial.dirty();
        eq(List.of(PREFIX+ERRORS),logs);
        eq(ChunkSidecarNbt.snbt(PACKED),partial.packed());
        eq(PACKED,ChunkSidecarNbt.render(partial.packed(),false));
        eq(List.of("#rig:c","rig:a"),due(partial,10));
        eq(1,partial.remove("#rig:c")); // overdue name's time still lingers.
        eq(1,partial.remove("rig:a"));
        eq(List.of(),due(partial,100));
        // Native all-invalid list has no valid scheduled events and stays clean.
        logs.clear();var none=load("{events:[5]}",logs);
        assert !none.dirty();
        eq(List.of(PREFIX+"Not a map: 5"),logs);
        // A callback's type is checked before its id. It uses raw parse
        // diagnostics, not Identifier.CODEC's outer error wrapper.
        logs.clear();var badName=load("{events:[{trigger_time:1L,id:\"x\",callback:{type:\"Bad\",id:8}}]}",logs);
        assert !badName.dirty();
        eq(List.of(PREFIX+"Non [a-z0-9/._-] character in path of location: minecraft:Bad"),logs);
        // Complete valid rows still canonicalize IDs, truncate Codec.LONG
        // fractional trigger times, and keep first same-name/time duplicate.
        logs.clear();var same=load("""
                {events:[{trigger_time:5.9d,id:"same",callback:{type:"function",id:"first"}},
                {trigger_time:5L,id:"same",callback:{type:"function",id:"second"}},
                {trigger_time:5L,id:"next",callback:{type:":function",id:":third"}}]}
                """,logs);
        assert same.dirty()&&logs.isEmpty();
        eq(List.of(),due(same,4));eq(List.of("minecraft:first","minecraft:third"),due(same,5));
        // Preview refuses every malformed row rather than converting an
        // unreadable schedule to an empty runnable queue.
        for(String malformed:List.of("{}",MIXED,"{events:[5]}")){
            try{SavedScheduledFunctions.loadStrict(Optional.of(ChunkSidecarNbt.snbt(malformed)));
                throw new AssertionError("preview accepted malformed schedule");}
            catch(IllegalArgumentException expected){}
        }
    }
    private static void write(Path path,String text)throws Exception{
        Files.createDirectories(path.getParent());
        var envelope=new CompoundTag(Map.of("DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION),
                "data",ChunkSidecarNbt.snbt(text),"fixture:root",EXTRA));
        try(var zip=new GZIPOutputStream(Files.newOutputStream(path))){
            zip.write(NbtCodec.writeNamed(new Named("partial schedule",envelope)));
        }
    }
    private static CompoundTag packed(Path path)throws Exception{
        var doc=WorldTimeFiles.document(WorldTimeFiles.Image.capture(path));
        eq("partial schedule",doc.name());
        var root=(CompoundTag)doc.tag();eq(EXTRA,root.children().get("fixture:root"));
        return (CompoundTag)root.children().get("data");
    }
    public static void main(String[] args)throws Exception{
        vectors();
        var scratch=Files.createTempDirectory("stock-partial-schedule");
        try{
            var world=Files.createDirectory(scratch.resolve("world"));
            var logs=Files.createDirectory(scratch.resolve("logs"));
            SavedWorldStartTest.setUp(world);
            var file=world.resolve(FILE);
            // A malformed list with nothing valid remains unchanged at the
            // actual save even when explicitly checkpointed.
            write(file,"{events:[5]}");byte[] wrong=Files.readAllBytes(file);
            try(var owner=SavedWorldStart.open(world)){
                var schedule=owner.prepareStockFunctionSchedule();
                assert !schedule.events().dirty()&&schedule.events().ids().isEmpty();
                schedule.checkpoint();assert Arrays.equals(wrong,Files.readAllBytes(file));
            }
            // Actual pose-only preview still refuses all malformed
            // schedules before returning a clock snapshot, with no writes.
            try(var owner=SavedWorldStart.openWithPlayerPoseContinuity(world)){
                try{owner.localClockStart();throw new AssertionError("preview tolerated malformed schedule");}
                catch(IOException refused){eq("invalid saved function schedule",refused.getMessage());}
            }
            assert Arrays.equals(wrong,Files.readAllBytes(file));
            write(file,"{events:[]}");
            try(var owner=SavedWorldStart.openWithPlayerPoseContinuity(world)){owner.localClockStart();}

            write(file,MIXED);byte[] before=Files.readAllBytes(file),after;
            try(var owner=SavedWorldStart.openWithRescueJournal(world,logs,"world",16L<<20)){
                var schedule=owner.prepareStockFunctionSchedule();
                assert schedule.events().dirty();
                eq(Set.of("rig:a","#rig:c"),schedule.events().ids());
                assert Arrays.equals(before,Files.readAllBytes(file));
                owner.rescueTick(83);schedule.checkpoint();
                assert !schedule.events().dirty();
                eq(ChunkSidecarNbt.snbt(PACKED),packed(file));
                after=Files.readAllBytes(file);
                var journal=RescueJournalFrames.read(Files.readAllBytes(logs.resolve("journal-1.bin")));
                assert journal.problem()==null&&journal.torn()==0&&journal.batches().size()==1;
                var batch=journal.batches().getFirst();assert batch.tick()==83&&batch.records().size()==1;
                var record=batch.records().getFirst();eq(FILE,record.key());
                assert Arrays.equals(after,record.payload());
            }
            Files.write(file,before);
            try(var owner=SavedWorldStart.openWithRescueJournal(world,logs,"world",16L<<20)){
                assert Arrays.equals(after,Files.readAllBytes(file));
                var schedule=owner.prepareStockFunctionSchedule();
                // No dispatcher/command/guest is invoked: verify native
                // ordered callback references on physical recovery alone.
                eq(List.of(),due(schedule.events(),3));
                eq(List.of("#rig:c","rig:a"),due(schedule.events(),5));
            }
            write(file,"{}");before=Files.readAllBytes(file);
            try(var owner=SavedWorldStart.open(world)){
                var schedule=owner.prepareStockFunctionSchedule();assert schedule.events().dirty();
                assert Arrays.equals(before,Files.readAllBytes(file));
                schedule.checkpoint();eq(ChunkSidecarNbt.snbt("{events:[]}"),packed(file));
            }
            System.out.println("stock partial schedules: native CAL-1305 exact mixed/error/order vectors; strict local clock preview, ordinary dirty save, byte-exact journal and cold recovery");
        }finally{try(var paths=Files.walk(scratch)){for(var path:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(path);}}
    }
}
