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

/** CAL-3051: living emission still runs for immobile Health=0; inside walking doesn't. */
public final class StockCorpseSlideOwnerTest {
    private static final ChunkPos C=new ChunkPos(0,0),E=new ChunkPos(1,0);
    private static final UUID ID=new UUID(3051,64);
    private static void run(String species,int route,boolean silent,boolean refuse,List<String[]> expected)throws Exception{
        var root=Files.createTempDirectory("stock-corpse-slide");var age=new AtomicLong();
        var posts=new ArrayList<LiveItemPhysics.GroundLanding>();var sounds=new ArrayList<ResidentIdleAmbient.Sound>();
        var ref=new LiveBlockUpdates[1];var wref=new LivePlayWorld[1];
        Vec3 start=new Vec3(route==0?14.5:route==1?17.5:5.5,64,8.5),motion=new Vec3(route==0?3:route==1?-3:2.4,-.1,0);
        boolean receiver=route==2,readmitted=false;
        var from=ChunkPos.containing(start.x(),start.z());
        try{
            var disk=new ItemEntityAnvil(root.resolve("entities"));
            var n=new LinkedHashMap<String,Tag>();n.put("id",new StringTag("minecraft:"+species));n.put("UUID",LiveItemEntities.uuidTag(ID));
            n.put("Pos",vec(start));n.put("Motion",vec(motion));n.put("fall_distance",new DoubleTag(0));n.put("Health",new FloatTag(0));
            n.put("OnGround",new ByteTag((byte)1));if(silent)n.put("Silent",new ByteTag((byte)1));n.put("DeathTime",new ShortTag((short)2));
            disk.initializeIfAbsent(from,List.of(new CompoundTag(n)),0,()->{});
            var store=new Store(root.resolve("region"),false,receiver);
            CompoundTag last=null;Vec3 end=null;
            for(boolean cold:List.of(false,true)){
                try(var level=new TicketedStockLevel(2,1,store,p->{throw new AssertionError("generation");},new Immediate(),false,TICKS,age::get,BOUNDS);
                    var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),
                        new TicketedStockSimulation.Hooks(){
                            public void block(ScheduledBlockTicks.Owned b){ref[0].tick(b.tick().kind(),b.tick().position());}
                            public void fluid(ScheduledBlockTicks.Owned b){throw new AssertionError();}
                            public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long tick)throws IOException{wref[0].saveTicks(p,q,tick,TICKS);}
                        },age::get)){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(C,new ChunkTickets.Ticket(ChunkTickets.Type.FORCED,31)),
                            new TicketSavedData.Restored(E,new ChunkTickets.Ticket(ChunkTickets.Type.FORCED,31))));
                    for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);
                    level.promoteWaitingBodies();level.settleBetweenTicks();
                    var shapes=MovementShapeCatalog.builtin();var play=new LivePlayWorld(level,false,e->{if(e.block()!=null)ref[0].changed(e,wref[0].updateFlags());});wref[0]=play;play.bind(sim);
                    var fluids=new LiveFluidWorld(play,shapes,new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int count){throw new AssertionError();}
                        public void event(BlockPos p,int id,int data){}public void sound(BlockPos p,String name){}public void blockChanged(BlockPos p){}
                    },new Random(0),1,2,false,true,true);
                    var blocks=new LiveBlockUpdates(play,name->REG.blockStates().decode(new StringTag(name)),fluids,512);ref[0]=blocks;
                    var vibrations=new LiveSavedVibrations(level,play,blocks);vibrations.feedback((fromAt,sensor,delay)->{eq(sensor,LID);return true;});
                    var physics=new LiveItemPhysics(level,shapes,-64,320,play,()->true,()->false);
                    physics.residentFluids(new LiveFluidCurrents(play,fluids));
                    if(!refuse)physics.nativeSlimeReceiver(vibrations::stockSlimeReceiver);
                    physics.nativeGroundPosts(event->{
                        int tick=(int)age.get();var row=expected.get(tick-1);eq(row[10],"1");
                        eq(event.source(),ID);eq(event.event(),"minecraft:step");eq(event.supportState(),REG.blockStates().decode(new StringTag("minecraft:stone")));
                        eq(event.feet(),new Vec3(Double.longBitsToDouble(Long.parseUnsignedLong(row[3])),64,8.5));
                        var want=Arrays.stream(row).skip(14).map(Long::parseLong).toList();var before=level.residentReadSlots();eq(before,want);
                        if(route==0)eq(before.contains(C.pack()),false);
                        posts.add(event);if(receiver)vibrations.postBodyGround(event);eq(level.residentReadSlots(),before);
                    });
                    var entities=new LiveItemEntities(physics,new ItemEntityAnvil(root.resolve("entities")),new AtomicInteger()::incrementAndGet,UUID::randomUUID);
                    entities.bindNativeSavedConstructorReservations(new StockConstructorReservations(new RegionCounters.Seeds(155L,0),0));
                    entities.bindResidentIdleAmbient(sounds::add);
                    for(int x=-1;x<=2;x++)for(int z=-1;z<=1;z++)entities.activate(new ChunkPos(x,z));
                    sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,age.get(),0);
                    if(cold){
                        var live=entities.mobViews().getFirst();eq(live.position(),end);eq(vec(live.velocity()),last.children().get("Motion"));eq(live.health(),0F);
                        readmitted=true;continue;
                    }
                    var rng=entities.bodyRandomState(ID);int emitted=0;
                    for(int tick=1;tick<=8;tick++){
                        age.set(tick);if(receiver)vibrations.tick(Set.of(LID.chunk()));
                        level.clearResidentReadSlots();entities.tick(List.of(C,E),tick,2);entities.flush(tick,()->{});
                        var row=expected.get(tick-1);var live=entities.mobViews().getFirst();var pos=live.position();var v=live.velocity();
                        var col=ChunkPos.containing(pos.x(),pos.z());var saved=disk.read(col).entities().getFirst();last=saved;end=pos;
                        double[] vals={pos.x(),pos.y(),pos.z(),v.x(),v.y(),v.z(),((DoubleTag)saved.children().get("fall_distance")).value()};
                        for(int i=0;i<vals.length;i++)eq(Double.doubleToRawLongBits(vals[i]),Long.parseUnsignedLong(row[3+i]));
                        eq(saved.children().get("Pos"),vec(pos));eq(saved.children().get("Motion"),vec(v));eq(saved.children().get("DeathTime"),new ShortTag((short)(2+tick)));
                        eq(live.ground(),true);eq(live.health(),0F);eq(entities.bodyRandomState(ID),rng);
                        if(!col.equals(from))eq(disk.read(from).entities().isEmpty(),true);
                        if(!refuse&&row[10].equals("1")){
                            emitted++;if(!silent){
                                eq(sounds.size(),emitted);var sound=sounds.getLast();eq(sound.kind().name(),"minecraft:"+row[11]);eq(Float.floatToRawIntBits(sound.kind().volume()),Integer.parseUnsignedInt(row[12]));
                                eq(Float.floatToRawIntBits(sound.pitch()),Integer.parseUnsignedInt(row[13]));eq(sound.at(),pos);
                            }
                        }
                        eq(posts.size(),emitted);eq(sounds.size(),silent?0:emitted);
                    }
                    if(receiver&&!refuse){
                        for(int tick=9;tick<=16;tick++){age.set(tick);vibrations.tick(Set.of(LID.chunk()));}
                        eq(play.blockEntity(LID).orElseThrow().children().get("last_vibration_frequency"),new IntTag(1));
                    }
                }
            }
            eq(readmitted,true);
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
    public static void main(String[] args)throws Exception{
        List<String[]> rows;try(var in=Objects.requireNonNull(StockCorpseSlideOwnerTest.class.getResourceAsStream("stock-corpse-slide-source.tsv"))){
            rows=new String(in.readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).lines().map(s->s.split(" ")).toList();
        }
        for(String species:List.of("cow","pig","sheep","mooshroom"))for(int route=0;route<3;route++){
            final int r=route;var selected=rows.stream().filter(v->v[0].equals(species)&&v[1].equals(""+r)).toList();eq(selected.size(),8);
            run(species,r,species.equals("sheep"),false,selected);
        }
        run("pig",2,false,true,rows.stream().filter(v->v[0].equals("pig")&&v[1].equals("2")).toList());
        System.out.println("12 native retained slides (96 frames), 8 physical cross-column handoffs, matching STEP sounds/source/four read slots, 4 exact sensor lanes, 13 cold body reads and unowned receiver refusal");
    }
}
