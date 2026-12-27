package calcite.runtime;

import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlayScoreboardPackets.SetScore;
import calcite.world.*;
import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermission;
import java.security.MessageDigest;
import java.util.*;

/** Native add_for on the actual exclusive ordinary scoreboard owner. */
public final class StockDeathScoreOwnerTest {
    private static final String KEY="data/minecraft/scoreboard.dat",H="Alice";
    private static final UUID ID=new UUID(0,1);
    private static final PreparedCohortService.CommandAccess SILENT=new PreparedCohortService.CommandAccess(){
        public boolean give(List<UUID> ids,ScalarItemStacks.Stack stack,int count){throw new AssertionError();}
        public void broadcast(List<byte[]> packets){}
    };
    private static StringTag str(String s){return new StringTag(s);}
    private static CompoundTag table(Object... pairs){
        var map=new HashMap<String,Tag>();for(int i=0;i<pairs.length;i+=2)map.put((String)pairs[i],(Tag)pairs[i+1]);return new CompoundTag(map);
    }
    private static final Tag DISPLAY=table("text",str(H),"click_event",table("action",str("suggest_command"),"command",str("/tell Alice ")),
            "hover_event",table("action",str("show_entity"),"id",str("minecraft:player"),"uuid",new IntArrayTag(new int[]{0,0,0,1}),"name",str(H)),
            "insertion",str(H));
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static void command(StockScoreboardCommands board,String text)throws IOException{
        if(board.execute(text,2,true,null,List.of(),SILENT).isEmpty())throw new AssertionError(text);
    }
    private static void check(MessageDigest digest,List<byte[]> raw,int first,int follow)throws Exception{
        List<SetScore> expected=List.of(new SetScore(H,"first",first,Optional.empty(),Optional.empty()),
                new SetScore(H,"follow",follow,Optional.of(DISPLAY),Optional.empty()));
        eq(raw.size(),expected.size());
        for(int i=0;i<expected.size();i++){
            eq(PlayScoreboardPackets.decode(raw.get(i)),expected.get(i));
            eq(Arrays.equals(raw.get(i),expected.get(i).encode()),true);
            digest.update(raw.get(i));
        }
    }
    private static void value(SavedWorldStart save,String objective,int expected)throws IOException{
        eq(save.scoreReader().score(H,objective),OptionalInt.of(expected));
    }
    public static void main(String[] args)throws Exception{
        Path root=Files.createTempDirectory("stock-death-score");
        try{
            Path world=Files.createDirectory(root.resolve("world")),logs=Files.createDirectory(root.resolve("logs"));
            SavedWorldStartTest.setUp(world);Path file=world.resolve(KEY);byte[] finalBytes;
            var digest=MessageDigest.getInstance("SHA-256");
            try(var save=SavedWorldStart.openWithRescueJournal(world,logs,"world",8L<<20)){
                var board=StockScoreboardCommands.open(save);int tick=0;
                eq(board.recordStockDeath(ID,H),List.of());eq(Files.exists(file),false);
                for(String line:List.of("objectives add first deathCount","objectives add hidden deathCount","objectives add follow deathCount",
                        "objectives add unrelated dummy","objectives setdisplay sidebar first","objectives setdisplay list follow",
                        "players set Alice first 2147483647","players set Alice hidden 5","objectives modify follow displayautoupdate true")){
                    save.rescueTick(++tick);command(board,"scoreboard "+line);
                }
                save.rescueTick(++tick);
                check(digest,board.recordStockDeath(ID,H),Integer.MIN_VALUE,1);
                value(save,"first",Integer.MIN_VALUE);value(save,"hidden",6);value(save,"follow",1);
                eq(save.scoreReader().score(H,"unrelated"),OptionalInt.empty());
                byte[] before=Files.readAllBytes(file);
                if(Files.getFileStore(file).supportsFileAttributeView("posix")){
                    var mode=Files.getPosixFilePermissions(file);
                    try{
                        Files.setPosixFilePermissions(file,Set.of(PosixFilePermission.OWNER_READ));
                        if(!Files.isWritable(file)){
                            save.rescueTick(++tick);
                            try{board.recordStockDeath(ID,H);throw new AssertionError("readonly death score accepted");}
                            catch(IOException expected){}
                            eq(Arrays.equals(before,Files.readAllBytes(file)),true);
                            value(save,"first",Integer.MIN_VALUE);value(save,"hidden",6);value(save,"follow",1);
                        }
                    }finally{Files.setPosixFilePermissions(file,mode);}
                }
                save.rescueTick(++tick);
                check(digest,board.recordStockDeath(ID,H),Integer.MIN_VALUE+1,2);
                value(save,"first",Integer.MIN_VALUE+1);value(save,"hidden",7);value(save,"follow",2);
                // No new holder, permission or unrelated objective arises.
                eq(save.scoreReader().score("Steve","first"),OptionalInt.empty());
                StockStorageLootJournalWitness.verifyKey(logs,file,KEY,11);
                finalBytes=Files.readAllBytes(file);
            }
            try(var save=SavedWorldStart.open(world)){
                value(save,"first",Integer.MIN_VALUE+1);value(save,"hidden",7);value(save,"follow",2);
                eq(Arrays.equals(finalBytes,Files.readAllBytes(file)),true);
            }
            System.out.println("CAL-164 native stock deathCount: 4 exact tracked score bodies, hidden increments, wrapping/fresh display, 11 journal records, readonly rollback and cold SHA "+HexFormat.of().formatHex(digest.digest()));
        }finally{try(var files=Files.walk(root)){for(Path p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
