package calcite.runtime;

import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermission;
import java.util.*;

/** Native UUID alias come/leave on actual stock scoreboard transactions. */
public final class StockScoreboardUuidIndexOwnerTest {
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static final UUID ID=UUID.fromString("0000000a-000b-000c-000d-00000000000e");
    private static final UUID OTHER=UUID.fromString("00000001-0002-0003-0004-000000000005");
    private static final String ALIAS="a-b-c-d-e",UPPER=ID.toString().toUpperCase(Locale.ROOT);
    private static CompoundTag score(String holder){return new CompoundTag(Map.of("Name",new StringTag(holder),"Objective",new StringTag("score"),"Score",new IntTag(4)));}
    private static final PreparedCohortService.CommandAccess SILENT=new PreparedCohortService.CommandAccess(){
        public boolean give(List<UUID> ids,ScalarItemStacks.Stack s,int count){throw new AssertionError();}
        public void broadcast(List<byte[]> packets){}
    };
    public static void main(String[] args)throws Exception{
        for(String name:List.of(ID.toString(),ALIAS,UPPER,"+a-+b-+c-+d-+e","Ａ-Ｂ-Ｃ-Ｄ-Ｅ"))eq(StockScoreboardUuidIndex.parse(name),ID);
        for(String name:List.of("a-b-c-d","a-b-c-d-e-f","a-b-c-d-","a-b-c-d-++e","a-b-c-d-8000000000000000","a-b-c-d-g","0000000000000000000000000000000000000"))eq(StockScoreboardUuidIndex.parse(name),null);
        var temp=Files.createTempDirectory("stock-score-uuid-index");
        try{
            Path root=temp.resolve("world");Files.createDirectories(root);calcite.world.SavedWorldStartTest.setUp(root);var boardFile=StockCommandFiles.directory(root).resolve("scoreboard.dat");
            var objective=new CompoundTag(Map.of("Name",new StringTag("score"),"DisplayName",new StringTag("score")));
            var team=new CompoundTag(Map.of("Name",new StringTag("red"),"Players",new ListTag(8,List.of(new StringTag(ID.toString()),new StringTag(ALIAS),new StringTag(OTHER.toString())))));
            List<Tag> rows=List.of(score(ID.toString()),score(UPPER));
            StockCommandFiles.write(boardFile,StockCommandFiles.root(new CompoundTag(Map.of("Objectives",new ListTag(10,List.of(objective)),
                    "PlayerScores",new ListTag(10,rows),"DisplaySlots",new CompoundTag(Map.of("sidebar",new StringTag("score"))),"Teams",new ListTag(10,List.of(team))))));
            try(var save=SavedWorldStart.open(root)){
            var board=StockScoreboardCommands.open(save);
            eq(board.stockUuidStamp(),4L);eq(board.stockUuidNames(ID),3);eq(board.stockUuidNames(OTHER),1);
            eq(board.hasStockDestroyedHolder(ID),true);eq(board.hasStockDestroyedHolder(UUID.randomUUID()),false);
            // Team-only rejoin through existing wildcard score holders only
            // where actual names are already owned; score membership prevents
            // spuriously double-counting the canonical and uppercase name.
            board.execute("team join red *",2,false,null,List.of(),SILENT).orElseThrow();
            eq(board.stockUuidStamp(),4L);eq(board.stockUuidNames(ID),3);
            byte[] prior=Files.readAllBytes(boardFile);
            var mode=Files.getPosixFilePermissions(boardFile);
            try{
                Files.setPosixFilePermissions(boardFile,Set.of(PosixFilePermission.OWNER_READ));
                try{board.execute("team empty red",2,false,null,List.of(),SILENT);throw new AssertionError("physical refusal");}
                catch(java.io.IOException expected){}
                eq(board.stockUuidStamp(),4L);eq(board.stockUuidNames(ID),3);eq(board.stockUuidNames(OTHER),1);
                eq(Arrays.equals(Files.readAllBytes(boardFile),prior),true);
            }finally{Files.setPosixFilePermissions(boardFile,mode);}
            board.execute("team empty red",2,false,null,List.of(),SILENT).orElseThrow();
            eq(board.stockUuidStamp(),6L);eq(board.stockUuidNames(ID),2);eq(board.stockUuidNames(OTHER),0);
            // Actual non-player removal queue only clears canonical names,
            // not another spelling of the same UUID or a player-name alias.
            eq(board.finishStockDestroyedHolder(ID).size(),1);eq(board.stockUuidStamp(),7L);
            eq(board.stockUuidNames(ID),1);eq(board.hasStockDestroyedHolder(ID),false);
            eq(board.finishStockDestroyedHolder(ID),List.of());eq(board.stockUuidStamp(),7L);
            // Retained holder membership is removed even if the physical
            // score was already erased by objective removal.
            board.execute("scoreboard objectives remove score",2,false,null,List.of(),SILENT).orElseThrow();
            eq(board.stockUuidStamp(),7L);eq(board.stockUuidNames(ID),1);
            board.execute("scoreboard players reset *",2,false,null,List.of(),SILENT).orElseThrow();
            eq(board.stockUuidStamp(),8L);eq(board.stockUuidNames(ID),0);
            }
            try(var save=SavedWorldStart.open(root)){
                var reopened=StockScoreboardCommands.open(save);eq(reopened.stockUuidStamp(),0L);eq(reopened.stockUuidNames(ID),0);
            }
            System.out.println("native UUID parser aliases, ordered score/team membership stamps, physical failure rollback and cold cleanup");
        }finally{try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
