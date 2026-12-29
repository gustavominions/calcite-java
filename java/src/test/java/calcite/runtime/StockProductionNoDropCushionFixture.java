package calcite.runtime;

import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;

/** Actual exclusive OnlineWorldFactory clock-bound saved cushion root under the no-drop rule. */
public final class StockProductionNoDropCushionFixture {
    private static final String DIM="minecraft:overworld";
    private static final ChunkPos MAIN=new ChunkPos(80,90),COLD=new ChunkPos(81,90),TOGGLE=new ChunkPos(80,91),
            TRUE=new ChunkPos(79,90),MIXED=new ChunkPos(80,89),RECORD=new ChunkPos(80,92),
            TRUE_OFF=new ChunkPos(80,88),STALE=new ChunkPos(82,90);
    private static final long NOW=23456,GOLDEN=0x9e3779b97f4a7c15L;
    private static final String[] COLORS={"white","orange","red","black"},SUPPORT={"stone","dirt","bedrock","grass_block"};
    private static final String[] ALL_COLORS={"white","orange","magenta","light_blue","yellow","lime","pink","gray",
            "light_gray","cyan","purple","blue","brown","green","red","black"};
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static void eq(Object a,Object b,String why){if(!Objects.equals(a,b))throw new AssertionError(why+": "+a+" != "+b);}
    private static Vec3 at(ChunkPos c,int i){return new Vec3(c.x()*16+5.5+2*i,64,c.z()*16+8.5);}
    private static ListTag vec(Vec3 p){return new ListTag(6,List.of(new DoubleTag(p.x()),new DoubleTag(p.y()),new DoubleTag(p.z())));}
    private static CompoundTag row(ChunkPos c,int i,boolean silent){
        var p=at(c,i);var f=new LinkedHashMap<String,Tag>();
        f.put("id",new StringTag("minecraft:cushion"));f.put("UUID",LiveItemEntities.uuidTag(new UUID(1753,(long)c.x()*10_000+c.z()*10+i)));
        f.put("Pos",vec(p));f.put("Motion",vec(new Vec3(0,0,0)));
        f.put("Rotation",new ListTag(5,List.of(new FloatTag(45),new FloatTag(0))));
        f.put("block_pos",new IntArrayTag(new int[]{(int)p.x(),(int)p.y(),(int)p.z()}));
        f.put("color",new StringTag(COLORS[i]));f.put("Fire",new ShortTag((short)0));
        if(silent)f.put("Silent",new ByteTag((byte)1));return new CompoundTag(f);
    }
    private static Vec3 dropAt(int i){return new Vec3(TRUE.x()*16+3.5+3*(i%4),64+(i%2==0?0:.5),TRUE.z()*16+3.5+3*(i/4));}
    private static List<CompoundTag> dropRows(){
        var rows=new ArrayList<CompoundTag>();
        for(int i=0;i<16;i++){
            var fields=new LinkedHashMap<>(row(TRUE,i%4,i%2!=0).children());
            var p=dropAt(i);
            fields.put("Pos",vec(p));fields.put("block_pos",new IntArrayTag(new int[]{(int)p.x(),64,(int)p.z()}));
            fields.put("color",new StringTag(ALL_COLORS[i]));
            fields.put("UUID",LiveItemEntities.uuidTag(new UUID(1753,2000+i)));
            rows.add(new CompoundTag(fields));
        }
        return List.copyOf(rows);
    }
    private static List<CompoundTag> mainRows(){return List.of(row(MAIN,0,false),row(MAIN,1,true),row(MAIN,2,false),row(MAIN,3,true));}
    private static List<CompoundTag> mixedRows(){
        var boat=new CompoundTag(Map.of("id",new StringTag("minecraft:oak_boat"),
                "UUID",LiveItemEntities.uuidTag(new UUID(1753,99)),"Pos",vec(at(MIXED,1))));
        return List.of(row(MIXED,0,false),boat);
    }
    private static int block(String id){
        return id.equals("grass_block")?REG.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:grass_block"),
                "properties",new CompoundTag(Map.of("snowy",new StringTag("false")))))):REG.blockStates().decode(new StringTag("minecraft:"+id));
    }
    private static int dropSupport(int i){
        String key=switch(i%4){
            case 0->"minecraft:stone_slab[type=top,waterlogged=false]";
            case 1->"minecraft:oak_slab[type=bottom,waterlogged=false]";
            case 2->"minecraft:stone_brick_stairs[facing=north,half=bottom,shape=straight,waterlogged=false]";
            default->"minecraft:oak_stairs[facing=east,half=top,shape=outer_right,waterlogged=false]";
        };
        for(int state=0;state<REG.blockStates().size();state++)if(REG.commandText(state).equals(key))return state;
        throw new AssertionError("missing exact stock state "+key);
    }
    private static int dropSupportY(int i){return i%2==0?63:64;}
    public static void prepare(Path root)throws Exception{
        for(int dx=-2;dx<=2;dx++)for(int dz=-2;dz<=2;dz++){
            var c=new ChunkPos(MAIN.x()+dx,MAIN.z()+dz);
            List<CompoundTag> rows=c.equals(MAIN)?mainRows():c.equals(COLD)?List.of(row(COLD,0,true)):
                    c.equals(TOGGLE)?List.of(row(TOGGLE,0,false)):c.equals(TRUE)?dropRows():
                    c.equals(RECORD)?List.of(row(RECORD,0,false)):c.equals(TRUE_OFF)?List.of(row(TRUE_OFF,0,false)):
                    c.equals(STALE)?List.of(row(STALE,0,false)):c.equals(MIXED)?mixedRows():List.of();
            StockProductionConstructorFixture.seed(root,DIM,c,null,List.of(),rows);
        }
        var dir=root.resolve("dimensions/minecraft/overworld/region");
        var doc=ChunkNbtDocument.createFull(MAIN,-4);
        var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),0);
        for(int i=0;i<4;i++)palette.set(5+2*i,15,8,block(SUPPORT[i]));
        doc=doc.withSection(ChunkSectionNbt.create(3).withPalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates(),palette));
        var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));f.put("block_entities",new ListTag(0,List.of()));
        try(var region=AnvilRegionFile.open(dir,MAIN.regionX(),MAIN.regionZ(),true)){
            doc.withTag(new CompoundTag(f)).writeTo(region,AnvilCompression.DEFLATE,1);
        }
        // Native cushion_anchored sees the actual stock half/full shape
        // in the physical FULL source, not a substitute collision mock.
        var floor=ChunkNbtDocument.createFull(TRUE,-4);
        for(int sy:List.of(3,4)){
            var cells=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),0);
            for(int i=0;i<16;i++)if((dropSupportY(i)>>4)==sy){
                var pos=dropAt(i);cells.set((int)pos.x()&15,dropSupportY(i)&15,(int)pos.z()&15,dropSupport(i));
            }
            floor=floor.withSection(ChunkSectionNbt.create(sy).withPalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates(),cells));
        }
        var ff=new LinkedHashMap<>(floor.tag().children());ff.put("isLightOn",new ByteTag((byte)1));ff.put("block_entities",new ListTag(0,List.of()));
        try(var region=AnvilRegionFile.open(dir,TRUE.regionX(),TRUE.regionZ(),true)){
            floor.withTag(new CompoundTag(ff)).writeTo(region,AnvilCompression.DEFLATE,1);
        }
    }
    private static void ticks(LiveItemEntities items,ChunkPos c,int first,int last)throws Exception{
        for(int t=first;t<=last;t++)items.tick(List.of(c),t,2);
        items.flush(last,()->{});
    }
    private static void loaded(PreparedCohortService.TicketedWorld owner,ChunkPos c)throws Exception{
        StockLocalBlockCommandOwnerTest.load(owner.level(DIM),c);owner.level(DIM).promoteWaitingBodies();owner.level(DIM).settleBetweenTicks();
    }
    private static void reservations(SavedWorldStart save,int count,String why)throws Exception{
        eq(save.stockConstructorSeeds().snapshot().next(),NOW+1+GOLDEN*count,why);
    }
    public static void oldProbe(PreparedCohortService.TicketedWorld owner,SavedWorldStart save)throws Exception{
        try(var hold=StockProductionConstructorFixture.hold(owner,DIM,MAIN)){
            loaded(owner,COLD);owner.handedMillis(NOW);
            owner.stockGameRules().set("entity_drops",0);
            var items=owner.liveItems(DIM).orElseThrow();items.activate(COLD);
            ticks(items,COLD,1,101);
            eq(save.stockEntityStorage(DIM).read(COLD).entities(),List.of(),"production no-drops cushion should break at tick 101");
        }
    }
    public static void exercise(PreparedCohortService.TicketedWorld owner,SavedWorldStart save,LiveBlockPublications pub)throws Exception{
        var items=owner.liveItems(DIM).orElseThrow();var disk=save.stockEntityStorage(DIM);
        try(var hold=StockProductionConstructorFixture.hold(owner,DIM,MAIN)){
            for(var c:List.of(COLD,TOGGLE,TRUE,MIXED))loaded(owner,c);
            owner.handedMillis(NOW);owner.stockGameRules().set("entity_drops",0);
            items.activate(MAIN);reservations(save,4,"four native cushion constructors");
            ticks(items,MAIN,1,101);eq(disk.read(MAIN).entities(),mainRows(),"four full-cube support checks survive");
            for(int i=0;i<4;i++){var p=at(MAIN,i);owner.level(DIM).editable(MAIN).orElseThrow().world().setBlock((int)p.x()&15,63,(int)p.z()&15,0);}
            ticks(items,MAIN,102,201);eq(disk.read(MAIN).entities(),mainRows(),"support break waits for the old counter");
            ticks(items,MAIN,202,202);eq(disk.read(MAIN).entities(),List.of(),"four real no-drop support breaks");
            eq(items.views().size(),0,"no fresh items");reservations(save,4,"no drop-body reservation");
            items.unload(MAIN);items.activate(MAIN);eq(disk.read(MAIN).entities(),List.of(),"cold retired cushion rows remain gone");
            items.activate(COLD);reservations(save,5,"cold source constructor");
            ticks(items,COLD,1,100);eq(disk.read(COLD).entities(),List.of(row(COLD,0,true)),"not due yet");
            items.unload(COLD);items.activate(COLD);reservations(save,6,"re-admitted cold root");
            var stale=items.prepareResidents(List.of(COLD),Map.of(COLD,1L));
            eq(items.tickPrepared(stale,List.of(COLD),Map.of(COLD,2L),101,2),false,"stale cut does not advance");
            ticks(items,COLD,101,200);eq(disk.read(COLD).entities(),List.of(row(COLD,0,true)),"cold transient timer restarts");
            ticks(items,COLD,201,201);eq(disk.read(COLD).entities(),List.of(),"cold Silent no-drop break");
            items.activate(TOGGLE);reservations(save,7,"toggle constructor");
            ticks(items,TOGGLE,1,100);owner.stockGameRules().set("entity_drops",1);
            ticks(items,TOGGLE,101,101);owner.stockGameRules().set("entity_drops",0);
            ticks(items,TOGGLE,102,305);
            eq(disk.read(TOGGLE).entities(),List.of(row(TOGGLE,0,false)),"rule transition permanently retires private receipt");
            reservations(save,7,"toggle never spawns a guessed drop");
            items.activate(MIXED);reservations(save,8,"mixed first root's constructor only");
            ticks(items,MIXED,1,202);eq(disk.read(MIXED).entities(),mixedRows(),"unknown native owner order retained");
            eq(items.views().size(),0,"no guessed drops in negative cuts");
            eq(pub.soundSeeds(DIM).getAsLong(),RegionCounters.mix(GOLDEN*3),"two audible breaks, no other level sound draw");
            reservations(save,8,"no extra constructor after mixed uncertain order");
            eq(pub.drain().size(),0,"no audience publication");
        }
        System.out.println("actual factory no-drop cushion: four native support survivors and breaks, one Silent cold break, eight ordered constructor reservations, exactly two level sound seeds, zero item births/packets; stale cut, rule transition and opaque mixed order refused");
    }
    private record Birth(UUID uuid,float yaw,Vec3 motion,WorldgenRandom.Legacy.State random){}
    private static Birth expectedBirth(int id){
        // Native Seeds.take -> Body.new UUID -> ItemEntity.made bob/yaw -> new motion.
        var random=new WorldgenRandom.Legacy(RegionCounters.mix(NOW+1+GOLDEN*id));
        var uuid=new UUID((random.nextLong()&-61441L)|16384L,(random.nextLong()&4611686018427387903L)|Long.MIN_VALUE);
        random.nextFloat();float yaw=random.nextFloat()*360f;
        var motion=new Vec3(random.nextDouble()*.2-.1,.2,random.nextDouble()*.2-.1);
        return new Birth(uuid,yaw,motion,random.snapshot());
    }
    private static void physicalDrops(List<CompoundTag> rows)throws Exception{
        eq(rows.size(),16,"all physical cushion rows replaced");
        for(int i=0;i<16;i++){
            var birth=expectedBirth(17+i);
            var fields=rows.stream().filter(r->birth.uuid().equals(LiveItemEntities.uuid(r.children().get("UUID"))))
                    .findFirst().orElseThrow().children();
            eq(fields.get("id"),new StringTag("minecraft:item"),"physical colored drop ID");
            eq(fields.get("Pos"),vec(dropAt(i)),"native saved drop position");
            eq(fields.get("Motion"),vec(birth.motion()),"native saved drop motion");
            eq(fields.get("Rotation"),new ListTag(5,List.of(new FloatTag(birth.yaw()),new FloatTag(0))),"native saved drop yaw");
            eq(fields.get("Age"),new ShortTag((short)0),"native no same-turn age");
            eq(fields.get("PickupDelay"),new ShortTag((short)10),"native pickup delay");
            eq(fields.get("Item"),StockItemData.toSavedPlay(new calcite.wire.ScalarItemStacks.Stack(
                    StockItemData.id("minecraft:"+ALL_COLORS[i]+"_cushion"),1,List.of())),"native saved single colored item");
        }
    }
    public static void coldLease(PreparedCohortService.TicketedWorld owner,SavedWorldStart save,LiveBlockPublications pub,boolean recording)throws Exception{
        var disk=save.stockEntityStorage(DIM);
        try(var hold=StockProductionConstructorFixture.hold(owner,DIM,MAIN)){
            for(var c:List.of(COLD,TRUE,RECORD,TRUE_OFF,STALE))loaded(owner,c);
            eq(disk.read(MAIN).entities(),List.of(),"physical cold main removals");
            eq(disk.read(COLD).entities(),List.of(),"physical cold silent removal");
            owner.handedMillis(NOW);owner.stockGameRules().set("entity_drops",1);
            var items=owner.liveItems(DIM).orElseThrow();
            if(recording){
                // A separate actual recorded factory still refuses the fresh root,
                // and the preceding normal factory's sixteen drop rows are durable.
                physicalDrops(disk.read(TRUE).entities());
                eq(disk.read(TRUE_OFF).entities(),List.of(),"true-to-false no-drop preserved");
                eq(disk.read(STALE).entities(),List.of(row(STALE,1,true)),"stale row preserved");
                items.activate(RECORD);ticks(items,RECORD,1,202);
                eq(disk.read(RECORD).entities(),List.of(row(RECORD,0,false)),"recording refuses native drop receipt");
                eq(save.stockConstructorSeeds().snapshot().next(),0L,"recording never reserves");
                eq(pub.soundSeeds(DIM).getAsLong(),RegionCounters.mix(GOLDEN),"recording no unsupported sound draw");
                eq(items.views().size(),0,"recording no unsupported fresh item");
                items.activate(TRUE);
                eq(items.views().size(),16,"cold existing item owner re-admits all actual saved drops");
                for(var view:items.views()){
                    int i=-1;for(int n=0;n<16;n++)if(expectedBirth(17+n).uuid().equals(view.uuid())){i=n;break;}
                    if(i<0)throw new AssertionError("unknown cold drop");
                    eq(view.position(),dropAt(i),"cold owned drop position");
                    eq(view.stack().item(),StockItemData.id("minecraft:"+ALL_COLORS[i]+"_cushion"),"cold colored stack");
                }
                eq(save.stockConstructorSeeds().snapshot().next(),0L,"cold recording existing item owner keeps legacy seed path");
                return;
            }
            items.activate(TRUE);reservations(save,16,"sixteen native cushion constructors");
            ticks(items,TRUE,1,101);eq(disk.read(TRUE).entities(),dropRows(),"all sixteen native dry slab/stair outlines survive due check");
            reservations(save,16,"no births while native anchors survive");
            for(int i=0;i<16;i++){
                var p=dropAt(i);owner.level(DIM).editable(TRUE).orElseThrow().world().setBlock((int)p.x()&15,dropSupportY(i),(int)p.z()&15,0);
            }
            ticks(items,TRUE,102,201);eq(disk.read(TRUE).entities(),dropRows(),"all native old counters not due");
            ticks(items,TRUE,202,202);reservations(save,32,"sixteen fresh native drop constructors");
            eq(items.views().size(),16,"all sixteen physical drops");
            physicalDrops(disk.read(TRUE).entities());
            for(int i=0;i<16;i++){
                var birth=expectedBirth(17+i);var view=items.views().get(i);
                eq(view.entity(),17+i,"exact shared next ID");eq(view.uuid(),birth.uuid(),"native generated UUID");
                eq(view.position(),dropAt(i),"exact drop position");eq(view.velocity(),birth.motion(),"exact private new motion");
                eq(view.yaw(),birth.yaw(),"exact constructor yaw");eq(view.stack().count(),1,"native stack count");
                eq(view.stack().item(),StockItemData.id("minecraft:"+ALL_COLORS[i]+"_cushion"),"native stock dye");
                eq(items.bodyRandomState(view.uuid()).orElseThrow(),birth.random(),"native private postbirth stream");
            }
            eq(pub.drain().size(),0,"no audience publication");
            items.unload(TRUE);
            // A receipt admitted with drops enabled may see the stock rule
            // disabled before its actual break; no native constructor then.
            items.activate(TRUE_OFF);reservations(save,33,"next cushion constructor");
            ticks(items,TRUE_OFF,1,100);owner.stockGameRules().set("entity_drops",0);
            ticks(items,TRUE_OFF,101,101);reservations(save,33,"disabled drops draw no constructor");
            eq(disk.read(TRUE_OFF).entities(),List.of(),"true-to-false break still removes");
            // Stale physical row before a due check cannot draw a drop or sound.
            owner.stockGameRules().set("entity_drops",1);
            items.activate(STALE);reservations(save,34,"stale admitted source constructor");
            ticks(items,STALE,1,100);
            var replacement=row(STALE,1,true);
            disk.write(Map.of(STALE,disk.read(STALE)),Map.of(STALE,List.of(replacement)),3,()->{});
            ticks(items,STALE,101,101);reservations(save,34,"stale owner no new constructor");
            eq(disk.read(STALE).entities(),List.of(replacement),"stale physical occupant remains");
            eq(items.views().size(),0,"no extra birth after prior drops unloaded");
            eq(pub.soundSeeds(DIM).getAsLong(),RegionCounters.mix(GOLDEN*10),"eight audible births plus one ordinary no-drop sound");
            eq(pub.drain().size(),0,"no added recipient packet");
        }
        System.out.println("actual factory seeded cushion drops: sixteen physical slab/stair survivors, sixteen dye ItemEntity births/UUID/motion/yaw/postbirth RNG, exact shared IDs17..32, true-to-false no draw, physical stale refusal and no audience");
    }
}
