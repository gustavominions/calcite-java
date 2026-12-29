package calcite.runtime;

import calcite.game.*;
import calcite.game.BlockPos;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import calcite.world.ChunkPos;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

import calcite.wire.ScalarItemStacks.*;
import calcite.wire.ScalarItemStacks.Stack;
import static calcite.runtime.StockOrbLavaOwnerTest.*;
/** A colored free rocket clips its body before its actual center ray reaches the wall. */
public final class StockRocketRayOwnerTest {
    static final Vec3 START=new Vec3(8.70,64.2,8.70);
    static final Stack COLORED=new Stack(StockItemData.id("minecraft:firework_rocket"),1,List.of(new Change(Component.FIREWORKS,
            new Fireworks(1,List.of(new FireworkExplosion(FireworkShape.SMALL_BALL,List.of(0x123456),List.of(),false,false))))));
    static CompoundTag row(long id,int axis,boolean direct,boolean tangential)throws Exception{
        var f=new LinkedHashMap<String,Tag>();f.put("id",new StringTag("minecraft:firework_rocket"));f.put("UUID",LiveItemEntities.uuidTag(new UUID(3053,id)));
        double along=direct?.35:.18,across=tangential?.02:0;
        f.put("Pos",vec(START));f.put("Motion",vec(new Vec3(axis==0?along:across,.01,axis==1?along:across)));
        f.put("Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))));
        f.put("Life",new IntTag(1));f.put("LifeTime",new IntTag(30));f.put("HasBeenShot",new ByteTag((byte)1));
        f.put("FireworksItem",StockItemData.toSavedPlay(COLORED));
        f.put("fall_distance",new DoubleTag(0));f.put("Fire",new ShortTag((short)0));f.put("Air",new ShortTag((short)300));
        f.put("OnGround",new ByteTag((byte)0));f.put("Invulnerable",new ByteTag((byte)0));f.put("PortalCooldown",new IntTag(0));
        return new CompoundTag(f);
    }
    static void run(int axis,boolean cold,boolean direct,boolean tangential,List<String[]> rows,String control)throws Exception{
        var dir=Files.createTempDirectory("stock-rocket-ray");var time=new AtomicLong();
        try{
            var terrain=new StockOrbLavaOwnerTest.Columns(dir.resolve("region"),null);
            var doc=ChunkNbtDocument.createFull(COL,-4);var wall=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
            for(int x=0;x<16;x++)for(int z=0;z<16;z++)for(int y=0;y<5;y++)if(axis==0&&x==9||axis==1&&z==9)wall.set(x,y,z,STONE);
            if("listener".equals(control))wall.set(11,0,8,R.blockStates().decode(new StringTag("minecraft:sculk_sensor")));
            doc=doc.withSection(ChunkSectionNbt.create(4).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),wall));
            var tags=new LinkedHashMap<>(doc.tag().children());tags.put("isLightOn",new ByteTag((byte)1));
            if("listener".equals(control))tags.put("block_entities",new ListTag(10,List.of(new CompoundTag(Map.of("id",new StringTag("minecraft:sculk_sensor"),"x",new IntTag(11),"y",new IntTag(64),"z",new IntTag(8),"listener",new CompoundTag(Map.of()),"last_vibration_frequency",new IntTag(0))))));
            terrain.write(doc.withTag(new CompoundTag(tags)));
            var disk=new ItemEntityAnvil(dir.resolve("entity"));var original=row(1,axis,direct,tangential);
            var initial="peer".equals(control)?List.of(original,row(2,axis,direct,tangential)):List.of(original);
            disk.initializeIfAbsent(COL,initial,0,()->{});var sounds=new ArrayList<ResidentIdleAmbient.Sound>();
            for(int pass=0;pass<(cold?2:1);pass++){
                var bref=new LiveBlockUpdates[1];var wref=new LivePlayWorld[1];
                try(var level=new TicketedStockLevel(2,1,terrain,p->{throw new AssertionError("generation");},new StockOrbLavaOwnerTest.Immediate(),false,TICKS,time::get,BOUNDS);
                    var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),
                        new TicketedStockSimulation.Hooks(){
                            public void block(ScheduledBlockTicks.Owned t){bref[0].tick(t.tick().kind(),t.tick().position());}
                            public void fluid(ScheduledBlockTicks.Owned t){throw new AssertionError("unexpected fluid");}
                            public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long t)throws IOException{wref[0].saveTicks(p,q,t,TICKS);}
                        },time::get)){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(COL,new Ticket(Type.FORCED,31))));
                    for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);
                    level.promoteWaitingBodies();level.settleBetweenTicks();
                    var shapes=MovementShapeCatalog.builtin();var play=new LivePlayWorld(level,false,e->{if(e.block()!=null)bref[0].changed(e,wref[0].updateFlags());});wref[0]=play;play.bind(sim);
                    var fluids=new LiveFluidWorld(play,shapes,new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError("drops");}
                        public void event(BlockPos p,int id,int n){throw new AssertionError("unproved event");}
                        public void sound(BlockPos p,String sound){throw new AssertionError("unproved sound");}
                        public void blockChanged(BlockPos p){throw new AssertionError("unproved fluid");}
                    },new Random(0),1,2,false,false,false);
                    bref[0]=new LiveBlockUpdates(play,n->R.blockStates().decode(new StringTag(n)),fluids,512);
                    var physics=new LiveItemPhysics(level,shapes,-64,320,play,false,true);physics.residentFluids(new LiveFluidCurrents(play,fluids));
                    var items=new LiveItemEntities(physics,disk,new StockEntityIds(),UUID::randomUUID);
                    items.bindNativeSavedConstructorReservations(new StockConstructorReservations(new RegionCounters.Seeds(3051L,0),0));items.bindResidentIdleAmbient(sounds::add);
                    for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)items.activate(new ChunkPos(x,z));
                    sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,time.get(),0);

                    int first=pass==0?1:2,last=control!=null?1:cold&&pass==0?1:rows.size();
                    for(int tick=first;tick<=last;tick++){
                        time.set(tick);sim.tickAt(false,tick,0);items.tick(List.of(COL),tick,2);items.flush(tick,()->{});
                        var saved=disk.read(COL).entities();eq(sounds,List.of());
                        if(control!=null){check(saved.isEmpty(),"refused "+control+" legacy rocket removal");eq(items.fireworkEvents().size(),initial.size());return;}
                        var ref=rows.get(tick-1);boolean land=Boolean.parseBoolean(ref[15]);
                        if(land){
                            eq(saved,List.of());eq(items.fireworkViews(),List.of());
                            eq(items.fireworkEvents().size(),1);var event=items.fireworkEvents().getFirst();
                            eq(event.burst(),true);eq(event.explosions(),1);eq(event.honey(),false);
                            eq(bits(event.position().x()),Long.parseUnsignedLong(ref[5]));eq(bits(event.position().y()),Long.parseUnsignedLong(ref[6]));eq(bits(event.position().z()),Long.parseUnsignedLong(ref[7]));
                            break;
                        }
                        eq(saved.size(),1);eq(items.fireworkEvents(),List.of());var live=items.fireworkViews().getFirst();var f=saved.getFirst().children();
                        double[] values={live.position().x(),live.position().y(),live.position().z(),live.velocity().x(),live.velocity().y(),live.velocity().z()};
                        for(int i=0;i<values.length;i++)eq(bits(values[i]),Long.parseUnsignedLong(ref[5+i]));
                        eq(Float.floatToRawIntBits(live.yaw()),Integer.parseUnsignedInt(ref[11]));eq(Float.floatToRawIntBits(live.pitch()),Integer.parseUnsignedInt(ref[12]));
                        eq(f.get("Pos"),vec(live.position()));eq(f.get("Motion"),vec(live.velocity()));eq(f.get("Rotation"),new ListTag(5,List.of(new FloatTag(live.yaw()),new FloatTag(live.pitch()))));
                        eq(f.get("FireworksItem"),original.children().get("FireworksItem"));eq(f.get("Life"),new IntTag(Integer.parseInt(ref[14])));eq(f.get("LeftOwner"),new ByteTag((byte)1));
                        eq(ref[13],"true");eq(ref[16],"false");eq(ref[17],"true");eq(ref[18],"0");
                    }
                }
                disk=new ItemEntityAnvil(dir.resolve("entity"));
            }
            eq(disk.read(COL).entities(),List.of());eq(new ItemEntityAnvil(dir.resolve("entity")).read(COL).entities(),List.of());
        }finally{try(var files=Files.walk(dir)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
    }
    public static void main(String[] args)throws Exception{
        List<String[]> rows;try(var in=Objects.requireNonNull(StockRocketRayOwnerTest.class.getResourceAsStream("stock-rocket-ray-source.tsv"))){rows=new String(in.readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).lines().map(s->s.split(" ")).toList();}
        eq(rows.size(),20);
        for(int axis:List.of(0,1))for(boolean cold:List.of(false,true))for(boolean direct:List.of(false,true))for(boolean tangential:List.of(false,true)){
            if(cold&&direct)continue;
            var own=rows.stream().filter(r->Integer.parseInt(r[0])==axis&&Boolean.parseBoolean(r[1])==cold&&Boolean.parseBoolean(r[2])==direct&&Boolean.parseBoolean(r[3])==tangential).toList();
            eq(own.size(),direct?1:2);run(axis,cold,direct,tangential,own,null);
        }
        for(String reason:List.of("listener","peer"))run(0,false,false,false,List.of(),reason);
        System.out.println("12 actual colored free rocket routes, 20 native body/ray/rotation rows, four cold surviving clipped bodies then real burst, two existing-owner refusals");
    }
}
