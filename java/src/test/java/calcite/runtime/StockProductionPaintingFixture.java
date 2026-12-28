package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.*;
import calcite.world.EnvironmentOracle.StockPaintingSize;
import java.nio.file.*;
import java.util.*;
import static calcite.runtime.StockProductionHeadlessFrameFixture.seed;
import static calcite.runtime.StockProductionHeadlessFrameFixture.held;
import static calcite.runtime.StockProductionHeadlessFrameFixture.turns;
import static calcite.runtime.StockProductionHeadlessFrameFixture.reserved;
import static calcite.runtime.StockHeadlessPaintingBodyTest.row;
import static calcite.runtime.StockHeadlessPaintingBodyTest.vec;

public final class StockProductionPaintingFixture {
    private static final String DIM="minecraft:overworld";
    private static final long NOW=23456,GOLDEN=0x9e3779b97f4a7c15L;
    private static final ChunkPos DROP=new ChunkPos(300,90),UNKNOWN=new ChunkPos(310,90),
            STALE=new ChunkPos(330,90),MIXED=new ChunkPos(340,90);
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static void eq(Object a,Object b,String why){if(!Objects.equals(a,b))throw new AssertionError(why+": "+a+" != "+b);}
    static List<Map.Entry<String,StockPaintingSize>> representatives(Map<String,StockPaintingSize> sizes){
        var selected=new TreeMap<String,Map.Entry<String,StockPaintingSize>>();
        sizes.entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(e->selected.putIfAbsent(e.getValue().width()+":"+e.getValue().height(),e));
        eq(selected.size(),9,"nine native size pairs");return List.copyOf(selected.values());
    }
    private static ChunkPos source(int group){return new ChunkPos(180+10*group,90);}
    private static StockHeadlessPainting.Body body(ChunkPos c,int i,int direction,Map.Entry<String,StockPaintingSize> e){
        var at=new BlockPos(c.x()*16+(i%2==0?5:10),i<2?70:75,c.z()*16+(i<2?5:10));
        return new StockHeadlessPainting.Body(new UUID(1793,((long)c.x()<<16)+i),at,direction,
                e.getKey(),e.getValue().width(),e.getValue().height(),i%2!=0);
    }
    private static List<StockHeadlessPainting.Body> supported(ChunkPos c,Map.Entry<String,StockPaintingSize> e){
        var out=new ArrayList<StockHeadlessPainting.Body>();
        for(int i=0;i<4;i++)out.add(body(c,i,i+2,e));
        if(e.getValue().width()==1&&e.getValue().height()==1){
            var a=out.getFirst();
            // Native paintings block on the same kind even when facing a
            // different way: the two perpendicular whole-block boxes
            // at this anchor meet at their corner.
            out.add(new StockHeadlessPainting.Body(new UUID(1793,1001),a.anchor(),4,a.variant(),1,1,true));
            // Supported, but a full cube in its pop box prevents survival.
            var at=new BlockPos(c.x()*16+5,75,c.z()*16+5);
            out.add(new StockHeadlessPainting.Body(new UUID(1793,1002),at,3,a.variant(),1,1,false));
        }
        return List.copyOf(out);
    }
    private static List<StockHeadlessPainting.Body> drops(Map<String,StockPaintingSize> sizes){
        var reps=representatives(sizes);var out=new ArrayList<StockHeadlessPainting.Body>();
        for(int i=0;i<4;i++)out.add(body(DROP,i,i+2,reps.get(i*2)));
        return List.copyOf(out);
    }
    private static CompoundTag staleRow(boolean silent){
        return row(new StockHeadlessPainting.Body(new UUID(1793,9988),new BlockPos(STALE.x()*16+5,70,STALE.z()*16+5),2,"minecraft:alban",1,1,silent));
    }
    private static List<CompoundTag> mixedRows(){
        var painting=new StockHeadlessPainting.Body(new UUID(1793,9989),new BlockPos(MIXED.x()*16+5,70,MIXED.z()*16+5),2,"minecraft:alban",1,1,true);
        var frame=new StockHeadlessFrame.Body(new UUID(1793,9990),new BlockPos(MIXED.x()*16+10,70,MIXED.z()*16+10),2,false,true);
        return List.of(row(painting),StockProductionHeadlessFrameFixture.row(frame));
    }
    static Map<BlockPos,Integer> supportBlocks(List<StockHeadlessPainting.Body> rows){
        int stone=REG.blockStates().decode(new StringTag("minecraft:stone"));
        var out=new HashMap<BlockPos,Integer>();
        for(var q:rows){
            var a=q.supportBox();
            for(int x=(int)Math.floor(a.minX());x<=(int)Math.floor(a.maxX());x++)
                for(int y=(int)Math.floor(a.minY());y<=(int)Math.floor(a.maxY());y++)
                    for(int z=(int)Math.floor(a.minZ());z<=(int)Math.floor(a.maxZ());z++)
                        out.put(new BlockPos(x,y,z),stone);
            if(q.uuid().getLeastSignificantBits()==1002)out.put(q.anchor(),stone);
        }
        return out;
    }
    private static List<CompoundTag> refused(Map<String,StockPaintingSize> sizes){
        var e=representatives(sizes).getLast();
        var source=body(UNKNOWN,0,2,e);
        var cross=new StockHeadlessPainting.Body(source.uuid(),new BlockPos(source.anchor().x(),79,source.anchor().z()),2,
                e.getKey(),e.getValue().width(),e.getValue().height(),false);
        var malformed=new LinkedHashMap<>(row(body(UNKNOWN,1,3,e)).children());malformed.put("variant",new StringTag("fixture:unknown"));
        return List.of(row(cross),new CompoundTag(malformed));
    }
    static void area(Path root,ChunkPos center,List<CompoundTag> source,Map<BlockPos,Integer> blocks)throws Exception{
        for(int x=-2;x<=2;x++)for(int z=-2;z<=2;z++){
            var pos=new ChunkPos(center.x()+x,center.z()+z);
            seed(root,pos,pos.equals(center)?source:List.of(),pos.equals(center)?blocks:Map.of());
        }
    }
    public static void prepare(Path root,Map<String,StockPaintingSize> sizes)throws Exception{
        var reps=representatives(sizes);
        for(int i=0;i<reps.size();i++){
            var center=source(i);var rows=supported(center,reps.get(i));
            area(root,center,rows.stream().map(StockHeadlessPaintingBodyTest::row).toList(),supportBlocks(rows));
        }
        area(root,DROP,drops(sizes).stream().map(StockHeadlessPaintingBodyTest::row).toList(),Map.of());
        area(root,UNKNOWN,refused(sizes),Map.of());
        area(root,STALE,List.of(staleRow(false)),Map.of());
        area(root,MIXED,mixedRows(),Map.of());
    }
    private record Birth(UUID uuid,float yaw,Vec3 motion,long random){}
    private static Birth birth(int id){
        var r=new WorldgenRandom.Legacy(RegionCounters.mix(NOW+1+GOLDEN*id));var uuid=ResidentBodyRandom.uuid(r);
        r.nextFloat();float yaw=r.nextFloat()*360F;var motion=new Vec3(r.nextDouble()*.2-.1,.2,r.nextDouble()*.2-.1);
        return new Birth(uuid,yaw,motion,r.snapshot().seed());
    }
    private static void physical(List<CompoundTag> rows,Map<String,StockPaintingSize> sizes)throws Exception{
        var bodies=drops(sizes);eq(rows.size(),4,"four ordinary painting drop rows");
        for(int i=0;i<4;i++){
            var b=birth(43+i);var q=bodies.get(i);var f=rows.get(i).children();
            eq(LiveItemEntities.uuid(f.get("UUID")),b.uuid,"native constructor UUID");eq(f.get("id"),new StringTag("minecraft:item"),"native item entity");
            eq(f.get("Pos"),vec(q.dropPosition()),"native horizontal offset");eq(f.get("Motion"),vec(b.motion),"native new item velocity");
            eq(f.get("Rotation"),new ListTag(5,List.of(new FloatTag(b.yaw),new FloatTag(0))),"native new item yaw");
            eq(f.get("Item"),StockItemData.toSavedPlay(new Stack(StockItemData.id("minecraft:painting"),1,List.of())),"native own item");
            eq(f.get("Age"),new ShortTag((short)0),"no same-turn item tick");eq(f.get("PickupDelay"),new ShortTag((short)10),"native pickup delay");
        }
    }
    public static void exercise(PreparedCohortService.TicketedWorld owner,SavedWorldStart save,LiveBlockPublications pub,Map<String,StockPaintingSize> sizes)throws Exception{
        var disk=save.stockEntityStorage(DIM);var items=owner.liveItems(DIM).orElseThrow();var reps=representatives(sizes);
        owner.handedMillis(NOW);owner.stockGameRules().set("entity_drops",0);int allocated=0;
        for(int i=0;i<reps.size();i++){
            var center=source(i);var bodies=supported(center,reps.get(i));allocated+=bodies.size();
            try(var hold=held(owner,center)){
                reserved(save,allocated);turns(items,center,1,100);
                eq(disk.read(center).entities(),bodies.stream().map(StockHeadlessPaintingBodyTest::row).toList(),"native pre-due painting rows");
                turns(items,center,101,101);
                var survivors=new ArrayList<>(bodies);
                if(bodies.size()==6){survivors.removeLast();survivors.removeFirst();}
                eq(disk.read(center).entities(),survivors.stream().map(StockHeadlessPaintingBodyTest::row).toList(),"all support shapes, native mixed-facing same-kind overlap and colliding pop");
                for(var p:supportBlocks(bodies).keySet())owner.level(DIM).editable(center).orElseThrow().world().setBlock(p.x()&15,p.y(),p.z()&15,0);
                turns(items,center,102,201);eq(disk.read(center).entities().size(),4,"native second check not due");
                turns(items,center,202,202);eq(disk.read(center).entities(),List.of(),"native support-loss no-drop");
                reserved(save,allocated);eq(items.views().size(),0,"painting no drops");items.unload(center);
            }
        }
        eq(allocated,38,"all nine size pairs/four horizontal directions, overlap and collision roots");
        owner.stockGameRules().set("entity_drops",1);
        try(var hold=held(owner,DROP)){
            reserved(save,42);turns(items,DROP,1,100);eq(items.views().size(),0,"no early painting drops");
            turns(items,DROP,101,101);reserved(save,46);physical(disk.read(DROP).entities(),sizes);
            for(int i=0;i<4;i++){
                var b=birth(43+i);var live=items.views().stream().filter(v->v.uuid().equals(b.uuid)).findFirst().orElseThrow();
                eq(live.entity(),43+i,"native shared constructor ID");eq(items.bodyRandomState(b.uuid).orElseThrow().seed(),b.random,"native postbirth private stream");
            }
            items.unload(DROP);
        }
        try(var hold=held(owner,STALE)){
            reserved(save,47);turns(items,STALE,1,100);
            disk.write(Map.of(STALE,disk.read(STALE)),Map.of(STALE,List.of(staleRow(true))),3,()->{});
            turns(items,STALE,101,202);reserved(save,47);
            eq(disk.read(STALE).entities(),List.of(staleRow(true)),"stale physical painting remains exact");
            eq(items.views().size(),0,"no stale painting birth");
            eq(items.headlessPaintingIndexRows(STALE),0,"stale physical painting loses its spatial index");
        }
        try(var hold=held(owner,MIXED)){
            reserved(save,49);turns(items,MIXED,1,202);reserved(save,49);
            eq(disk.read(MIXED).entities(),mixedRows(),"unknown mixed hanging order retained");
            eq(items.views().size(),0,"no mixed painting/frame birth");
            eq(items.headlessPaintingIndexRows(MIXED),0,"mixed painting order loses spatial receipt");
        }
        try(var hold=held(owner,UNKNOWN)){
            reserved(save,49);turns(items,UNKNOWN,1,202);reserved(save,49);
            eq(disk.read(UNKNOWN).entities(),refused(sizes),"cross-section and unknown stock variant retained opaque");eq(items.views().size(),0,"no new unsupported birth");
            eq(items.headlessPaintingIndexRows(UNKNOWN),0,"unknown geometry cannot enter the spatial owner");
        }
        eq(pub.soundSeeds(DIM).getAsLong(),RegionCounters.mix(GOLDEN*3),"native painting no-drop silent; two audible drops");
        eq(pub.drain().size(),0,"no painting audience");
    }
    private static final ChunkPos MISMATCH=new ChunkPos(320,90);
    private static CompoundTag mismatchRow(){
        var body=new StockHeadlessPainting.Body(new UUID(1793,7777),new BlockPos(MISMATCH.x()*16+5,70,MISMATCH.z()*16+5),2,"minecraft:alban",1,1,false);
        return row(body);
    }
    public static void prepareMismatch(Path root)throws Exception{area(root,MISMATCH,List.of(mismatchRow()),Map.of());}
    public static void mismatch(PreparedCohortService.TicketedWorld owner,SavedWorldStart save,LiveBlockPublications pub)throws Exception{
        owner.handedMillis(NOW);owner.stockGameRules().set("entity_drops",1);
        var disk=save.stockEntityStorage(DIM);var items=owner.liveItems(DIM).orElseThrow();
        try(var hold=held(owner,MISMATCH)){
            eq(save.stockConstructorSeeds().snapshot().next(),0L,"no constructor reserved");turns(items,MISMATCH,1,202);eq(save.stockConstructorSeeds().snapshot().next(),0L,"no constructor on altered registry");
            eq(disk.read(MISMATCH).entities(),List.of(mismatchRow()),"altered synchronized variant retained opaque");
            eq(items.views().size(),0,"no changed-registry birth");eq(pub.soundSeeds(DIM).getAsLong(),RegionCounters.mix(GOLDEN),"no changed-registry sound draw");
            eq(items.headlessPaintingIndexRows(MISMATCH),0,"altered registry cannot enter the spatial owner");
        }
    }
    public static void cold(PreparedCohortService.TicketedWorld owner,SavedWorldStart save,Map<String,StockPaintingSize> sizes)throws Exception{
        var disk=save.stockEntityStorage(DIM);
        for(int i=0;i<9;i++)eq(disk.read(source(i)).entities(),List.of(),"cold no-drop painting owner");
        physical(disk.read(DROP).entities(),sizes);eq(disk.read(UNKNOWN).entities(),refused(sizes),"cold unknown/cross-section rows");
        eq(disk.read(STALE).entities(),List.of(staleRow(true)),"cold stale preserved");
        eq(disk.read(MIXED).entities(),mixedRows(),"cold mixed hanging owner preserved");
        try(var hold=held(owner,DROP)){eq(owner.liveItems(DIM).orElseThrow().views().size(),4,"cold ordinary painting drops");}
        System.out.println("actual headless painting owner: 38 no-drop physical roots, all nine stock sizes/four directions, perpendicular overlap/collision, native 101/202 support checks, four exact seeded item births, two actual audible drops only, cold physical/refusal");
    }
}
