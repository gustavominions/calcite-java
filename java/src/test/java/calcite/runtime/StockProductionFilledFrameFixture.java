package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;
import java.security.MessageDigest;
import java.nio.charset.StandardCharsets;
import static calcite.runtime.StockProductionHeadlessFrameFixture.*;

public final class StockProductionFilledFrameFixture {
    private static final String DIM="minecraft:overworld";
    private static final long NOW=23456,GOLDEN=0x9e3779b97f4a7c15L;
    private static final ChunkPos NO=new ChunkPos(120,90),DROP=new ChunkPos(130,90),UNKNOWN=new ChunkPos(140,90);
    private static final String[] ITEMS={"stone","diamond","oak_planks","stick","coal","iron_ingot","gold_ingot","apple","paper","brick","amethyst_shard","copper_ingot"};
    private static final float[] CHANCE={0F,1F,.5F,.25F,.75F,1F,0F,1F,.5F,.25F,.75F,1F};
    private static void eq(Object a,Object b,String why){if(!Objects.equals(a,b))throw new AssertionError(why+": "+a+" != "+b);}
    private static CompoundTag item(String key)throws Exception{return StockItemData.toSavedPlay(new Stack(StockItemData.id("minecraft:"+key),1,List.of()));}
    private static StockHeadlessFrame.Body body(ChunkPos c,int i,CompoundTag stack,float chance){
        var at=new BlockPos(c.x()*16+2+3*(i%4),70,c.z()*16+2+3*(i/4));
        return new StockHeadlessFrame.Body(new UUID(1793,((long)c.x()<<24)+i),at,i%6,i>=6,i%2!=0,stack,chance);
    }
    private static List<StockHeadlessFrame.Body> frames(ChunkPos c,int n)throws Exception{
        var out=new ArrayList<StockHeadlessFrame.Body>();
        for(int i=0;i<n;i++)out.add(body(c,i,item(ITEMS[i]),CHANCE[i]));
        return List.copyOf(out);
    }
    private static List<CompoundTag> refused()throws Exception{
        var map=body(UNKNOWN,0,new CompoundTag(Map.of("id",new StringTag("minecraft:filled_map"),"count",new IntTag(1))),1);
        var ordinaryMap=body(UNKNOWN,1,item("map"),1);
        var named=new LinkedHashMap<>(row(body(UNKNOWN,2,item("stone"),1)).children());
        named.put("CustomName",new StringTag("frame"));
        return List.of(row(map),row(ordinaryMap),new CompoundTag(named));
    }
    public static void prepare(Path root)throws Exception{
        for(var center:List.of(NO,DROP,UNKNOWN)){
            for(int dx=-2;dx<=2;dx++)for(int dz=-2;dz<=2;dz++){
                var c=new ChunkPos(center.x()+dx,center.z()+dz);
                List<CompoundTag> rows=List.of();
                if(c.equals(NO))rows=frames(c,6).stream().map(StockProductionHeadlessFrameFixture::row).toList();
                else if(c.equals(DROP))rows=frames(c,12).stream().map(StockProductionHeadlessFrameFixture::row).toList();
                else if(c.equals(UNKNOWN))rows=refused();
                seed(root,c,rows,Map.of());
            }
        }
    }
    private record Birth(int id,int parent,int kind,UUID uuid,float yaw,Vec3 motion,long seed,StockHeadlessFrame.Body at,CompoundTag stack){}
    private record Plan(byte[] trace,List<Birth> births){}
    private static String bits(double v){return Long.toUnsignedString(Double.doubleToRawLongBits(v));}
    private static String bits(float v){return Integer.toUnsignedString(Float.floatToRawIntBits(v));}
    private static WorldgenRandom.Legacy privateRandom(int id){
        var r=new WorldgenRandom.Legacy(RegionCounters.mix(NOW+1+GOLDEN*id));return r;
    }
    private static Birth expectedBirth(int id,int parent,int kind,StockHeadlessFrame.Body frame)throws Exception{
        var r=privateRandom(id);var uuid=ResidentBodyRandom.uuid(r);
        r.nextFloat();float yaw=r.nextFloat()*360F;
        var velocity=new Vec3(r.nextDouble()*.2-.1,.2,r.nextDouble()*.2-.1);
        CompoundTag stack=kind==1?StockItemData.toSavedPlay(new Stack(StockItemData.id(frame.item()),1,List.of())):frame.contained();
        return new Birth(id,parent,kind,uuid,yaw,velocity,r.snapshot().seed(),frame,stack);
    }
    private static String line(Birth birth){
        return String.join(" ",List.of("birth",""+birth.id,""+birth.parent,""+birth.kind,""+birth.uuid.getMostSignificantBits(),
                ""+birth.uuid.getLeastSignificantBits(),bits(birth.yaw),bits(birth.motion.x()),bits(birth.motion.y()),bits(birth.motion.z()),""+birth.seed))+"\n";
    }
    private static Plan expected()throws Exception{
        var trace=new StringBuilder();var births=new ArrayList<Birth>();var frames=frames(DROP,12);int next=19;
        for(int i=0;i<12;i++){
            int parent=7+i;var r=privateRandom(parent);ResidentBodyRandom.uuid(r);
            long before=r.snapshot().seed();float roll=r.nextFloat();var frame=frames.get(i);
            boolean passes=roll<frame.dropChance();int second=passes?next+1:0;
            trace.append("chance ").append(parent).append(' ').append(before).append(' ').append(bits(roll)).append(' ')
                    .append(r.snapshot().seed()).append(' ').append(next).append(' ').append(second).append('\n');
            var first=expectedBirth(next++,parent,1,frame);births.add(first);trace.append(line(first));
            if(passes){var child=expectedBirth(next++,parent,2,frame);births.add(child);trace.append(line(child));}
        }
        trace.append("end ").append(next-1).append(' ').append(NOW+1+GOLDEN*(next-1)).append('\n');
        var bytes=trace.toString().getBytes(StandardCharsets.UTF_8);
        String sha=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        eq(bytes.length,3435,"native trace length");eq(sha,"36cd629a209b1aef9664b60a29cd191c1e176ee5a1e958deb884d8510e8c8533","native chance and birth trace");
        eq(births.size(),19,"native deterministic seven contained winners");
        return new Plan(bytes,List.copyOf(births));
    }
    private static void physical(List<CompoundTag> rows,List<Birth> births)throws Exception{
        eq(rows.size(),births.size(),"native physical ordered births");
        for(int i=0;i<births.size();i++){
            var b=births.get(i);var f=rows.get(i).children();
            eq(LiveItemEntities.uuid(f.get("UUID")),b.uuid,"physical row native chronological identity "+b.id);
            eq(f.get("id"),new StringTag("minecraft:item"),"physical dropped kind");
            eq(f.get("Pos"),vec(b.at.dropPosition()),"native drop place");
            eq(f.get("Motion"),vec(b.motion),"native birth motion");
            eq(f.get("Rotation"),new ListTag(5,List.of(new FloatTag(b.yaw),new FloatTag(0))),"native birth yaw");
            eq(f.get("Item"),b.stack,"own/contained native row order");
            eq(f.get("PickupDelay"),new ShortTag((short)10),"native pickup delay");
            eq(f.get("Age"),new ShortTag((short)0),"no same-turn item tick");
        }
    }
    public static void exercise(PreparedCohortService.TicketedWorld owner,SavedWorldStart save,LiveBlockPublications pub)throws Exception{
        var disk=save.stockEntityStorage(DIM);var items=owner.liveItems(DIM).orElseThrow();var plan=expected();
        owner.handedMillis(NOW);owner.stockGameRules().set("entity_drops",0);
        try(var hold=held(owner,NO)){
            reserved(save,6);turns(items,NO,1,100);
            eq(disk.read(NO).entities(),frames(NO,6).stream().map(StockProductionHeadlessFrameFixture::row).toList(),"ordinary filled old clock");
            turns(items,NO,101,101);reserved(save,6);eq(disk.read(NO).entities(),List.of(),"filled no-drops");
            eq(items.views().size(),0,"no frame or held item drop");items.unload(NO);
        }
        owner.stockGameRules().set("entity_drops",1);
        try(var hold=held(owner,DROP)){
            reserved(save,18);turns(items,DROP,1,100);eq(items.views().size(),0,"no early drops");
            turns(items,DROP,101,101);reserved(save,37);
            physical(disk.read(DROP).entities(),plan.births);
            for(var b:plan.births){
                var live=items.views().stream().filter(v->v.entity()==b.id).findFirst().orElseThrow();
                eq(live.uuid(),b.uuid,"actual birth UUID");eq(live.yaw(),b.yaw,"actual private yaw");
                eq(live.position(),b.at.dropPosition(),"actual face offset");eq(live.velocity(),b.motion,"actual motion");
                eq(items.bodyRandomState(b.uuid).orElseThrow().seed(),b.seed,"actual private postbirth stream");
                eq(StockItemData.toSavedPlay(live.stack()),b.stack,"actual frame then held item");
            }
            items.unload(DROP);
        }
        try(var hold=held(owner,UNKNOWN)){
            reserved(save,37);turns(items,UNKNOWN,1,202);reserved(save,37);
            eq(disk.read(UNKNOWN).entities(),refused(),"no map/unknown custom authority");
            eq(items.views().size(),0,"no unknown births");
        }
        // Three + six audible loads, and three + six audible breaks.
        eq(pub.soundSeeds(DIM).getAsLong(),RegionCounters.mix(GOLDEN*19),"exact native load/break level sound draws");
        eq(pub.drain().size(),0,"no headless audience");
    }
    private static final ChunkPos COLLISION=new ChunkPos(150,90);
    private static CompoundTag collisionRow()throws Exception{
        var q=body(COLLISION,0,item("diamond"),1F);
        // With this single saved root, frame and held-item births would
        // reserve IDs 2 and 3 respectively. The second generated UUID is
        // already occupied by the actual physical frame row.
        var r=privateRandom(3);var occupied=ResidentBodyRandom.uuid(r);
        return row(new StockHeadlessFrame.Body(occupied,q.anchor(),q.direction(),q.glow(),true,q.contained(),q.dropChance()));
    }
    public static void prepareCollision(Path root)throws Exception{
        for(int x=-2;x<=2;x++)for(int z=-2;z<=2;z++){
            var at=new ChunkPos(COLLISION.x()+x,COLLISION.z()+z);
            seed(root,at,at.equals(COLLISION)?List.of(collisionRow()):List.of(),Map.of());
        }
    }
    public static void collision(PreparedCohortService.TicketedWorld owner,SavedWorldStart save,LiveBlockPublications pub)throws Exception{
        owner.handedMillis(NOW);owner.stockGameRules().set("entity_drops",1);
        var disk=save.stockEntityStorage(DIM);var items=owner.liveItems(DIM).orElseThrow();
        try(var hold=held(owner,COLLISION)){
            reserved(save,1);turns(items,COLLISION,1,100);turns(items,COLLISION,101,202);
            reserved(save,3);eq(items.views().size(),0,"neither prepared birth entered the live owner");
            eq(disk.read(COLLISION).entities(),List.of(collisionRow()),"same sidecar unchanged after second birth refusal");
            eq(items.headlessFrameIndexRows(COLLISION),0,"unproved second birth retires its spatial key");
            eq(pub.soundSeeds(DIM).getAsLong(),RegionCounters.mix(GOLDEN),"no refusal sound draw");
            eq(pub.drain().size(),0,"no refusal audience");
        }
    }
    public static void collisionCold(SavedWorldStart save)throws Exception{
        eq(save.stockEntityStorage(DIM).read(COLLISION).entities(),List.of(collisionRow()),"cold double-birth refusal preserved");
    }
    public static void cold(PreparedCohortService.TicketedWorld owner,SavedWorldStart save)throws Exception{
        var disk=save.stockEntityStorage(DIM);var plan=expected();
        eq(disk.read(NO).entities(),List.of(),"cold no-drop frame roots gone");physical(disk.read(DROP).entities(),plan.births);
        eq(disk.read(UNKNOWN).entities(),refused(),"cold map/name refusal unchanged");
        try(var hold=held(owner,DROP)){eq(owner.liveItems(DIM).orElseThrow().views().size(),19,"cold ordinary frame/held-item drops");}
        System.out.println("native non-map filled headless frames: 6 no-drop, 12 private chance routes and 19 ordered same-sidecar physical item births, 18 load/break sound draws, exact native RNG trace/cold Anvil, mapped/custom roots refused");
    }
}
