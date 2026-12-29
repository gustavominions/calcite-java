package calcite.runtime;

import calcite.game.*;
import calcite.game.BlockPos;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.*;
import static calcite.runtime.StockSavedSlimeOwnerTest.eq;
import static calcite.runtime.StockSavedSlimeOwnerTest.vec;
import static calcite.runtime.StockAnimalStepOwnerTest.*;

/** Actual retained-body travel and durable receiver on a stock flat held floor. */
public final class StockCorpseLandingOwnerTest {
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final UUID ID=new UUID(3051,63);
    private static final Vec3 START=new Vec3(8.5,64.25,8.5),MOTION=new Vec3(.25,-.5,-.125);
    private static void run(String species,double prior,boolean noGravity,String control,List<String[]> rows)throws Exception{
        var root=Files.createTempDirectory("stock-corpse-land");var posts=new ArrayList<LiveItemPhysics.GroundLanding>();
        var age=new AtomicLong();var sounds=new ArrayList<ResidentIdleAmbient.Sound>();
        var ref=new LiveBlockUpdates[1];var wref=new LivePlayWorld[1];
        try{
            var n=new LinkedHashMap<String,Tag>();n.put("id",new StringTag("minecraft:"+species));n.put("UUID",LiveItemEntities.uuidTag(ID));
            n.put("Pos",vec(START));n.put("Motion",vec(MOTION));n.put("fall_distance",new DoubleTag(prior));n.put("Health",new FloatTag(0));
            n.put("DeathTime",new ShortTag((short)2));n.put("OnGround",new ByteTag((byte)0));if(noGravity)n.put("NoGravity",new ByteTag((byte)1));
            new ItemEntityAnvil(root.resolve("entities")).initializeIfAbsent(COL,List.of(new CompoundTag(n)),0,()->{});
            for(int t=1;t<=(control.isEmpty()?2:1);t++){
                // Real cold entity/terrain readmission, including the outstanding sensor selector.
                var disk=new ItemEntityAnvil(root.resolve("entities"));var store=new Store(root.resolve("region"),false);
                try(var level=new TicketedStockLevel(2,1,store,p->{throw new AssertionError("generation");},new Immediate(),false,TICKS,age::get,BOUNDS);
                    var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),
                        new TicketedStockSimulation.Hooks(){
                            public void block(ScheduledBlockTicks.Owned b){ref[0].tick(b.tick().kind(),b.tick().position());}
                            public void fluid(ScheduledBlockTicks.Owned b){throw new AssertionError();}
                            public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long tick)throws IOException{wref[0].saveTicks(p,q,tick,TICKS);}
                        },age::get)){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(COL,new ChunkTickets.Ticket(ChunkTickets.Type.FORCED,31))));
                    for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);
                    level.promoteWaitingBodies();level.settleBetweenTicks();
                    var shapes=MovementShapeCatalog.builtin();
                    var play=new LivePlayWorld(level,false,e->{if(e.block()!=null)ref[0].changed(e,wref[0].updateFlags());});wref[0]=play;play.bind(sim);
                    var fluids=new LiveFluidWorld(play,shapes,new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int count){throw new AssertionError();}
                        public void event(BlockPos p,int id,int data){}public void sound(BlockPos p,String name){}public void blockChanged(BlockPos p){}
                    },new Random(0),1,2,false,true,true);
                    var blocks=new LiveBlockUpdates(play,name->REG.blockStates().decode(new StringTag(name)),fluids,512);ref[0]=blocks;
                    var vibrations=new LiveSavedVibrations(level,play,blocks);
                    vibrations.feedback((from,sensor,delay)->{eq(sensor,LID);return true;});
                    var physics=new LiveItemPhysics(level,shapes,-64,320,play,()->true,()->false);
                    physics.residentFluids(new LiveFluidCurrents(play,fluids));
                    if(!control.equals("receiver"))physics.nativeSlimeReceiver(vibrations::stockSlimeReceiver);
                    physics.nativeGroundPosts(event->{
                        eq(event.source(),ID);eq(event.event(),"minecraft:hit_ground");eq(event.feet(),new Vec3(8.75,64,8.375));
                        eq(event.supportState(),REG.blockStates().decode(new StringTag("minecraft:stone")));
                        posts.add(event);var before=level.residentReadSlots();vibrations.postBodyGround(event);eq(level.residentReadSlots(),before);
                    });
                    var entities=new LiveItemEntities(physics,disk,new AtomicInteger()::incrementAndGet,UUID::randomUUID);
                    entities.bindNativeSavedConstructorReservations(new StockConstructorReservations(new RegionCounters.Seeds(155L,0),0));
                    entities.bindResidentIdleAmbient(sounds::add);
                    for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)entities.activate(new ChunkPos(x,z));
                    sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,age.get(),0);
                    if(t==2)eq(((CompoundTag)listener(play).children().get("selector")).children().containsKey("event"),true);
                    var rng=entities.bodyRandomState(ID);age.set(t);entities.tick(List.of(COL),t,2);entities.flush(t,()->{});
                    eq(entities.bodyRandomState(ID),rng);eq(sounds.isEmpty(),true);
                    var live=entities.mobViews().getFirst();var saved=disk.read(COL).entities().getFirst().children();
                    eq(saved.get("Pos"),vec(live.position()));eq(saved.get("Motion"),vec(live.velocity()));eq(live.health(),0F);
                    eq(saved.get("DeathTime"),new ShortTag((short)(2+t)));
                    if(!control.isEmpty()){
                        eq(live.position(),START);eq(live.velocity(),MOTION);eq(live.ground(),false);
                        eq(saved.get("fall_distance"),new DoubleTag(prior));eq(posts.size(),0);eq(listener(play),EMPTY);continue;
                    }
                    var row=rows.get(t-1);var p=live.position();var v=live.velocity();
                    double[] actual={p.x(),p.y(),p.z(),v.x(),v.y(),v.z(),((DoubleTag)saved.get("fall_distance")).value()};
                    for(int i=0;i<actual.length;i++)eq(Double.doubleToRawLongBits(actual[i]),Long.parseUnsignedLong(row[i+4]));
                    eq(live.ground(),Boolean.parseBoolean(row[11]));eq(posts.size(),1);
                    var c=(CompoundTag)listener(play).children().get("selector");var event=(CompoundTag)c.children().get("event");
                    eq(event.children().get("source"),LiveItemEntities.uuidTag(ID));eq(event.children().get("game_event"),new StringTag("minecraft:hit_ground"));
                    eq(event.children().get("pos"),vec(posts.getFirst().feet()));
                    var bes=(ListTag)store.read(COL).orElseThrow().tag().children().get("block_entities");
                    eq(((CompoundTag)bes.elements().getFirst()).children().get("listener"),listener(play));
                    if(t==2){
                        for(int tick=3;tick<=14;tick++){age.set(tick);vibrations.tick(Set.of(LID.chunk()));}
                        eq(play.blockEntity(LID).orElseThrow().children().get("last_vibration_frequency"),new IntTag(2));
                    }
                }
            }
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
    public static void main(String[] args)throws Exception{
        List<String[]> rows;
        try(var in=Objects.requireNonNull(StockCorpseLandingOwnerTest.class.getResourceAsStream("stock-corpse-landing-source.tsv"))){
            rows=new String(in.readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).lines().map(s->s.split(" ")).toList();
        }
        for(String species:List.of("cow","pig","sheep","mooshroom","zombie"))for(double prior:new double[]{0,1,2.75})for(boolean g:List.of(false,true)){
            var selected=rows.stream().filter(r->r[0].equals(species)&&r[1].equals(Long.toUnsignedString(Double.doubleToRawLongBits(prior)))&&r[2].equals(""+g)).toList();
            eq(selected.size(),2);run(species,prior,g,"",selected);
        }
        run("cow",2.751,false,"long",List.of());run("pig",1,true,"receiver",List.of());
        System.out.println("30 short stock corpse landings, 60 native frames incl cold body and physical saved receiver, no sound or repeat; long fall and unknown receiver refused");
    }
}
