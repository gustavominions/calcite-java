package calcite.runtime;

import calcite.game.*;
import calcite.game.BlockPos;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Native unprotected cold NoAI creaking's ordinary terminal health/death branch. */
public final class StockCreakingOrphanDeathTest {
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final UUID ID=new UUID(1741,1);
    private static final BlockPos MISMATCH=new BlockPos(9,64,8),MATCH=new BlockPos(8,64,8),UNHELD=new BlockPos(24,64,8);
    private static final Vec3 BODY=new Vec3(8.5,75,8.5);
    private static void eq(Object a,Object b,String why){if(!Objects.equals(a,b))throw new AssertionError(why+": "+a+" != "+b);}
    private static ListTag vec(Vec3 p){return new ListTag(6,List.of(new DoubleTag(p.x()),new DoubleTag(p.y()),new DoubleTag(p.z())));}
    private static CompoundTag row(BlockPos home){
        var f=new LinkedHashMap<String,Tag>();
        f.put("id",new StringTag("minecraft:creaking"));f.put("Pos",vec(BODY));f.put("Motion",vec(new Vec3(0,0,0)));
        f.put("Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))));
        f.put("fall_distance",new DoubleTag(0));f.put("Fire",new ShortTag((short)0));f.put("Air",new ShortTag((short)300));
        f.put("OnGround",new ByteTag((byte)0));f.put("Invulnerable",new ByteTag((byte)0));f.put("PortalCooldown",new IntTag(0));
        f.put("UUID",LiveItemEntities.uuidTag(ID));f.put("Health",new FloatTag(1));f.put("HurtTime",new ShortTag((short)0));
        f.put("DeathTime",new ShortTag((short)0));f.put("AbsorptionAmount",new FloatTag(0));
        f.put("current_impulse_context_reset_grace_time",new IntTag(0));f.put("attributes",new ListTag(0,List.of()));
        f.put("FallFlying",new ByteTag((byte)0));f.put("Brain",new CompoundTag(Map.of("memories",new CompoundTag(Map.of()))));
        f.put("CanPickUpLoot",new ByteTag((byte)0));f.put("PersistenceRequired",new ByteTag((byte)1));
        f.put("LeftHanded",new ByteTag((byte)0));f.put("NoAI",new ByteTag((byte)1));
        f.put("home_pos",new IntArrayTag(new int[]{home.x(),home.y(),home.z()}));return new CompoundTag(f);
    }
    private static LiveItemEntities owner(TicketedStockLevel level,ItemEntityAnvil disk,AtomicInteger ids,RegionCounters.Seeds seeds)throws Exception{
        var play=new LivePlayWorld(level,true,e->{throw new AssertionError("unexpected terrain edit");});
        var shapes=MovementShapeCatalog.builtin();var p=new LiveItemPhysics(level,shapes,-64,320,play,false,true);
        var fluids=new LiveFluidWorld(play,shapes,new LiveFluidWorld.Effects(){
            public void destroyWithDrops(BlockPos p,int n){throw new AssertionError();}
            public void event(BlockPos p,int id,int data){throw new AssertionError();}
            public void sound(BlockPos p,String id){throw new AssertionError();}
            public void blockChanged(BlockPos p){throw new AssertionError();}
        },new Random(1),1,2,false,true,true);
        p.residentFluids(new LiveFluidCurrents(play,fluids));
        var o=new LiveItemEntities(p,disk,ids::incrementAndGet,()->{throw new AssertionError("unexpected body birth/drop");});
        o.bindBodySeeds(seeds,()->74);o.bindSavedCreakingHomes();o.activate(COL);return o;
    }
    private static CompoundTag expected(CompoundTag before,int death){
        var f=new LinkedHashMap<>(before.children());f.put("Health",new FloatTag(0));f.put("DeathTime",new ShortTag((short)death));
        return new CompoundTag(f);
    }
    private static void ordinary(TicketedStockLevel level,Path root,boolean cold)throws Exception{
        var r=row(MISMATCH);eq(StockSavedCreakingHome.terminalDeath(r),0,"canonical orphan death state");
        var disk=new ItemEntityAnvil(root);disk.initializeIfAbsent(COL,List.of(r),0,()->{});
        var ids=new AtomicInteger();var seeds=new RegionCounters.Seeds(null,0);var witness=new RegionCounters.Seeds(null,0);
        var o=owner(level,disk,ids,seeds);witness.take(1,74);
        eq(o.savedCreakingHomes().getFirst().heldHeartMatch(),Optional.of(false),"actual loaded wrong heart UUID");
        var before=List.copyOf(level.fullDemand());
        var stale=o.prepareResidents(List.of(COL),Map.of(COL,1L));
        eq(o.tickPrepared(stale,List.of(COL),Map.of(COL,2L),0,2),false,"stale owner does not advance death");
        o.tick(List.of(),0,2);o.flush(0,()->{});eq(disk.read(COL).entities(),List.of(r),"inactive turn does not advance death");
        for(int t=1;t<=20;t++){
            o.tick(List.of(COL),t,2);o.flush(t,()->{});
            eq(disk.read(COL).entities(),t==20?List.of():List.of(expected(r,t)),"native physical Health/DeathTime turn "+t);
            eq(o.savedCreakingHomes().isEmpty(),true,"no stale alive home receipt");
            eq(o.mobViews().isEmpty(),true,"no generic mob/AI admission");eq(o.views().isEmpty(),true,"no attributed loot/body birth");
            if(cold&&t==7){
                o.unload(COL);o=owner(level,new ItemEntityAnvil(root),ids,seeds);witness.take(2,74);
                eq(ids.get(),2,"cold native constructor reservation of canonical dying root");
                eq(disk.read(COL).entities(),List.of(expected(r,7)),"physical cold death time");
            }
        }
        eq(ids.get(),cold?2:1,"no extra constructor");
        eq(seeds.snapshot(),witness.snapshot(),"only source constructor seed draws");
        eq(List.copyOf(level.fullDemand()),before,"no new terrain/ticket demand");
    }
    private static void refused(TicketedStockLevel level,Path root,String kind)throws Exception{
        var f=new LinkedHashMap<>(row(kind.equals("protected")?MATCH:kind.equals("unheld")?UNHELD:MISMATCH).children());
        if(kind.equals("ai"))f.remove("NoAI");
        if(kind.equals("brain"))f.put("Brain",new CompoundTag(Map.of("memories",new CompoundTag(Map.of("custom",new IntTag(1))))));
        if(kind.equals("attributes"))f.put("attributes",new ListTag(10,List.of(new CompoundTag(Map.of("id",new StringTag("minecraft:gravity"),"base",new DoubleTag(.1))))));
        if(kind.equals("motion"))f.put("Motion",vec(new Vec3(.01,0,0)));
        if(kind.equals("fire"))f.put("Fire",new ShortTag((short)20));
        var r=new CompoundTag(f);var rows=new ArrayList<CompoundTag>();rows.add(r);
        if(kind.equals("opaque"))rows.add(new CompoundTag(Map.of("id",new StringTag("minecraft:oak_boat"),
                "UUID",LiveItemEntities.uuidTag(new UUID(1741,98)),"Pos",vec(new Vec3(7.5,75,7.5)))));
        var disk=new ItemEntityAnvil(root);disk.initializeIfAbsent(COL,rows,0,()->{});
        var ids=new AtomicInteger();var seeds=new RegionCounters.Seeds(null,0);var o=owner(level,disk,ids,seeds);
        var blocks=level.editable(COL).orElseThrow().world();
        if(kind.equals("wet"))blocks.setBlock(8,75,8,VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:water")));
        if(kind.equals("player")){
            var p=BODY;var z=new Vec3(0,0,0);var physics=new AuthoritativeMovement.Physics(p,z,true,false,false,false,null,false);
            level.enter(707,new AuthoritativeMovement.Snapshot(physics,new AuthoritativeMovement.Angles(0,0),
                    AuthoritativeMovement.Profile.SURVIVAL,p,p,z,0,0,0,false,0,true,false));
        }
        try{
            for(int t=1;t<=20;t++)o.tick(List.of(COL),t,kind.equals("peaceful")?0:2);
            o.flush(20,()->{});eq(disk.read(COL).entities(),rows,kind+" retained, no partial orphan state");
            eq(o.views().size(),0,kind+" no drops");
        }finally{
            if(kind.equals("player"))level.leave(707);
            if(kind.equals("wet"))blocks.setBlock(8,75,8,0);
        }
    }
    private static void stale(TicketedStockLevel level,Path root)throws Exception{
        var r=row(MISMATCH);eq(StockSavedCreakingHome.terminalDeath(r),0,"canonical orphan death state");
        var disk=new ItemEntityAnvil(root);disk.initializeIfAbsent(COL,List.of(r),0,()->{});
        var o=owner(level,disk,new AtomicInteger(),new RegionCounters.Seeds(null,0));
        var changed=row(MATCH);disk.write(Map.of(COL,disk.read(COL)),Map.of(COL,List.of(changed)),1,()->{});
        o.tick(List.of(COL),2,2);o.flush(2,()->{});
        eq(disk.read(COL).entities(),List.of(changed),"stale physical owner leaves replacement");
    }
    public static void main(String[] args)throws Exception{
        Path root=Files.createTempDirectory("stock-creaking-orphan");
        var store=new StockSavedCreakingHomeTest.Store(root.resolve("terrain"));
        try(var level=TicketedStockReadinessTest.level(store);var held=level.holdSpawn(COL)){
            level.settleBetweenTicks();level.startWork(COL,true);level.startWork(COL,false);
            ordinary(level,root.resolve("warm"),false);ordinary(level,root.resolve("cold"),true);
            for(String kind:List.of("protected","unheld","ai","brain","attributes","motion","fire","opaque","wet","player","peaceful"))
                refused(level,root.resolve(kind),kind);
            stale(level,root.resolve("stale"));
            System.out.println("StockCreakingOrphanDeathTest: 40 actual canonical orphan death turns, 2 physical terminal removals, cold DeathTime=7 continuation, 12 fail-closed controls, no generic AI/damage/TNT/recipient effects");
        }finally{try(var f=Files.walk(root)){for(var p:f.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}
