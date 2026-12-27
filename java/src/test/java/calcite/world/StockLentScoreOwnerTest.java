package calcite.world;

import calcite.runtime.PreparedCohortService;
import calcite.runtime.StockScoreboardCommands;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks;
import java.lang.management.ManagementFactory;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;

/** Actual committed score reader with a large physically saved scoreboard. */
public final class StockLentScoreOwnerTest {
    private static final int HOLDERS=4096;
    private static final String KEY="data/minecraft/scoreboard.dat";
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static final PreparedCohortService.CommandAccess ACCESS=new PreparedCohortService.CommandAccess(){
        public boolean give(List<UUID> ids,ScalarItemStacks.Stack stack,int count){throw new AssertionError();}
        @Override public void broadcast(List<byte[]> packets){}
    };
    private static String h(int n){return "#holder"+n;}
    private static CompoundTag row(Object... pairs){
        var fields=new LinkedHashMap<String,Tag>();
        for(int i=0;i<pairs.length;i+=2)fields.put((String)pairs[i],(Tag)pairs[i+1]);return new CompoundTag(fields);
    }
    private static CompoundTag fixture(){
        var objectives=new ArrayList<Tag>();var scores=new ArrayList<Tag>();
        for(String o:List.of("a","b","c"))objectives.add(row("Name",new StringTag(o),"DisplayName",new StringTag(o),"CriteriaName",new StringTag("dummy")));
        for(int i=0;i<HOLDERS;i++)for(String o:List.of("a","b","c"))scores.add(row("Name",new StringTag(h(i)),"Objective",new StringTag(o),"Score",new IntTag(i+1)));
        return row("Objectives",new ListTag(10,objectives),"PlayerScores",new ListTag(10,scores));
    }
    private static void run(StockScoreboardCommands board,String command)throws Exception{
        eq(board.execute(command,2,true,null,List.of(),ACCESS).isPresent(),true);
    }
    private static void check(SavedWorldStart.ScoreReader lens,int edited,int value,boolean removed)throws Exception{
        for(int i=0;i<HOLDERS;i++){
            eq(lens.score(h(i),"a"),OptionalInt.of(i==edited?value:i+1));
            eq(lens.score(h(i),"b"),removed&&i==123?OptionalInt.empty():OptionalInt.of(i+1));
            eq(lens.score(h(i),"c"),OptionalInt.of(i+1));
        }
    }
    public static void main(String[] args)throws Exception{
        var mx=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();
        if(!mx.isThreadAllocatedMemoryEnabled())mx.setThreadAllocatedMemoryEnabled(true);
        long thread=Thread.currentThread().threadId(),allocated=0;
        var temp=Files.createTempDirectory("stock-lent-score-owner");
        try{
            Path root=Files.createDirectory(temp.resolve("world")),logs=Files.createDirectory(temp.resolve("rescue"));
            SavedWorldStartTest.setUp(root);Path file=root.resolve(KEY);
            WorldTimeFiles.writeSavedData(WorldTimeFiles.Image.capture(file),fixture(),ignored->{});
            int edited=HOLDERS/2;byte[] last;
            try(var owner=SavedWorldStart.openWithRescueJournal(root,logs,"world",64L<<20)){
                var lens=owner.scoreReader();var board=StockScoreboardCommands.open(owner);
                check(lens,edited,edited+1,false);
                // Same physical owner, identical operations; measure only
                // allocation of the first score read after each committed
                // change, excluding command serialization and journal I/O.
                for(int i=0;i<10;i++){
                    owner.rescueTick(i+1);int value=-900-i;
                    run(board,"scoreboard players set "+h(edited)+" a "+value);
                    long start=mx.getThreadAllocatedBytes(thread);
                    var got=lens.score(h(edited),"a");
                    long used=mx.getThreadAllocatedBytes(thread)-start;
                    eq(got,OptionalInt.of(value));
                    if(i>=4)allocated+=used;
                }
                check(lens,edited,-909,false);
                owner.rescueTick(11);run(board,"scoreboard players reset "+h(123)+" b");
                check(lens,edited,-909,true);
                owner.rescueTick(12);run(board,"team add t");
                check(lens,edited,-909,true);
                owner.rescueTick(13);run(board,"team join t "+h(edited));
                check(lens,edited,-909,true);
                owner.rescueTick(14);run(board,"scoreboard objectives remove c");
                for(int i=0;i<HOLDERS;i++)eq(lens.score(h(i),"c"),OptionalInt.empty());
                last=Files.readAllBytes(file);
                StockStorageLootJournalWitness.verifyKey(logs,file,KEY,14);
            }
            try(var owner=SavedWorldStart.open(root)){
                var lens=owner.scoreReader();
                for(int i=0;i<HOLDERS;i++){
                    eq(lens.score(h(i),"a"),OptionalInt.of(i==edited?-909:i+1));
                    eq(lens.score(h(i),"b"),i==123?OptionalInt.empty():OptionalInt.of(i+1));
                    eq(lens.score(h(i),"c"),OptionalInt.empty());
                }
                eq(Arrays.equals(last,Files.readAllBytes(file)),true);
            }
            System.out.println("12288 physical score rows, 14 exact journal records and cold; 6 measured committed refreshes after 4 warmups allocated "+allocated+" bytes; file SHA256 "+HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(last)));
        }finally{
            try(var walk=Files.walk(temp)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}
        }
    }
}
