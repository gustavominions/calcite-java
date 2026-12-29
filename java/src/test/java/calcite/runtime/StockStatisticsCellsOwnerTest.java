package calcite.runtime;

import calcite.wire.PlayStatsPackets;
import calcite.world.StockItemData;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;

/** Actual native stat counter, scored/order and wire/file witnesses through the existing stock owner. */
public final class StockStatisticsCellsOwnerTest {
    private static final String CUSTOM="minecraft:custom";
    private static void eq(Object expected,Object got){if(!Objects.equals(expected,got))throw new AssertionError(expected+" != "+got);}
    private static String hex(byte[] bytes){return HexFormat.of().formatHex(bytes);}
    private static String counts(List<PlayerStatistics.Count> rows){
        return String.join(",",rows.stream().map(c->c.type()+"="+c.value()+"="+c.count()).toList());
    }
    private static String scores(List<PlayerStatistics.ScoreChange> rows){
        return String.join(",",rows.stream().map(c->c.stat()+"="+c.increment().map(String::valueOf).orElse("-")).toList());
    }
    private static void refuse(Runnable action){try{action.run();throw new AssertionError("invalid statistic accepted");}catch(IllegalArgumentException expected){}}
    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("stock-statistics-cells");
        try{
            var files=new PlayerStatisticsFiles(root);UUID player=null;PlayerStatistics stats=null;StockPlayInventoryOwner inventory=null;
            List<PlayerStatistics.Count> detached=List.of();String detachedText="";
            int rows=0,awards=0,callbacks=0,packets=0,saved=0,live=0;var physical=new ArrayList<String>();
            try(var input=Objects.requireNonNull(StockStatisticsCellsOwnerTest.class.getResourceAsStream("stock-statistics-cells-native.tsv"))){
                for(String line:new String(input.readAllBytes(),StandardCharsets.UTF_8).split("\n")){
                    String[] f=line.split("\t",-1);rows++;
                    try{
                        switch(f[0]){
                            case "n" -> {
                                boolean scoring=Boolean.parseBoolean(f[1]);player=new UUID(0,scoring?2:1);
                                stats=new PlayerStatistics(scoring);inventory=new StockPlayInventoryOwner(null,0,()->true);inventory.bindStatistics(stats);
                                var before=stats.saveJson();var current=stats;
                                refuse(()->current.awardCustom("not_a_stock_stat",1));
                                refuse(()->current.set(CUSTOM,"minecraft:not_a_stock_stat",2));
                                refuse(()->current.award("minecraft:used","minecraft:not_a_stock_item",2));
                                eq(before,current.saveJson());eq(List.of(),current.takeScored());eq(List.of(),current.takeDirty());
                            }
                            case "s" -> stats.set(f[1],f[2],Integer.parseInt(f[3]));
                            case "a" -> {
                                int by=Integer.parseInt(f[3]);
                                // These are the actual admitted inventory-owner award calls; all
                                // other native trace operations use the same bound stats counter.
                                if(f[1].equals("minecraft:mined")&&by==1){inventory.countMined(f[2]);live++;}
                                else if(f[1].equals("minecraft:used")&&by==1){inventory.countUsed(StockItemData.id(f[2]));live++;}
                                else if(f[1].equals("minecraft:picked_up")&&by>0){inventory.countPickup(StockItemData.id(f[2]),by);live++;}
                                else stats.award(f[1],f[2],by);
                                eq(Integer.parseInt(f[4]),stats.value(f[1],f[2]));awards++;
                            }
                            case "u" -> {
                                int by=Integer.parseInt(f[2]);
                                if(by==1){inventory.countCustom(f[1]);live++;}else stats.awardCustom(f[1],by);
                                eq(Integer.parseInt(f[3]),stats.value(CUSTOM,"minecraft:"+f[1]));awards++;
                            }
                            case "r" -> stats.resetCustom(f[1]);
                            case "c" -> {var scored=stats.takeScored();eq(f[1].equals("-")?"":f[1],scores(scored));callbacks+=scored.size();}
                            case "p" -> {eq(f[1],hex(PlayStatsPackets.writeAward(stats.takeAward())));packets++;}
                            case "x" -> {detached=stats.takeDirty();detachedText=f[1];eq(detachedText,counts(detached));}
                            case "m" -> stats.markAllDirty();
                            case "j" -> {
                                files.save(player,stats);byte[] bytes=Files.readAllBytes(root.resolve("players/stats/"+player+".json"));
                                eq(f[1],hex(bytes));eq(stats.saveJson(),new String(bytes,StandardCharsets.UTF_8));
                                physical.add(hex(MessageDigest.getInstance("SHA-256").digest(bytes)));saved++;
                            }
                            case "l" -> {
                                var path=root.resolve("players/stats/"+player+".json");var before=Files.readAllBytes(path);
                                stats=files.load(player,false).orElseThrow();
                                eq(f[1],hex(stats.saveJson().getBytes(StandardCharsets.UTF_8)));
                                eq(hex(before),hex(Files.readAllBytes(path)));eq(List.of(),stats.takeDirty());eq(List.of(),stats.takeScored());
                            }
                            default -> throw new AssertionError(line);
                        }
                        // Returned public Count rows and their immutable keys cannot be changed by later awards.
                        eq(detachedText,counts(detached));
                    }catch(AssertionError failure){throw new AssertionError("native row "+rows+" kind "+f[0]+": "+failure.getMessage(),failure);}
                }
            }
            if(rows<1500||awards<780||packets<20||callbacks<390||saved!=2||live<10)throw new AssertionError("incomplete native fixture");
            System.out.println("native rows="+rows+" awards="+awards+" score impulses="+callbacks+" exact award packets="+packets+" actual inventory award calls="+live+" physical UUID files="+physical+"; cold load/rejoin, detached snapshots and invalid stat refusals");
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
