package calcite.world;

import calcite.runtime.StockDataCommands;
import calcite.runtime.StockStoragePathTest;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlayChatPresentation;

import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;

public final class StockStoragePrimitiveOwnerTest {
    private static final String KEY="data/fixture/command_storage.dat";
    private static final String PREFIX="data modify storage fixture:one ";
    private static final String OK="commands.data.storage.modified",NO="commands.data.merge.failed";
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static String feedback(StockDataCommands storage,String cmd)throws Exception{
        var out=storage.execute(cmd,4,true).orElseThrow(()->new AssertionError("refused "+cmd));
        var tag=(CompoundTag)PlayChatPresentation.decodeSystem(out.getFirst()).content();
        if(tag.children().get("extra") instanceof ListTag l)tag=(CompoundTag)l.elements().getFirst();
        return ((StringTag)tag.children().get("translate")).value();
    }
    private static CompoundTag physical(Path file)throws Exception{
        var root=(CompoundTag)WorldTimeFiles.document(WorldTimeFiles.Image.capture(file)).tag();
        var data=(CompoundTag)root.children().get("data");
        return (CompoundTag)((CompoundTag)data.children().get("contents")).children().get("one");
    }
    private static final class Run{
        final StockDataCommands storage;final SavedWorldStart owner;final Path file,journal;
        final MessageDigest digest;int turn,batches;
        Run(StockDataCommands storage,SavedWorldStart owner,Path file,Path journal,MessageDigest digest){
            this.storage=storage;this.owner=owner;this.file=file;this.journal=journal;this.digest=digest;
        }
        void command(String cmd,String key,boolean changed,Map<String,Tag> expected)throws Exception{
            owner.rescueTick(++turn);byte[] before=Files.readAllBytes(file);
            eq(feedback(storage,cmd),key);byte[] after=Files.readAllBytes(file);
            eq(Arrays.equals(before,after),!changed);if(changed)batches++;
            eq(physical(file),new CompoundTag(expected));digest.update(after);
            if(Files.exists(journal)){
                var frames=RescueJournalFrames.read(Files.readAllBytes(journal));
                eq(frames.problem(),null);eq(frames.torn(),0);eq(frames.batches().size(),batches);
                if(batches>0)eq(Arrays.equals(frames.batches().getLast().records().getFirst().payload(),after),true);
            }else eq(batches,0);
        }
    }
    public static void main(String[] args)throws Exception{
        var scratch=Files.createTempDirectory("storage-primitive-owner");
        try{
            var world=Files.createDirectory(scratch.resolve("world"));SavedWorldStartTest.setUp(world);
            var rescue=Files.createDirectory(scratch.resolve("rescue"));Path file=world.resolve(KEY),journal=rescue.resolve("journal-1.bin");
            int n=8192;byte[] bytes=new byte[n];int[] ints=new int[n];long[] longs=new long[n];
            for(int i=0;i<n;i++){bytes[i]=(byte)i;ints[i]=i;longs[i]=i;}
            var expected=new LinkedHashMap<String,Tag>();
            expected.put("bytes",new ByteArrayTag(bytes));expected.put("ints",new IntArrayTag(ints));expected.put("longs",new LongArrayTag(longs));
            expected.put("sources",StockStoragePathTest.tag("[\"skip\",7s,8L]"));
            WorldTimeFiles.writeSavedData(WorldTimeFiles.Image.capture(file),
                    new CompoundTag(Map.of("contents",new CompoundTag(Map.of("one",new CompoundTag(expected))))),ignored->{});
            var digest=MessageDigest.getInstance("SHA-256");int count,batches;
            try(var owner=SavedWorldStart.openWithRescueJournal(world,rescue,"world",8L<<20)){
                var storage=new StockDataCommands(world);storage.bind(owner);var run=new Run(storage,owner,file,journal,digest);
                bytes[0]=(byte)255;expected.put("bytes",new ByteArrayTag(bytes));
                run.command(PREFIX+"bytes[0] set value 255",OK,true,expected);
                run.command(PREFIX+"bytes[0] set value -1",OK,false,expected);
                run.command(PREFIX+"bytes[0] set value -1b",NO,false,expected);
                ints[n-1]=(int)1234567890123L;expected.put("ints",new IntArrayTag(ints));
                run.command(PREFIX+"ints[-1] set value 1234567890123L",OK,true,expected);
                Arrays.fill(longs,-2L);expected.put("longs",new LongArrayTag(longs));
                run.command(PREFIX+"longs[] set value -1.25d",OK,true,expected);
                var expanded=Arrays.copyOf(bytes,n+2);expanded[n-1]=7;expanded[n]=8;expanded[n+1]=bytes[n-1];
                bytes=expanded;expected.put("bytes",new ByteArrayTag(bytes));
                run.command(PREFIX+"bytes insert -2 from storage fixture:one sources[]",OK,true,expected);
                bytes=Arrays.copyOf(bytes,bytes.length-1);expected.put("bytes",new ByteArrayTag(bytes));
                run.command("data remove storage fixture:one bytes[-1]",OK,true,expected);
                ints=new int[0];expected.put("ints",new IntArrayTag(ints));
                run.command("data remove storage fixture:one ints[]",OK,true,expected);
                run.command(PREFIX+"ints[] set value \"no\"",OK,false,expected);
                ints=new int[]{2};expected.put("ints",new IntArrayTag(ints));
                run.command(PREFIX+"ints[] set value 2s",OK,true,expected);
                longs=Arrays.copyOf(longs,n+1);longs[n]=bytes[bytes.length-1];expected.put("longs",new LongArrayTag(longs));
                run.command(PREFIX+"longs append from storage fixture:one bytes[-1]",OK,true,expected);
                run.command(PREFIX+"bytes[0] merge value {x:1}","commands.data.modify.expected_object",false,expected);
                run.command(PREFIX+"bytes insert 2147483647 value 3","commands.data.modify.invalid_index",false,expected);
                run.command(PREFIX+"bytes insert 2147483647 value \"ignored\"",NO,false,expected);
                run.command("data remove storage fixture:one bytes[].missing",NO,false,expected);
                count=run.turn;batches=run.batches;
            }
            try(var cold=SavedWorldStart.openWithRescueJournal(world,rescue,"world",8L<<20)){
                eq(physical(file),new CompoundTag(expected));var storage=new StockDataCommands(world);storage.bind(cold);
                eq(feedback(storage,"data get storage fixture:one ints[-1]"),"commands.data.storage.query");
            }
            System.out.println(count+" actual primitive-array commands; "+batches+" exact durable journal batches and cold reopen; digest "+HexFormat.of().formatHex(digest.digest()));
        }finally{
            try(var walk=Files.walk(scratch)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}
        }
    }
}
