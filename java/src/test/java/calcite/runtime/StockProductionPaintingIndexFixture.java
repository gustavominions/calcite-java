package calcite.runtime;

import calcite.game.BlockPos;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.world.*;
import calcite.world.EnvironmentOracle.StockPaintingSize;
import java.nio.file.Path;
import java.util.*;
import java.security.MessageDigest;
import java.nio.charset.StandardCharsets;
import static calcite.runtime.StockProductionHeadlessFrameFixture.held;
import static calcite.runtime.StockProductionHeadlessFrameFixture.turns;
import static calcite.runtime.StockProductionHeadlessFrameFixture.reserved;
import static calcite.runtime.StockProductionPaintingFixture.representatives;
import static calcite.runtime.StockProductionPaintingFixture.supportBlocks;
import static calcite.runtime.StockProductionPaintingFixture.area;
import static calcite.runtime.StockHeadlessPaintingBodyTest.row;

public final class StockProductionPaintingIndexFixture {
    private static final String DIM="minecraft:overworld";
    private static final long NOW=23456,GOLDEN=0x9e3779b97f4a7c15L;
    private static final ChunkPos SOURCE=new ChunkPos(350,90);
    private static final int ROWS=1296;
    private static void eq(Object a,Object b,String why){if(!Objects.equals(a,b))throw new AssertionError(why+": "+a+" != "+b);}
    private static List<StockHeadlessPainting.Body> roster(Map<String,StockPaintingSize> sizes){
        var out=new ArrayList<StockHeadlessPainting.Body>(ROWS);int id=1;
        var dims=representatives(sizes);
        for(int round=0;round<9;round++)for(int dir=2;dir<=5;dir++)for(var e:dims)for(int y:new int[]{68,73})for(int across:new int[]{6,8}){
            int x=dir==4?11:dir==5?4:across,z=dir==2?11:dir==3?4:across;
            var at=new BlockPos(SOURCE.x()*16+x,y,SOURCE.z()*16+z);
            out.add(new StockHeadlessPainting.Body(new UUID(1793,100000+id++),at,dir,e.getKey(),
                    e.getValue().width(),e.getValue().height(),false));
        }
        eq(out.size(),ROWS,"painting roster");return List.copyOf(out);
    }
    private static List<CompoundTag> nativeSurvivors(Map<String,StockPaintingSize> sizes)throws Exception{
        var bodies=roster(sizes);var live=new boolean[ROWS];Arrays.fill(live,true);
        var out=new StringBuilder();long visits=0,tests=0;int broke=0;
        // Native same-kind + strict AABB intersection source condition.
        // Independent of any production cell buckets or stamps.
        for(int i=0;i<ROWS;i++){
            var b=bodies.get(i).popBox();int queried=0;boolean overlap=false;
            for(int j=0;j<ROWS;j++)if(live[j]){
                queried++;
                if(i!=j){tests++;if(b.intersects(bodies.get(j).popBox())){overlap=true;break;}}
            }
            visits+=queried;if(overlap){live[i]=false;broke++;}
            out.append("check ").append(i+1).append(' ').append(overlap?1:0).append(' ').append(queried).append('\n');
        }
        var survivors=new ArrayList<CompoundTag>();
        for(int i=0;i<ROWS;i++)if(live[i]){out.append("survive ").append(i+1).append('\n');survivors.add(row(bodies.get(i)));}
        out.append("total ").append(ROWS).append(' ').append(broke).append(' ').append(visits).append(' ').append(tests).append('\n');
        byte[] bytes=out.toString().getBytes(StandardCharsets.UTF_8);
        eq(bytes.length,18625,"native geometric source trace");
        eq(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)),
                "bb71dd02aa0a4ab2004779ba28e69815cd3c9ccc286814254a43f1ac1b38ce01","native painting overlap transcript");
        eq(survivors.size(),8,"native survivor rows");eq(visits,12804L,"old source structural row inspections");eq(tests,11508L,"old strict AABB candidate tests");
        return List.copyOf(survivors);
    }
    public static void prepare(Path root,Map<String,StockPaintingSize> sizes)throws Exception{
        var rows=roster(sizes);area(root,SOURCE,rows.stream().map(StockHeadlessPaintingBodyTest::row).toList(),supportBlocks(rows));
    }
    private static void exactBoxFilter(){
        var index=new StockHeadlessPaintingIndex();var at=new BlockPos(5,70,5);
        var first=new StockHeadlessPainting.Body(new UUID(1,1),at,2,"minecraft:fixture",4,4,false);
        var opposite=new StockHeadlessPainting.Body(new UUID(1,2),at,3,"minecraft:fixture",4,4,false);
        var a=index.admit(first);var b=index.admit(opposite);
        // Several covered cells in common, but opposite-wall plate
        // boxes do not intersect. The exact candidate is tested once.
        eq(index.overlaps(a),false,"shared cells not sufficient");eq(index.lastTests(),1,"candidate dedup across many cells");
        var crossed=new StockHeadlessPainting.Body(new UUID(1,3),at,4,"minecraft:fixture",4,4,false);
        var c=index.admit(crossed);
        eq(index.overlaps(a),true,"actual intersecting perpendicular painting");
        index.retire(c);eq(index.overlaps(a),false,"retired intersecting row absent");
        index.retire(a);index.retire(b);eq(index.size(),0,"no stale entries");eq(index.occupiedCells(),0,"no stale cells");
        try{index.overlaps(a);throw new AssertionError("retired query");}catch(IllegalStateException expected){}
    }
    public static void exercise(PreparedCohortService.TicketedWorld owner,SavedWorldStart save,LiveBlockPublications pub,
                                Map<String,StockPaintingSize> sizes)throws Exception{
        exactBoxFilter();var disk=save.stockEntityStorage(DIM);var items=owner.liveItems(DIM).orElseThrow();
        owner.handedMillis(NOW);owner.stockGameRules().set("entity_drops",0);
        try(var hold=held(owner,SOURCE)){
            reserved(save,ROWS);eq(items.headlessPaintingIndexRows(SOURCE),ROWS,"all actual physical painting rows indexed");
            if(items.headlessPaintingIndexCells(SOURCE)<=0)throw new AssertionError("no actual covered cells");
            turns(items,SOURCE,1,100);eq(items.headlessPaintingOverlapQueries(),0L,"native old counter");
            eq(disk.read(SOURCE).entities(),roster(sizes).stream().map(StockHeadlessPaintingBodyTest::row).toList(),"pre-due physical order");
            turns(items,SOURCE,101,101);
            eq(items.headlessPaintingOverlapQueries(),(long)ROWS,"actual one covered-cell query per due painting");
            eq(disk.read(SOURCE).entities(),nativeSurvivors(sizes),"native physical survivor order");
            eq(items.headlessPaintingIndexRows(SOURCE),8,"actual precise retirement index");
            long probes=items.headlessPaintingCandidateTests();
            eq(probes,1288L,"actual strict AABB candidate tests");
            System.out.println("painting index actual strict AABB candidate tests="+probes);
            reserved(save,ROWS);eq(items.views().size(),0,"no-drop painting rule");eq(pub.soundSeeds(DIM).getAsLong(),RegionCounters.mix(GOLDEN),"native no-drop painting sound silence");
            eq(pub.drain().size(),0,"no new audience");
            items.unload(SOURCE);eq(items.headlessPaintingIndexRows(SOURCE),0,"retired source has no index");
        }
    }
    public static void cold(PreparedCohortService.TicketedWorld owner,SavedWorldStart save,LiveBlockPublications pub,
                            Map<String,StockPaintingSize> sizes)throws Exception{
        var disk=save.stockEntityStorage(DIM);var items=owner.liveItems(DIM).orElseThrow();
        owner.handedMillis(NOW);owner.stockGameRules().set("entity_drops",0);
        eq(disk.read(SOURCE).entities(),nativeSurvivors(sizes),"cold exact physical survivors");
        try(var hold=held(owner,SOURCE)){
            eq(items.headlessPaintingIndexRows(SOURCE),8,"cold rebuilt from actual rows");
            turns(items,SOURCE,1,101);
            eq(items.headlessPaintingOverlapQueries(),8L,"cold actual due unique survivors");
            eq(disk.read(SOURCE).entities(),nativeSurvivors(sizes),"cold support and no false positive");
            for(var p:supportBlocks(roster(sizes)).keySet())
                owner.level(DIM).editable(SOURCE).orElseThrow().world().setBlock(p.x()&15,p.y(),p.z()&15,0);
            turns(items,SOURCE,102,202);
            eq(items.headlessPaintingOverlapQueries(),16L,"native second old check");
            eq(disk.read(SOURCE).entities(),List.of(),"physical final support removal");
            eq(items.headlessPaintingIndexRows(SOURCE),0,"last retired spatial row");
            eq(items.headlessPaintingIndexCells(SOURCE),0,"last retired spatial bucket");
            eq(pub.soundSeeds(DIM).getAsLong(),RegionCounters.mix(GOLDEN),"cold no-drop native sound silence");
        }
    }
    public static void finalCold(SavedWorldStart save)throws Exception{
        eq(save.stockEntityStorage(DIM).read(SOURCE).entities(),List.of(),"cold all removed");
        System.out.println("native painting hanging_in: 1296 actual physical rows, mixed 9 sizes/4 orientations, 8 native ordered survivors, exact 1305-row/18625-byte native AABB trace, 11508 old strict AABB tests ->1288 actual, 12804 old row inspections, cold rebuilt and final retired");
    }
}
