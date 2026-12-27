package calcite.runtime;

import calcite.game.BlockPos;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;
import java.security.MessageDigest;
import java.nio.charset.StandardCharsets;
import static calcite.runtime.StockProductionHeadlessFrameFixture.*;

/** 1,296 physical ordinary frame rows of the actual headless source owner. */
public final class StockProductionFrameIndexFixture {
    private static final String DIM="minecraft:overworld";
    private static final long NOW=23456,GOLDEN=0x9e3779b97f4a7c15L;
    private static final ChunkPos SOURCE=new ChunkPos(160,90);
    private static final int GROUPS=648,ROWS=1296;
    private static void eq(Object a,Object b,String why){if(!Objects.equals(a,b))throw new AssertionError(why+": "+a+" != "+b);}
    private static List<StockHeadlessFrame.Body> roster(){
        var out=new ArrayList<StockHeadlessFrame.Body>(ROWS);int id=1;
        for(int y:new int[]{66,68,70})for(int z=2;z<=12;z+=2)for(int x=2;x<=12;x+=2)for(int dir=0;dir<6;dir++){
            var at=new BlockPos(SOURCE.x()*16+x,y,SOURCE.z()*16+z);
            out.add(new StockHeadlessFrame.Body(new UUID(1793,id),at,dir,false,(id-1)%3==0));id++;
        }
        for(int y:new int[]{70,68,66})for(int z=12;z>=2;z-=2)for(int x=12;x>=2;x-=2)for(int dir=5;dir>=0;dir--){
            var at=new BlockPos(SOURCE.x()*16+x,y,SOURCE.z()*16+z);
            out.add(new StockHeadlessFrame.Body(new UUID(1793,id),at,dir,true,true));id++;
        }
        if(out.size()!=ROWS)throw new AssertionError("frame roster size");return List.copyOf(out);
    }
    private static List<CompoundTag> expected(){
        var bodies=roster();var live=new boolean[ROWS];Arrays.fill(live,true);
        var trace=new StringBuilder();long visits=0;int breaks=0;
        // Independent native AABB geometric scan (the source reference
        // emits the old scan observation count and same-section survivors).
        // This does not use the production key index.
        for(int i=0;i<ROWS;i++){
            var row=bodies.get(i);boolean blocked=false;int queried=0;
            for(int j=0;j<ROWS;j++)if(live[j]){
                var other=bodies.get(j);queried++;
                if(i!=j&&other.direction()==row.direction()&&other.popBox().intersects(row.popBox())){
                    blocked=true;break;
                }
            }
            visits+=queried;if(blocked){live[i]=false;breaks++;}
            trace.append("check ").append(i+1).append(' ').append(blocked?1:0).append(' ').append(queried).append('\n');
        }
        var saved=new ArrayList<CompoundTag>();
        for(int i=0;i<ROWS;i++)if(live[i]){trace.append("survive ").append(i+1).append('\n');saved.add(row(bodies.get(i)));}
        trace.append("total ").append(ROWS).append(' ').append(breaks).append(' ').append(visits).append('\n');
        byte[] bytes=trace.toString().getBytes(StandardCharsets.UTF_8);
        try{
            String sha=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
            eq(bytes.length,29116,"native transcript length");
            eq(sha,"674d8ba844a2a13e9e5b1322401d89becd99d5cf1f4dbcbc1d4088d823a97e43","native geometric scan transcript");
        }catch(java.security.NoSuchAlgorithmException e){throw new AssertionError(e);}
        eq(visits,840456L,"source old scan structural visits");
        eq(saved.size(),GROUPS,"native surviving second rows");return List.copyOf(saved);
    }
    public static void prepare(Path root)throws Exception{
        var bodies=roster();var supports=new HashMap<BlockPos,Integer>();
        int stone=VanillaWorldRegistries.v26_4_1().blockStates().decode(new calcite.wire.NbtCodec.StringTag("minecraft:stone"));
        for(var b:bodies)supports.put(b.support(),stone);
        for(int x=-2;x<=2;x++)for(int z=-2;z<=2;z++){
            var pos=new ChunkPos(SOURCE.x()+x,SOURCE.z()+z);
            seed(root,pos,pos.equals(SOURCE)?bodies.stream().map(StockProductionHeadlessFrameFixture::row).toList():List.of(),
                    pos.equals(SOURCE)?supports:Map.of());
        }
    }
    private static void multiplicity(){
        var index=new StockHeadlessFrameIndex();var at=new BlockPos(2,70,2);
        var a=index.admit(new StockHeadlessFrame.Body(new UUID(1793,1),at,2,false,true));
        var b=index.admit(new StockHeadlessFrame.Body(new UUID(1793,2),at,2,true,true));
        var c=index.admit(new StockHeadlessFrame.Body(new UUID(1793,3),at,2,false,true));
        var d=index.admit(new StockHeadlessFrame.Body(new UUID(1793,4),at,3,false,true));
        var e=index.admit(new StockHeadlessFrame.Body(new UUID(1793,5),at.offset(1,0,0),2,false,true));
        eq(index.size(),5,"actual source key count");eq(index.distinct(),3,"native facing/anchor distinction");
        eq(index.overlaps(a),true,"three same native faces");eq(index.overlaps(d),false,"different facing");
        eq(index.overlaps(e),false,"adjacent same facing");
        index.retire(a);eq(index.overlaps(b),true,"retained two");index.retire(b);eq(index.overlaps(c),false,"own row excluded");
        index.retire(c);index.retire(d);index.retire(e);eq(index.size(),0,"retired index");eq(index.distinct(),0,"retired keys");
        try{index.overlaps(a);throw new AssertionError("retired key queried");}catch(IllegalStateException expected){}
    }
    public static void exercise(PreparedCohortService.TicketedWorld owner,SavedWorldStart save,LiveBlockPublications pub)throws Exception{
        multiplicity();var disk=save.stockEntityStorage(DIM);var items=owner.liveItems(DIM).orElseThrow();
        owner.handedMillis(NOW);owner.stockGameRules().set("entity_drops",0);
        try(var hold=held(owner,SOURCE)){
            reserved(save,ROWS);eq(items.headlessFrameIndexRows(SOURCE),ROWS,"actual physical row index");
            eq(items.headlessFrameIndexKeys(SOURCE),GROUPS,"actual spatial group count");
            turns(items,SOURCE,1,100);eq(items.headlessFrameOverlapQueries(),0L,"no pre-due overlap queries");
            eq(disk.read(SOURCE).entities(),roster().stream().map(StockProductionHeadlessFrameFixture::row).toList(),"pre-due unchanged physical order");
            turns(items,SOURCE,101,101);
            eq(items.headlessFrameOverlapQueries(),(long)ROWS,"one count probe per actual native due row");
            eq(disk.read(SOURCE).entities(),expected(),"exact native geometric survival and physical row order");
            eq(items.headlessFrameIndexRows(SOURCE),GROUPS,"actual retirement count");
            eq(items.headlessFrameIndexKeys(SOURCE),GROUPS,"all other-facing and adjacent rows survive");
            reserved(save,ROWS);eq(items.views().size(),0,"no drop");
            eq(pub.soundSeeds(DIM).getAsLong(),RegionCounters.mix(GOLDEN*433),"432 native audible breaks");
            eq(pub.drain().size(),0,"no frame audience");
            items.unload(SOURCE);eq(items.headlessFrameIndexRows(SOURCE),0,"retired column must not retain index");
        }
    }
    public static void cold(PreparedCohortService.TicketedWorld owner,SavedWorldStart save,LiveBlockPublications pub)throws Exception{
        var disk=save.stockEntityStorage(DIM);var items=owner.liveItems(DIM).orElseThrow();
        owner.handedMillis(NOW);owner.stockGameRules().set("entity_drops",0);
        eq(disk.read(SOURCE).entities(),expected(),"physical native survivors cold");
        try(var hold=held(owner,SOURCE)){
            eq(items.headlessFrameIndexRows(SOURCE),GROUPS,"fresh physical survivors re-indexed");
            eq(items.headlessFrameIndexKeys(SOURCE),GROUPS,"unique remaining keys");
            turns(items,SOURCE,1,101);
            eq(items.headlessFrameOverlapQueries(),(long)GROUPS,"fresh unique due checks");
            eq(disk.read(SOURCE).entities(),expected(),"all different facing/adjacent frames survive");
            for(var b:roster()){
                var p=b.support();owner.level(DIM).editable(SOURCE).orElseThrow().world().setBlock(p.x()&15,p.y(),p.z()&15,0);
            }
            turns(items,SOURCE,102,202);
            eq(items.headlessFrameOverlapQueries(),(long)ROWS,"native second due complete");
            eq(items.headlessFrameIndexRows(SOURCE),0,"index cleared on physical last retirement");
            eq(disk.read(SOURCE).entities(),List.of(),"native support lost removes all survivors");
            eq(items.views().size(),0,"no new item births");
            eq(pub.soundSeeds(DIM).getAsLong(),RegionCounters.mix(GOLDEN),"silent cold survivors no draws");
            eq(pub.drain().size(),0,"cold no audience");
        }
    }
    public static void finalCold(SavedWorldStart save)throws Exception{
        eq(save.stockEntityStorage(DIM).read(SOURCE).entities(),List.of(),"cold removed indexed roots");
        System.out.println("native hanging_in count index: 1296 real physical frame rows / 648 same-face keys, native geometric trace 1945 rows / 29116 bytes; 840456 old structural row visits -> 1296 actual count probes, 648 survivors in exact source order, cold reindex and final physical retirement");
    }
}
