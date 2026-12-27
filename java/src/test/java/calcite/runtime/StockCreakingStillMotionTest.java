package calcite.runtime;

import calcite.game.*;
import calcite.game.BlockPos;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Physical saved NoAI stock creaking delta snap and inert neutral ground without travel. */
public final class StockCreakingStillMotionTest {
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final BlockPos MATCH=new BlockPos(8,64,8),MISMATCH=new BlockPos(9,64,8);
    private static final UUID ID=new UUID(1741,1);
    private static final Vec3 FEET=new Vec3(8.5,75,8.5);
    private static final List<Vec3> DELTAS=List.of(new Vec3(Math.nextDown(.003),-.003,Math.nextUp(.003)),
            new Vec3(-Math.nextDown(.003),.75,-.006));
    private static final String[] FLOORS={"air","stone","dirt","grass_block[snowy=false]","bedrock"};
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static void eq(Object a,Object b,String why){if(!Objects.equals(a,b))throw new AssertionError(why+": "+a+" != "+b);}
    private static ListTag vec(Vec3 p){return new ListTag(6,List.of(new DoubleTag(p.x()),new DoubleTag(p.y()),new DoubleTag(p.z())));}
    private static CompoundTag saved(boolean orphan,boolean ground,boolean gravity,Vec3 motion,Vec3 feet){
        var f=new LinkedHashMap<>(StockCreakingOrphanDeathTest.row(orphan?MISMATCH:MATCH).children());
        f.put("Pos",vec(feet));f.put("Motion",vec(motion));f.put("OnGround",new ByteTag((byte)(ground?1:0)));
        if(!gravity)f.put("NoGravity",new ByteTag((byte)1));return new CompoundTag(f);
    }
    private static CompoundTag expected(CompoundTag before,Vec3 motion,int death){
        // Source ai_start_as snaps X, then Z, then Y independently. No
        // client damping, gravity, friction or travel on NoAI. Keep exact
        // threshold and its one-ULP neighbors, including negative values.
        double x=Math.abs(motion.x())<.003?0:motion.x(),z=Math.abs(motion.z())<.003?0:motion.z(),y=Math.abs(motion.y())<.003?0:motion.y();
        var f=new LinkedHashMap<>(before.children());f.put("Motion",vec(new Vec3(x,y,z)));
        if(death>0){f.put("Health",new FloatTag(0));f.put("DeathTime",new ShortTag((short)death));}
        return new CompoundTag(f);
    }
    private static void floor(StockSavedCreakingHomeTest.Store store,String kind)throws Exception{
        store.load(COL);if(kind.equals("air"))return;
        var doc=store.read(COL).orElseThrow();var section=doc.section(4).orElseThrow();
        var palette=section.palette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates()).orElseThrow();
        int id=REG.blockStates().decode(kind.equals("grass_block[snowy=false]")?new CompoundTag(Map.of(
                "id",new StringTag("minecraft:grass_block"),"properties",new CompoundTag(Map.of("snowy",new StringTag("false"))))):
                new StringTag("minecraft:"+(kind.equals("gap")?"stone":kind)));
        for(int x=0;x<16;x++)for(int z=0;z<16;z++)if(!kind.equals("gap")||x!=8||z!=8)palette.set(x,10,z,id);
        store.write(doc.withSection(section.withPalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates(),palette)));
    }
    private static final class NativeRandom {
        WorldgenRandom.Legacy body;int silence,due;
        NativeRandom(int id){body=new WorldgenRandom.Legacy(RegionCounters.mix(0x1741L^(long)id));
            body.nextLong();body.nextLong();body.nextFloat();for(int i=0;i<4;i++)body.nextInt(20);}
        void ambient(){int draw=body.nextInt(1000);boolean heard=draw<silence;silence++;if(heard){silence=-80;body.nextFloat();body.nextFloat();due++;}}
    }
    private static void trajectory(TicketedStockLevel level,Path root,String floor,boolean orphan,boolean gravity,Vec3 motion)throws Exception{
        boolean ground=!floor.equals("air");var r=saved(orphan,ground,gravity,motion,FEET);
        var disk=new ItemEntityAnvil(root);disk.initializeIfAbsent(COL,List.of(r),0,()->{});
        var ids=new AtomicInteger();var sounds=new AtomicInteger();var owner=StockCreakingProtectedIdleTest.owner(level,disk,ids,sounds);
        var random=new NativeRandom(1);int previousDue=0;
        var demand=List.copyOf(level.fullDemand());
        eq(owner.savedCreakingHomes().getFirst().heldHeartMatch(),Optional.of(!orphan),"actual heart relation");
        for(int i=1;i<=20;i++){
            if(!orphan)random.ambient();
            owner.tick(List.of(COL),i,2);owner.flush(i,()->{});
            eq(disk.read(COL).entities(),orphan&&i==20?List.of():List.of(expected(r,motion,orphan?i:0)),
                    floor+" orphan="+orphan+" gravity="+gravity+" motion="+motion+" exact cut "+i);
            if(!orphan||i<20)eq(owner.savedCreakingRandomState(ID).orElseThrow(),random.body.snapshot(),"native private stream "+i);
            eq(sounds.get(),previousDue+random.due,"only native ambient sound draws");
            eq(owner.mobViews().isEmpty(),true,"no generic active mob");eq(owner.views().isEmpty(),true,"no drops");
            if(i==7){
                previousDue+=random.due;owner.unload(COL);owner=StockCreakingProtectedIdleTest.owner(level,new ItemEntityAnvil(root),ids,sounds);
                random=new NativeRandom(2);eq(owner.savedCreakingRandomState(ID).orElseThrow(),random.body.snapshot(),"physical cold constructor");
                eq(disk.read(COL).entities(),List.of(expected(r,motion,orphan?7:0)),"physical saved retained delta");
            }
        }
        eq(ids.get(),2,"only two source constructors");eq(List.copyOf(level.fullDemand()),demand,"no new demand");
    }
    private static void refused(TicketedStockLevel level,Path root,String kind)throws Exception{
        Vec3 motion=kind.equals("oversize")?new Vec3(1.00001,0,0):kind.equals("signed zero")?new Vec3(-0.0,0,0):DELTAS.getFirst();
        Vec3 p=kind.equals("off support")?new Vec3(FEET.x(),FEET.y()+.01,FEET.z()):FEET;
        var r=saved(false,true,true,motion,p);var disk=new ItemEntityAnvil(root);disk.initializeIfAbsent(COL,List.of(r),0,()->{});
        var ids=new AtomicInteger();var sounds=new AtomicInteger();var owner=StockCreakingProtectedIdleTest.owner(level,disk,ids,sounds);
        var before=owner.savedCreakingRandomState(ID);for(int i=1;i<=40;i++)owner.tick(List.of(COL),i,2);owner.flush(40,()->{});
        eq(disk.read(COL).entities(),List.of(r),kind+" preserved opaque/unsupported physical row");
        eq(owner.savedCreakingRandomState(ID),before,kind+" no ambient draw");eq(sounds.get(),0,kind+" no level sound draw");
    }
    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("stock-creaking-motion");int cases=0;
        try{
            for(String ground:FLOORS){
                var store=new StockSavedCreakingHomeTest.Store(root.resolve(ground).resolve("terrain"));floor(store,ground);
                try(var level=TicketedStockReadinessTest.level(store);var held=level.holdSpawn(COL)){
                    level.settleBetweenTicks();level.startWork(COL,true);level.startWork(COL,false);
                    for(boolean orphan:new boolean[]{false,true})for(boolean gravity:new boolean[]{false,true})for(Vec3 v:DELTAS)
                        trajectory(level,root.resolve(ground).resolve("case-"+(++cases)),ground,orphan,gravity,v);
                    if(ground.equals("stone"))for(String control:List.of("oversize","signed zero","off support"))refused(level,root.resolve(control),control);
                    if(ground.equals("air"))refused(level,root.resolve("missing support"),"missing support");
                }
            }
            for(String kind:List.of("gap","magma_block")){
                var store=new StockSavedCreakingHomeTest.Store(root.resolve(kind).resolve("terrain"));floor(store,kind);
                try(var level=TicketedStockReadinessTest.level(store);var held=level.holdSpawn(COL)){
                    level.settleBetweenTicks();level.startWork(COL,true);level.startWork(COL,false);refused(level,root.resolve(kind).resolve("residue"),kind);
                }
            }
            System.out.println("StockCreakingStillMotionTest: "+cases+" physical stock air/neutral support trajectories, "+(cases*20)+" turns, "+cases+" Anvil cold reopens, 20 orphan removals, 6 refusal controls; exact native f64 threshold and unchanged OnGround/Pos");
        }finally{try(var files=Files.walk(root)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}
