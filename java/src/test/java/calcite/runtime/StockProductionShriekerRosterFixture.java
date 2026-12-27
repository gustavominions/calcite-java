package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;

/** Physical ordinary arrow/sensor/tendrils source for the actual factory roster. */
public final class StockProductionShriekerRosterFixture {
    public static final String DIM="minecraft:the_nether";
    public static final UUID PLAYER=new UUID(1753,601),ARROW=new UUID(1753,602);
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static final ChunkPos C=new ChunkPos(0,0);
    public static final BlockPos SENSOR=new BlockPos(8,64,8),SHRIEKER=new BlockPos(11,64,8);
    private static final CompoundTag EMPTY=new CompoundTag(Map.of("selector",new CompoundTag(Map.of("tick",new LongTag(-1))),"event_delay",new IntTag(0)));
    private static final int OFF=state("sculk_sensor","sculk_sensor_phase","inactive","power","0","waterlogged","false"),
            ACTIVE=state("sculk_sensor","sculk_sensor_phase","active","power","8","waterlogged","false"),
            ARMED=state("sculk_shrieker","can_summon","false","shrieking","false","waterlogged","false"),
            SHRIEKING=state("sculk_shrieker","can_summon","false","shrieking","true","waterlogged","false");
    private static int state(String name,String... kv){
        if(kv.length==0)return REG.blockStates().decode(new StringTag("minecraft:"+name));
        var fields=new LinkedHashMap<String,Tag>();for(int i=0;i<kv.length;i+=2)fields.put(kv[i],new StringTag(kv[i+1]));
        return REG.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+name),"properties",new CompoundTag(fields))));
    }
    private static void eq(Object a,Object b,String why){if(!Objects.equals(a,b))throw new AssertionError(why+": "+a+" != "+b);}
    private static CompoundTag event(String name,Vec3 at,float distance,boolean owner){
        var f=new LinkedHashMap<String,Tag>();f.put("game_event",new StringTag("minecraft:"+name));
        f.put("source",LiveItemEntities.uuidTag(ARROW));if(owner)f.put("projectile_owner",LiveItemEntities.uuidTag(PLAYER));
        f.put("pos",new ListTag(6,List.of(new DoubleTag(at.x()),new DoubleTag(at.y()),new DoubleTag(at.z()))));f.put("distance",new FloatTag(distance));return new CompoundTag(f);
    }
    private static final CompoundTag LAND=event("projectile_land",new Vec3(4.5,64.5,8.5),4F,false),
            TENDRILS=event("sculk_sensor_tendrils_clicking",new Vec3(8.5,64.5,8.5),3F,true);
    private static CompoundTag listener(CompoundTag e,int delay){return new CompoundTag(Map.of("selector",new CompoundTag(Map.of("tick",new LongTag(-1))),"event",e,"event_delay",new IntTag(delay)));}
    private static CompoundTag candidate(CompoundTag e,long time){return new CompoundTag(Map.of("selector",new CompoundTag(Map.of("event",e,"tick",new LongTag(time))),"event_delay",new IntTag(0)));}
    private static CompoundTag row(BlockPos p,CompoundTag listener,int value){
        boolean sensor=p.equals(SENSOR);
        return new CompoundTag(Map.of("id",new StringTag("minecraft:"+(sensor?"sculk_sensor":"sculk_shrieker")),
                "x",new IntTag(p.x()),"y",new IntTag(p.y()),"z",new IntTag(p.z()),"listener",listener,
                sensor?"last_vibration_frequency":"warning_level",new IntTag(value)));
    }
    public static void prepare(Path root,boolean headless)throws Exception{
        var dir=root.resolve("dimensions/minecraft/the_nether");
        Files.createDirectories(dir.resolve("region"));Files.createDirectories(dir.resolve("entities"));
        var floor=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),0);
        for(int x=0;x<16;x++)for(int z=0;z<16;z++)floor.set(x,15,z,state("netherrack"));
        var section=ChunkSectionNbt.create(3).withPalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates(),floor);
        for(int x=-4;x<=4;x++)for(int z=-4;z<=4;z++){
            var at=new ChunkPos(x,z);var doc=ChunkNbtDocument.createFull(at,0).withSection(section);
            var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));
            List<CompoundTag> rows=List.of();
            if(at.equals(C)){
                var blocks=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),0);
                if(!headless){
                    blocks.set(4,0,8,state("stone"));blocks.set(8,0,8,OFF);
                    rows=List.of(row(SENSOR,listener(LAND,1),5),row(SHRIEKER,EMPTY,3));
                }else rows=List.of(row(SHRIEKER,candidate(TENDRILS,-1),3));
                blocks.set(11,0,8,ARMED);
                doc=doc.withSection(ChunkSectionNbt.create(4).withPalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates(),blocks));
                f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));
            }
            f.put("block_entities",new ListTag(rows.isEmpty()?0:10,new ArrayList<Tag>(rows)));
            try(var region=AnvilRegionFile.open(dir.resolve("region"),at.regionX(),at.regionZ(),false)){
                doc.withTag(new CompoundTag(f)).writeTo(region,AnvilCompression.DEFLATE,1);
            }
        }
        if(!headless){
            var rootRow=new LinkedHashMap<>(StockEmbeddedArrowSourceTest.row(1,PLAYER,new Vec3(4.5,64.25,8.5),1199,7).children());
            rootRow.put("UUID",LiveItemEntities.uuidTag(ARROW));
            new ItemEntityAnvil(dir.resolve("entities")).initializeIfAbsent(C,List.of(new CompoundTag(rootRow)),0,()->{});
        }
    }
    public static boolean held(PreparedCohortService.TicketedWorld owner){
        try{var level=owner.level(DIM);
            for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)if(!level.blocksTicking(new ChunkPos(x,z))||!level.fullResident(new ChunkPos(x,z)))return false;
            return true;
        }catch(java.io.IOException failure){throw new java.io.UncheckedIOException(failure);}
    }
    public static int positiveObservation(PreparedCohortService.TicketedWorld owner)throws Exception{
        var world=owner.liveHooks(DIM).orElseThrow().world();
        var sensor=world.state(SENSOR).orElse(-1);var shrieker=world.state(SHRIEKER).orElse(-1);
        if(sensor==ACTIVE){
            eq(world.blockEntity(SENSOR).orElseThrow(),row(SENSOR,EMPTY,2),"physical active sensor");
            var target=world.blockEntity(SHRIEKER).orElseThrow();
            if(shrieker==SHRIEKING){eq(target,row(SHRIEKER,EMPTY,0),"physical timed shriek");return 2;}
            var carried=(CompoundTag)target.children().get("listener");var selector=(CompoundTag)carried.children().get("selector");
            var event=carried.children().get("event");if(event==null)event=selector.children().get("event");
            eq(event,TENDRILS,"actual carried arrow owner/source from native sensor");
            return 1;
        }
        return 0;
    }
    public static void physicalPositive(Path root)throws Exception{
        var region=root.resolve("dimensions/minecraft/the_nether/region");var entities=new ItemEntityAnvil(root.resolve("dimensions/minecraft/the_nether/entities"));
        try(var file=AnvilRegionFile.openReadOnly(region,0,0)){
            var doc=ChunkNbtDocument.readFrom(file,C).orElseThrow();var rows=(ListTag)doc.tag().children().get("block_entities");
            eq(rows.elements().contains(row(SHRIEKER,EMPTY,0)),true,"physical shrieker saved receipt");
            eq(entities.read(C).entities(),List.of(),"expired physical arrow row removed");
        }
    }
    public static void headless(PreparedCohortService.TicketedWorld owner,LiveBlockPublications pub,boolean consume)throws Exception{
        var level=owner.level(DIM);
        try(var hold=StockProductionConstructorFixture.hold(owner,DIM,C)){
            for(var at:List.copyOf(level.fullDemand()))StockLocalBlockCommandOwnerTest.load(level,at);
            level.promoteWaitingBodies();level.settleBetweenTicks();
            owner.arrowVibrationPlayers(Set.of());
            var world=owner.liveHooks(DIM).orElseThrow().world();
            var marker=world.blockEntity(SHRIEKER).orElseThrow();
            eq(marker,row(SHRIEKER,candidate(TENDRILS,-1),3),"cold headless saved listener");
            // The same carried source has no online responsible player in
            // any level. Native onReceiveVibration ends it without shriek.
            for(int i=0;i<3;i++)owner.liveHooks(DIM).orElseThrow().blockEntities(Set.of(SHRIEKER.chunk()));
            eq(world.state(SHRIEKER).orElseThrow(),ARMED,"no shriek / no warning");
            eq(world.blockEntity(SHRIEKER).orElseThrow(),consume?row(SHRIEKER,EMPTY,3):marker,"physical headless listener "+(consume?"consumed":"remains on recording route"));
            eq(pub.drain().size(),0,"no absent-player outgoing event");
            eq(owner.liveItems(DIM).orElseThrow().views().size(),0,"no new entity authority");
        }
    }
    public static void physicalHeadless(Path root,boolean consume)throws Exception{
        try(var file=AnvilRegionFile.openReadOnly(root.resolve("dimensions/minecraft/the_nether/region"),0,0)){
            var rows=(ListTag)ChunkNbtDocument.readFrom(file,C).orElseThrow().tag().children().get("block_entities");
            eq(rows.elements(),List.of(row(SHRIEKER,consume?EMPTY:candidate(TENDRILS,-1),3)),"cold headless warning/listener receipt");
        }
    }
}
