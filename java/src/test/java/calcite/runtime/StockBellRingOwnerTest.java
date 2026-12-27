package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.game.MovementShapeCatalog;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlayBlockEventPacket;
import calcite.wire.PlaySoundPackets;
import calcite.world.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/** Scoped redstone-only stock BellBlock's actual held state and transient BE ring. */
public final class StockBellRingOwnerTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,2,false);
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final BlockPos BELL=new BlockPos(4,6,4),SOURCE=new BlockPos(4,6,3),SENSOR=new BlockPos(10,6,4);
    private static final String DIM="minecraft:overworld";
    private static final int AIR=state("air"),STONE=state("stone"),POWER=state("redstone_block"),
        OFF=state("bell","attachment","floor","facing","east","powered","false"),
        ON=state("bell","attachment","floor","facing","east","powered","true"),
        IDLE=state("sculk_sensor","sculk_sensor_phase","inactive","power","0","waterlogged","false");
    private static final CompoundTag BELL_ROW=row("bell",BELL,Map.of());
    private static final CompoundTag EMPTY=new CompoundTag(Map.of("selector",new CompoundTag(Map.of("tick",new LongTag(-1))),"event_delay",new IntTag(0)));
    private static final CompoundTag EVENT=new CompoundTag(Map.of("game_event",new StringTag("minecraft:block_change"),
            "pos",new ListTag(6,List.of(new DoubleTag(4.5),new DoubleTag(6.5),new DoubleTag(4.5))),"distance",new FloatTag(6)));
    private static CompoundTag candidate(long at){return new CompoundTag(Map.of("selector",new CompoundTag(Map.of("tick",new LongTag(at),"event",EVENT)),
            "event_delay",new IntTag(0)));}
    private static CompoundTag row(String kind,BlockPos p,Map<String,Tag> extras){
        var f=new LinkedHashMap<String,Tag>(extras);f.put("id",new StringTag("minecraft:"+kind));
        f.put("x",new IntTag(p.x()));f.put("y",new IntTag(p.y()));f.put("z",new IntTag(p.z()));return new CompoundTag(f);
    }
    private static CompoundTag sensor(CompoundTag listener){return sensor(listener,3);}
    private static CompoundTag sensor(CompoundTag listener,int frequency){return row("sculk_sensor",SENSOR,Map.of("listener",listener,"last_vibration_frequency",new IntTag(frequency)));}
    private static CompoundTag carried(int delay){return new CompoundTag(Map.of("selector",new CompoundTag(Map.of("tick",new LongTag(-1))),"event",EVENT,"event_delay",new IntTag(delay)));}
    private static int sensorState(String phase,int power){return state("sculk_sensor","sculk_sensor_phase",phase,"power",""+power,"waterlogged","false");}
    private static int state(String name,String... kv){
        var f=new LinkedHashMap<String,Tag>();for(int i=0;i<kv.length;i+=2)f.put(kv[i],new StringTag(kv[i+1]));
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+name),"properties",new CompoundTag(f))));
    }
    private static void check(boolean b,String why){if(!b)throw new AssertionError(why);}
    private static void eq(Object a,Object b){check(Objects.equals(a,b),a+" != "+b);}
    private static void edit(LivePlayWorld w,BlockPos at,int next)throws IOException{check(w.replace(at,next,3).isPresent(),"physical edit "+at);}
    private static void sound(LiveBlockPublications.Packet p,long seed)throws IOException{
        eq(p.dimension(),DIM);eq(p.effect(),new calcite.game.Vec3(4.5,6.5,4.5));eq(p.radius(),32D);eq(p.except(),-1);
        var packet=PlaySoundPackets.decode(p.body());
        eq(packet,new PlaySoundPackets.At(new PlaySoundPackets.Registered(119),PlaySoundPackets.Source.BLOCKS,
                new PlaySoundPackets.Position(36,52,36),2F,1F,seed));
    }
    private static void event(LiveBlockPublications.Packet p)throws IOException{
        eq(p.dimension(),DIM);eq(p.effect(),new calcite.game.Vec3(4,6,4));eq(p.radius(),64D);eq(p.except(),-1);
        eq(PlayBlockEventPacket.decode(p.body()),new PlayBlockEventPacket(new calcite.world.BlockPos(4,6,4),1,5,R.blockType(ON)));
        eq(LiveBlockPublications.packetsFor(List.of(p),(d,c,l)->true,(d,pos,r)->false).size(),0);
        eq(LiveBlockPublications.packetsFor(List.of(p),(d,c,l)->false,(d,pos,r)->true).size(),1);
    }
    private static void run(boolean withSensor,boolean opaque)throws Exception{
        var dir=Files.createTempDirectory("stock-bell-ring");var disk=new Columns(dir,withSensor,opaque);
        var age=new AtomicLong();var trace=new ArrayList<String>();
        try{
            for(int pass=0;pass<(opaque?1:2);pass++){
                var bref=new LiveBlockUpdates[1];var wref=new LivePlayWorld[1];var vref=new LiveSavedVibrations[1];var stations=new LiveStockStations[1];
                var pubs=new LiveBlockPublications();var seeds=new AtomicLong(100);var particles=new ArrayList<Integer>();
                try(var level=new TicketedStockLevel(2,1,disk,p->{throw new AssertionError("generation");},new Immediate(),false,TICKS,age::get,BOUNDS);
                    var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),
                        new TicketedStockSimulation.Hooks(){
                            public void block(calcite.game.ScheduledBlockTicks.Owned t){bref[0].tick(t.tick().kind(),t.tick().position());}
                            public void fluid(calcite.game.ScheduledBlockTicks.Owned t){throw new AssertionError("fluid");}
                            public void blockEntities(Set<BlockPos.ChunkPos> cols)throws IOException{if(opaque){bref[0].bells.tick(cols);vref[0].tick(cols);}else stations[0].tick(cols,null,null,vref[0],null,bref[0].bells);}
                            public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long time)throws IOException{wref[0].saveTicks(p,q,time,TICKS);}
                        },age::get)){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(COL,new Ticket(Type.FORCED,31))));
                    for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);
                    level.promoteWaitingBodies();level.settleBetweenTicks();
                    var world=new LivePlayWorld(level,false,e->{
                        if(e.block()==null)return;
                        var p=calcite.world.BlockPos.unpack(e.block().packedPosition());
                        trace.add(p.x()==BELL.x()&&p.y()==BELL.y()&&p.z()==BELL.z()?"bell"+wref[0].updateFlags():"other");
                        bref[0].changed(e,wref[0].updateFlags());
                    });wref[0]=world;world.bind(sim);
                    var random=new Random(0);
                    var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError("drops");}
                        public void event(BlockPos p,int id,int data){throw new AssertionError("event");}
                        public void sound(BlockPos p,String id){throw new AssertionError("ordinary sound");}
                        public void stockSound(BlockPos p,String id,float volume,float pitch){
                            if(p.equals(SENSOR)&&withSensor){
                                trace.add(id.endsWith("_stop")?"sensorStop":"sensorSound");return;
                            }
                            eq(p,BELL);eq(id,"minecraft:block.bell.use");eq(volume,2F);eq(pitch,1F);
                            trace.add("sound");pubs.stockBlockSound(DIM,p,id,volume,pitch,seeds.getAndIncrement());
                        }
                        public void blockChanged(BlockPos p){throw new AssertionError("fluid");}
                    },random,1,2,false,false,false);
                    var blocks=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),fluids,512);bref[0]=blocks;
                    blocks.bells.feedback(pubs,DIM);
                    var v=new LiveSavedVibrations(level,world,blocks);vref[0]=v;
                    stations[0]=new LiveStockStations(world,level,blocks,null);
                    v.feedback((from,to,ticks)->{eq(to,SENSOR);particles.add(ticks);return true;});
                    blocks.bellVibrations(v::bellPoweredCandidate);
                    sim.bindRandomTicks(()->0,random);sim.tickAt(false,age.get(),0);
                    if(pass==1){
                        eq(world.state(BELL).orElseThrow(),ON);eq(world.blockEntity(BELL),Optional.of(BELL_ROW));
                        eq(blocks.bells.shake(BELL),OptionalInt.empty());blocks.bells.runEvents(Set.of(BELL.chunk()));eq(pubs.drain(),List.of());
                        if(withSensor){
                            eq(world.blockEntity(SENSOR),Optional.of(sensor(candidate(1))));
                            for(int t=2;t<=6;t++){
                                age.set(t);sim.tickAt(true,t,0);
                                eq(world.blockEntity(SENSOR),Optional.of(sensor(carried(7-t))));eq(world.state(SENSOR).orElseThrow(),IDLE);
                            }
                            age.set(7);sim.tickAt(true,7,0);
                            eq(world.blockEntity(SENSOR),Optional.of(sensor(EMPTY,11)));eq(world.state(SENSOR).orElseThrow(),sensorState("active",4));
                            eq(particles,List.of(6,6));eq(trace,List.of("other","sound","bell3","other","sensorSound"));
                            age.set(37);sim.tickAt(true,37,0);eq(world.state(SENSOR).orElseThrow(),sensorState("cooldown",0));
                            age.set(47);sim.tickAt(true,47,0);eq(world.state(SENSOR).orElseThrow(),IDLE);
                            eq(world.blockEntity(SENSOR),Optional.of(sensor(EMPTY,11)));
                            eq(world.state(BELL).orElseThrow(),ON);
                            eq(trace,List.of("other","sound","bell3","other","sensorSound","other","other","sensorStop"));
                        }
                        continue;
                    }
                    eq(world.state(BELL).orElseThrow(),OFF);eq(world.blockEntity(BELL),Optional.of(disk.bell()));
                    age.set(1);sim.tickAt(false,1,0);
                    if(opaque){
                        edit(world,SOURCE,POWER);eq(world.state(BELL).orElseThrow(),OFF);eq(trace,List.of("other"));
                        eq(blocks.bells.shake(BELL),OptionalInt.empty());eq(pubs.drain(),List.of());continue;
                    }
                    if(withSensor){
                        disk.refuse=true;
                        try{edit(world,SOURCE,POWER);throw new AssertionError("expected physical bell write refusal");}
                        catch(UncheckedIOException refused){check(refused.getCause().getMessage().contains("bell ring refusal"),"actual save refusal");}
                        eq(trace,List.of("other"));eq(blocks.bells.shake(BELL),OptionalInt.empty());eq(pubs.drain(),List.of());
                        var saved=disk.read(COL).orElseThrow();
                        eq(SavedChunkFeed.decodeStock(saved,BOUNDS).world().block(BELL.x(),BELL.y(),BELL.z()),OFF);
                        eq(saved.tag().children().get("block_entities"),new ListTag(10,List.of(BELL_ROW,sensor(EMPTY))));
                        disk.refuse=false;world.flush();
                        eq(trace,List.of("other","sound","bell3"));world.flush();eq(trace.size(),3);
                        eq(world.state(BELL).orElseThrow(),ON);eq(world.blockEntity(SENSOR),Optional.of(sensor(candidate(1))));
                        eq(blocks.bells.shake(BELL),OptionalInt.of(0));
                        blocks.bells.runEvents(Set.of());var sounds=pubs.drain();eq(sounds.size(),1);sound(sounds.getFirst(),100);
                        blocks.bells.runEvents(Set.of(BELL.chunk()));var events=pubs.drain();eq(events.size(),1);event(events.getFirst());
                        continue;
                    }
                    edit(world,SOURCE,POWER);eq(trace,List.of("other","sound","bell3"));
                    eq(world.state(BELL).orElseThrow(),ON);eq(blocks.bells.shake(BELL),OptionalInt.of(0));
                    edit(world,SOURCE,AIR);eq(world.state(BELL).orElseThrow(),OFF);
                    edit(world,SOURCE,POWER);eq(trace,List.of("other","sound","bell3","other","bell3","other","sound","bell3"));
                    eq(blocks.bells.shake(BELL),OptionalInt.of(0));blocks.bells.runEvents(Set.of());
                    var sounds=pubs.drain();eq(sounds.size(),2);sound(sounds.get(0),100);sound(sounds.get(1),101);
                    blocks.bells.runEvents(Set.of(BELL.chunk()));var events=pubs.drain();eq(events.size(),1);event(events.getFirst());
                    for(int t=1;t<=50;t++){
                        age.set(t+1);sim.tickAt(true,t+1,0);
                        eq(blocks.bells.shake(BELL),t==50?OptionalInt.empty():OptionalInt.of(t));
                    }
                    eq(trace.size(),8);eq(pubs.drain(),List.of());
                    edit(world,SOURCE,AIR);edit(world,SOURCE,POWER);
                    for(int t=1;t<=3;t++){age.set(51+t);sim.tickAt(true,51+t,0);}
                    eq(blocks.bells.shake(BELL),OptionalInt.of(3));edit(world,SOURCE,AIR);edit(world,SOURCE,POWER);
                    eq(blocks.bells.shake(BELL),OptionalInt.of(0));blocks.bells.runEvents(Set.of(BELL.chunk()));
                    var finalEffects=pubs.drain();eq(finalEffects.size(),3);
                    sound(finalEffects.get(0),102);sound(finalEffects.get(1),103);event(finalEffects.get(2));
                    eq(world.blockEntity(BELL),Optional.of(BELL_ROW));
                }
            }
        }finally{try(var fs=Files.walk(dir)){for(var f:fs.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
    }
    public static void main(String[] args)throws Exception{
        eq(LiveGameEvents.frequency("minecraft:block_change"),11);run(false,false);run(true,false);run(false,true);
        System.out.println("stock bell redstone: 5 rising sounds, 3 coalesced facing events, 53 held shake ticks, rerings, source-less frequency11 selector with physical refusal/retry, cold travel6/power4/30/10 timing, 2 cold opens, opaque refusal");
    }
    private static final class Columns implements TicketedStockChunks.Storage {
        final Path dir;final boolean sensor,opaque;boolean refuse;
        Columns(Path dir,boolean sensor,boolean opaque){this.dir=dir;this.sensor=sensor;this.opaque=opaque;}
        CompoundTag bell(){return opaque?row("bell",BELL,Map.of("CustomName",new StringTag("opaque"))):BELL_ROW;}
        Optional<ChunkNbtDocument> read(ChunkPos p)throws IOException{
            try(var f=AnvilRegionFile.openReadOnly(dir,p.regionX(),p.regionZ())){return ChunkNbtDocument.readFrom(f,p);}
            catch(NoSuchFileException e){return Optional.empty();}
        }
        void write(ChunkNbtDocument doc)throws IOException{
            var p=doc.position();try(var f=AnvilRegionFile.open(dir,p.regionX(),p.regionZ(),true)){doc.writeTo(f,AnvilCompression.DEFLATE,1);}
        }
        public Optional<FreshStockLighting.Full> load(ChunkPos p)throws IOException{
            var doc=read(p).orElse(null);
            if(doc==null){
                doc=ChunkNbtDocument.createFull(p,0);
                for(int y=0;y<2;y++){
                    var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
                    if(p.equals(COL)&&y==0){
                        palette.set(BELL.x(),BELL.y(),BELL.z(),OFF);palette.set(BELL.x(),BELL.y()-1,BELL.z(),STONE);
                        if(sensor)palette.set(SENSOR.x(),SENSOR.y(),SENSOR.z(),IDLE);
                    }
                    doc=doc.withSection(ChunkSectionNbt.create(y).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),palette));
                }
                var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));
                if(p.equals(COL))f.put("block_entities",new ListTag(10,sensor?List.of(bell(),sensor(EMPTY)):List.of(bell())));
                doc=doc.withTag(new CompoundTag(f));write(doc);
            }
            var d=SavedChunkFeed.decodeStock(doc,BOUNDS);
            return Optional.of(new FreshStockLighting.Full(d.packet(),TICKS.read(p,doc.tag()),doc));
        }
        public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean permit)throws IOException{
            check(permit.get()&&Arrays.equals(read(p).orElseThrow().bytes(),before.bytes()),"physical Anvil compare");
            if(refuse&&p.equals(COL)&&SavedChunkFeed.decodeStock(after,BOUNDS).world().block(BELL.x(),BELL.y(),BELL.z())==ON)
                throw new IOException("bell ring refusal");
            write(after);
        }
        public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos p,FreshStockLighting.Generated g,AtomicBoolean permit){throw new AssertionError("generation");}
    }
    private static final class Immediate extends AbstractExecutorService{
        public void execute(Runnable job){job.run();}
        public void shutdown(){}
        public List<Runnable> shutdownNow(){return List.of();}
        public boolean isShutdown(){return false;}
        public boolean isTerminated(){return false;}
        public boolean awaitTermination(long t,TimeUnit u){return true;}
    }
}
