package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;
import java.util.function.IntSupplier;

/** Actual ordinary exclusive factory's bounded saved frame owner. */
public final class StockProductionHeadlessFrameFixture {
    private static final String DIM="minecraft:overworld";
    private static final long NOW=23456,GOLDEN=0x9e3779b97f4a7c15L;
    private static final ChunkPos NO=new ChunkPos(80,90),DROP=new ChunkPos(90,90),COMP=new ChunkPos(100,90),STALE=new ChunkPos(110,90);
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static final List<String> TYPES=List.of("stone","dirt","bedrock","stone","dirt","bedrock");
    private static void eq(Object a,Object b,String why){if(!Objects.equals(a,b))throw new AssertionError(why+": "+a+" != "+b);}
    private static StockHeadlessFrame.Body body(ChunkPos c,int index,int direction,boolean glow,boolean silent){
        var anchor=new BlockPos(c.x()*16+2+3*(index%4),70,c.z()*16+2+3*(index/4));
        return new StockHeadlessFrame.Body(new UUID(1793,((long)c.x()<<24)+(long)c.z()*2048+index),anchor,direction,glow,silent);
    }
    static ListTag vec(Vec3 p){return new ListTag(6,List.of(new DoubleTag(p.x()),new DoubleTag(p.y()),new DoubleTag(p.z())));}
    static CompoundTag row(StockHeadlessFrame.Body q){
        var f=new LinkedHashMap<String,Tag>();f.put("id",new StringTag(q.item()));f.put("UUID",LiveItemEntities.uuidTag(q.uuid()));
        f.put("Pos",vec(q.position()));f.put("Motion",vec(new Vec3(0,0,0)));
        float yaw=switch(q.direction()){case 2->180;case 4->90;case 5->270;default->0;};
        float pitch=q.direction()==0?90:q.direction()==1?-90:0;
        f.put("Rotation",new ListTag(5,List.of(new FloatTag(yaw),new FloatTag(pitch))));
        f.put("block_pos",new IntArrayTag(new int[]{q.anchor().x(),q.anchor().y(),q.anchor().z()}));
        f.put("Facing",new ByteTag((byte)q.direction()));f.put("Fixed",new ByteTag((byte)0));
        f.put("ItemRotation",new ByteTag((byte)0));f.put("ItemDropChance",new FloatTag(q.dropChance()));f.put("Invisible",new ByteTag((byte)0));
        if(q.contained()!=null)f.put("Item",q.contained());
        f.put("Fire",new ShortTag((short)0));if(q.silent())f.put("Silent",new ByteTag((byte)1));
        return new CompoundTag(f);
    }
    private static List<StockHeadlessFrame.Body> noFrames(){
        var out=new ArrayList<StockHeadlessFrame.Body>();
        for(int i=0;i<12;i++)out.add(body(NO,i,i%6,i>=6,i%2!=0));
        var first=body(NO,12,2,false,false);out.add(first);
        out.add(new StockHeadlessFrame.Body(new UUID(1793,999),first.anchor(),first.direction(),true,true));
        return List.copyOf(out);
    }
    private static List<StockHeadlessFrame.Body> dropFrames(){
        var out=new ArrayList<StockHeadlessFrame.Body>();
        for(int i=0;i<12;i++)out.add(body(DROP,i,i%6,i>=6,i%2!=0));
        return List.copyOf(out);
    }
    private static List<ChunkPos> halo(ChunkPos center){
        var out=new ArrayList<ChunkPos>();
        for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)out.add(new ChunkPos(center.x()+x,center.z()+z));
        return List.copyOf(out);
    }
    private static int state(String id){return REG.blockStates().decode(new StringTag("minecraft:"+id));}
    static void seed(Path root,ChunkPos c,List<CompoundTag> rows,Map<BlockPos,Integer> blocks)throws Exception{
        var dir=root.resolve("dimensions/minecraft/overworld");Files.createDirectories(dir.resolve("region"));Files.createDirectories(dir.resolve("entities"));
        var doc=ChunkNbtDocument.createFull(c,-4);
        if(!blocks.isEmpty()){
            var palettes=new TreeMap<Integer,RuntimePalette>();
            for(var e:blocks.entrySet()){
                var p=e.getKey();var palette=palettes.computeIfAbsent(p.y()>>4,sy->
                        new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),0));
                palette.set(p.x()&15,p.y()&15,p.z()&15,e.getValue());
            }
            for(var entry:palettes.entrySet())doc=doc.withSection(ChunkSectionNbt.create(entry.getKey())
                    .withPalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates(),entry.getValue()));
        }
        var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));f.put("block_entities",new ListTag(0,List.of()));
        try(var region=AnvilRegionFile.open(dir.resolve("region"),c.regionX(),c.regionZ(),true)){
            doc.withTag(new CompoundTag(f)).writeTo(region,AnvilCompression.DEFLATE,1);
        }
        var disk=new ItemEntityAnvil(dir.resolve("entities"));disk.initializeIfAbsent(c,rows,1,()->{});
    }
    public static void prepare(Path root)throws Exception{
        for(var center:List.of(NO,DROP,COMP,STALE)){
            for(int dx=-2;dx<=2;dx++)for(int dz=-2;dz<=2;dz++){
                var c=new ChunkPos(center.x()+dx,center.z()+dz);var block=new HashMap<BlockPos,Integer>();
                List<CompoundTag> rows=List.of();
                if(c.equals(NO)){
                    var fixtures=noFrames();rows=fixtures.stream().map(StockProductionHeadlessFrameFixture::row).toList();
                    for(int i=0;i<6;i++)block.put(fixtures.get(i).support(),state(TYPES.get(i)));
                    block.put(fixtures.get(12).support(),state("stone"));
                }else if(c.equals(DROP))rows=dropFrames().stream().map(StockProductionHeadlessFrameFixture::row).toList();
                else if(c.equals(COMP)){
                    var source=body(COMP,0,1,false,false);rows=List.of(row(source));
                    var comparator=REG.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:comparator"),
                            "properties",new CompoundTag(Map.of("facing",new StringTag("north"),"mode",new StringTag("compare"),"powered",new StringTag("false"))))));
                    block.put(source.anchor().offset(2,0,0),comparator);
                }else if(c.equals(STALE))rows=List.of(row(body(STALE,0,1,false,false)));
                seed(root,c,rows,block);
            }
        }
    }
    public static IntSupplier allocator(){return new StockEntityIds();}
    static AutoCloseable held(PreparedCohortService.TicketedWorld owner,ChunkPos c)throws Exception{
        var level=owner.level(DIM);var hold=level.holdSpawn(c);
        try{
            for(var pos:halo(c))StockLocalBlockCommandOwnerTest.load(level,pos);
            level.promoteWaitingBodies();level.settleBetweenTicks();
            for(var pos:halo(c)){
                if(!level.fullResident(pos))throw new AssertionError("physical full halo "+pos);
                owner.liveItems(DIM).orElseThrow().activate(pos);
            }
            return hold;
        }catch(Exception|Error fail){hold.close();throw fail;}
    }
    static void turns(LiveItemEntities items,ChunkPos c,int first,int last)throws Exception{
        for(int tick=first;tick<=last;tick++)items.tick(List.of(c),tick,2);
        items.flush(last,()->{});
    }
    private record Birth(UUID uuid,float yaw,Vec3 motion,WorldgenRandom.Legacy.State random){}
    private static Birth birth(int id){
        var r=new WorldgenRandom.Legacy(RegionCounters.mix(NOW+1+GOLDEN*id));
        var uuid=new UUID((r.nextLong()&-61441L)|16384L,(r.nextLong()&4611686018427387903L)|Long.MIN_VALUE);
        r.nextFloat();float yaw=r.nextFloat()*360f;
        var motion=new Vec3(r.nextDouble()*.2-.1,.2,r.nextDouble()*.2-.1);
        return new Birth(uuid,yaw,motion,r.snapshot());
    }
    static void reserved(SavedWorldStart save,long n)throws Exception{eq(save.stockConstructorSeeds().snapshot().next(),NOW+1+GOLDEN*n,"native constructor count");}
    private static void droppedRows(List<CompoundTag> rows)throws Exception{
        eq(rows.size(),12,"all empty ordinary frames replaced by actual item rows");
        var frames=dropFrames();
        for(int i=0;i<12;i++){
            var expected=birth(27+i);var frame=frames.get(i);
            var f=rows.stream().filter(r->expected.uuid.equals(LiveItemEntities.uuid(r.children().get("UUID")))).findFirst().orElseThrow().children();
            eq(f.get("id"),new StringTag("minecraft:item"),"saved drop type");
            eq(f.get("Pos"),vec(frame.dropPosition()),"native face-offset drop position");
            eq(f.get("Motion"),vec(expected.motion),"native constructor motion");
            eq(f.get("Rotation"),new ListTag(5,List.of(new FloatTag(expected.yaw),new FloatTag(0))),"native yaw");
            eq(f.get("Age"),new ShortTag((short)0),"no same-turn item tick");
            eq(f.get("PickupDelay"),new ShortTag((short)10),"native pickup delay");
            eq(f.get("Item"),StockItemData.toSavedPlay(new Stack(StockItemData.id(frame.item()),1,List.of())),"exact own item");
        }
    }
    public static void exercise(PreparedCohortService.TicketedWorld owner,SavedWorldStart save,LiveBlockPublications pub)throws Exception{
        var disk=save.stockEntityStorage(DIM);var items=owner.liveItems(DIM).orElseThrow();
        owner.handedMillis(NOW);owner.stockGameRules().set("entity_drops",0);
        var frames=noFrames();
        try(var hold=held(owner,NO)){
            reserved(save,14);turns(items,NO,1,100);
            eq(disk.read(NO).entities(),frames.stream().map(StockProductionHeadlessFrameFixture::row).toList(),"old native check counter");
            turns(items,NO,101,101);
            var survivors=new ArrayList<>(frames.subList(0,6));survivors.add(frames.get(13));
            eq(disk.read(NO).entities(),survivors.stream().map(StockProductionHeadlessFrameFixture::row).toList(),"six supports survive, first duplicate and six unsupported break");
            reserved(save,14);eq(items.views().size(),0,"no-drop rule");
            for(var q:survivors){var p=q.support();owner.level(DIM).editable(NO).orElseThrow().world().setBlock(p.x()&15,p.y(),p.z()&15,0);}
            turns(items,NO,102,201);eq(disk.read(NO).entities().size(),7,"native second old counter");
            turns(items,NO,202,202);eq(disk.read(NO).entities(),List.of(),"all supports removed on second check");
            reserved(save,14);items.unload(NO);
        }
        owner.stockGameRules().set("entity_drops",1);
        try(var hold=held(owner,DROP)){
            reserved(save,26);turns(items,DROP,1,100);eq(items.views().size(),0,"no early drops");
            turns(items,DROP,101,101);reserved(save,38);droppedRows(disk.read(DROP).entities());
            for(int i=0;i<12;i++){
                var expected=birth(27+i);var q=dropFrames().get(i);
                var found=items.views().stream().filter(v->v.uuid().equals(expected.uuid)).findFirst().orElseThrow();
                eq(found.entity(),27+i,"native shared ID");eq(found.position(),q.dropPosition(),"live native drop position");
                eq(found.velocity(),expected.motion,"live native constructor motion");eq(found.yaw(),expected.yaw,"live native yaw");
                eq(items.bodyRandomState(expected.uuid).orElseThrow(),expected.random,"native private postbirth stream");
            }
            items.unload(DROP);
        }
        try(var hold=held(owner,COMP)){
            reserved(save,39);turns(items,COMP,1,202);reserved(save,39);
            eq(disk.read(COMP).entities(),List.of(row(body(COMP,0,1,false,false))),"unproved output receiver retained");
            eq(items.views().size(),0,"no unproved birth");
            eq(items.headlessFrameIndexRows(COMP),0,"unproved output no retained spatial owner");
        }
        try(var hold=held(owner,STALE)){
            reserved(save,40);turns(items,STALE,1,100);
            var replacement=row(body(STALE,0,1,false,true));
            disk.write(Map.of(STALE,disk.read(STALE)),Map.of(STALE,List.of(replacement)),3,()->{});
            turns(items,STALE,101,202);reserved(save,40);
            eq(disk.read(STALE).entities(),List.of(replacement),"stale physical frame survives unproved old owner");
            eq(items.views().size(),0,"no stale item birth");
            eq(items.headlessFrameIndexRows(STALE),0,"stale physical receipt retires its spatial key");
        }
        // Three broken unsupported, one duplicate, three later survivors,
        // six audible drops =13 native break sound draws.
        eq(pub.soundSeeds(DIM).getAsLong(),RegionCounters.mix(GOLDEN*14),"headless native sound draws only");
        eq(pub.drain().size(),0,"no new audience");
    }
    public static void cold(PreparedCohortService.TicketedWorld owner,SavedWorldStart save)throws Exception{
        var disk=save.stockEntityStorage(DIM);eq(disk.read(NO).entities(),List.of(),"cold removed no-drop frames");
        droppedRows(disk.read(DROP).entities());
        eq(disk.read(COMP).entities(),List.of(row(body(COMP,0,1,false,false))),"cold unproved output receiver unchanged");
        eq(disk.read(STALE).entities(),List.of(row(body(STALE,0,1,false,true))),"cold stale physical replacement retained");
        owner.stockGameRules().set("entity_drops",1);
        try(var hold=held(owner,DROP)){
            eq(owner.liveItems(DIM).orElseThrow().views().size(),12,"cold actual dropped-item admission");
        }
        System.out.println("actual empty nonfixed stock frames: all six directions, two variants, 14 no-drop/12 seeded birth receipts, duplicate face order, physical cold reopen, comparator/stale physical refusal, unchanged audience");
    }
}
