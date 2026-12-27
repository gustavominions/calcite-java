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
            TRUE=new ChunkPos(79,90),MIXED=new ChunkPos(80,89);
    private static final long NOW=23456,GOLDEN=0x9e3779b97f4a7c15L;
    private static final String[] COLORS={"white","orange","red","black"},SUPPORT={"stone","dirt","bedrock","grass_block"};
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
    public static void prepare(Path root)throws Exception{
        for(int dx=-2;dx<=2;dx++)for(int dz=-2;dz<=2;dz++){
            var c=new ChunkPos(MAIN.x()+dx,MAIN.z()+dz);
            List<CompoundTag> rows=c.equals(MAIN)?mainRows():c.equals(COLD)?List.of(row(COLD,0,true)):
                    c.equals(TOGGLE)?List.of(row(TOGGLE,0,false)):c.equals(TRUE)?List.of(row(TRUE,0,false)):
                    c.equals(MIXED)?mixedRows():List.of();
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
    public static void coldLease(PreparedCohortService.TicketedWorld owner,SavedWorldStart save,LiveBlockPublications pub,boolean recording)throws Exception{
        var disk=save.stockEntityStorage(DIM);
        try(var hold=StockProductionConstructorFixture.hold(owner,DIM,MAIN)){
            loaded(owner,COLD);loaded(owner,TRUE);
            eq(disk.read(MAIN).entities(),List.of(),"physical cold main removals");
            eq(disk.read(COLD).entities(),List.of(),"physical cold silent removal");
            owner.handedMillis(NOW);owner.stockGameRules().set("entity_drops",recording?0:1);
            var items=owner.liveItems(DIM).orElseThrow();items.activate(TRUE);
            ticks(items,TRUE,1,202);
            eq(disk.read(TRUE).entities(),List.of(row(TRUE,0,false)),recording?"recording still refuses native no-drop receipt":"production true-drop root still opaque");
            eq(save.stockConstructorSeeds().snapshot().next(),0L,"no unsupported root reservation");
            eq(pub.soundSeeds(DIM).getAsLong(),RegionCounters.mix(GOLDEN),"no unsupported level sound draw");
            eq(items.views().size(),0,"no unsupported fresh item");
        }
    }
}
