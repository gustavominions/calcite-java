package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.game.MovementShapeCatalog;
import calcite.game.ScheduledBlockTicks.Saved;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlaySoundPackets;
import calcite.wire.ScalarItemStacks;
import calcite.world.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.random.RandomGenerator;

/** Actual durable stock dripleaf scheduled tilt and powered neighbor reset. */
public final class StockBigDripleafTiltTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,2,false);
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final String DIM="minecraft:overworld";
    private static final String[] TILT={"none","unstable","partial","full"};
    private static final float[] DRAWS={0,.25f,.5f,.75f,.125f};
    private static final BlockPos A=new BlockPos(6,6,8),B=new BlockPos(8,6,6),C=new BlockPos(10,6,8),D=new BlockPos(8,6,10),SENSOR=new BlockPos(8,6,8);
    private static final BlockPos POWER_B=B.offset(0,0,-1),POWER_C=C.offset(1,0,0),POWER_D=D.offset(0,0,1);
    private static final int DIRT=state("dirt"),REDSTONE=state("redstone_block"),SENSOR_STATE=state("sculk_sensor"),KIND=state("big_dripleaf");
    private record Edit(BlockPos pos,int state,int flags){}
    private static int state(String name,String... props){
        var map=new HashMap<String,Tag>();for(int i=0;i<props.length;i+=2)map.put(props[i],new StringTag(props[i+1]));
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+name),"properties",new CompoundTag(map))));
    }
    private static int leaf(int tilt){return state("big_dripleaf","facing","west","waterlogged","false","tilt",TILT[tilt]);}
    private static final Map<BlockPos,Integer> INITIAL=Map.ofEntries(Map.entry(A,leaf(1)),Map.entry(B,leaf(2)),Map.entry(C,leaf(3)),Map.entry(D,leaf(0)),
            Map.entry(A.offset(0,-1,0),DIRT),Map.entry(B.offset(0,-1,0),DIRT),Map.entry(C.offset(0,-1,0),DIRT),Map.entry(D.offset(0,-1,0),DIRT),
            Map.entry(SENSOR,SENSOR_STATE),Map.entry(POWER_C,REDSTONE));
    private static CompoundTag listener(BlockPos from,long time){
        var select=new LinkedHashMap<String,Tag>();select.put("tick",new LongTag(time));
        if(from!=null)select.put("event",new CompoundTag(Map.of("game_event",new StringTag("minecraft:block_change"),"distance",new FloatTag(2),
                "pos",new ListTag(6,List.of(new DoubleTag(from.x()+.5),new DoubleTag(from.y()+.5),new DoubleTag(from.z()+.5))))));
        return new CompoundTag(Map.of("event_delay",new IntTag(0),"selector",new CompoundTag(select)));
    }
    private static CompoundTag sensorRow(){return new CompoundTag(Map.of("id",new StringTag("minecraft:sculk_sensor"),"x",new IntTag(SENSOR.x()),"y",new IntTag(SENSOR.y()),"z",new IntTag(SENSOR.z()),"last_vibration_frequency",new IntTag(3),"listener",listener(null,-1)));}
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static void expected(LivePlayWorld w,BlockPos p,int tilt){check(w.state(p).orElseThrow()==leaf(tilt),"dripleaf state "+p+" "+R.commandText(w.state(p).orElseThrow()));}
    private static void matrix()throws Exception{
        var out=new StringBuilder();for(int state=0;state<4;state++)for(int powered=0;powered<2;powered++)for(int i=0;i<4;i++){
            String after=LiveBigDripleafTilt.next(TILT[state],powered==1);int next=Arrays.asList(TILT).indexOf(after);boolean changed=state!=next;
            int delay=changed?Math.max(0,LiveBigDripleafTilt.delay(after)):0;
            out.append(state).append('|').append(powered).append('|').append(i).append('|').append(next).append('|').append(changed?2:0).append('|').append(changed?1:0).append('|').append(changed?next==0?1:2:0).append('|').append(changed?1:0).append('|').append(delay).append('|').append(changed?Float.floatToRawIntBits(LiveBigDripleafTilt.pitch(i*.25f)):0).append('\n');
            check(!changed||LiveBigDripleafTilt.valid(leaf(state),leaf(next)),"valid fixture transition");
        }
        check(HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(out.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8))).equals("b102bc4e7bd9ba806b70f33f232c89dfac7d9b90f4d93b519fba06320d0b1ea0"),"native exact tilt outcomes/pitch bits");
        System.out.println("stock dripleaf: 32 exact native branch rows");
    }
    private static void receipt(LivePlayWorld world,Columns disk,LiveBlockPublications pubs,List<Edit> edits,BlockPos from,int tilt,long time,int soundIndex)throws Exception{
        expected(world,from,tilt);check(edits.stream().filter(e->e.pos.equals(from)).toList().equals(List.of(new Edit(from,leaf(tilt),2))),"native flags2 tilt publication "+edits);edits.clear();
        var actual=world.blockEntity(SENSOR).orElseThrow().children().get("listener");check(listener(from,time).equals(actual),"native source-less block change candidate "+actual);
        var row=((ListTag)disk.read(CENTER).orElseThrow().tag().children().get("block_entities")).elements().getFirst();
        check(((CompoundTag)row).children().get("listener").equals(actual),"physical source-less candidate");
        var sounds=pubs.drain().stream().filter(p->p.effect()!=null).toList();check(sounds.size()==1,"one native tilt sound "+sounds);
        var sound=(PlaySoundPackets.At)PlaySoundPackets.decode(sounds.getFirst().body());
        int id=ScalarItemStacks.builtin().stockSoundId("minecraft:block.big_dripleaf.tilt_"+(tilt==0?"up":"down"));
        check(sound.holder().equals(new PlaySoundPackets.Registered(id))&&sound.source()==PlaySoundPackets.Source.BLOCKS&&sound.volume()==1f&&
                Float.floatToRawIntBits(sound.pitch())==Float.floatToRawIntBits(LiveBigDripleafTilt.pitch(DRAWS[soundIndex]))&&
                sound.position().equals(PlaySoundPackets.Position.fromBlocks(from.x()+.5,from.y()+.5,from.z()+.5)),"native sound context/pitch "+sound);
        check(world.blockEntityField(SENSOR,"listener",listener(null,-1)),"clear independent source-less receiver case");
    }
    public static void main(String[] args)throws Exception{
        matrix();var dir=Files.createTempDirectory("dripleaf-tilt-live");var disk=new Columns(dir.resolve("terrain"));
        var age=new AtomicLong();var edits=new ArrayList<Edit>();var draws=new AtomicInteger();var pubs=new LiveBlockPublications();var seeds=pubs.soundSeeds(DIM);
        RandomGenerator random=new RandomGenerator(){public long nextLong(){throw new AssertionError("extra random draw");}public float nextFloat(){return DRAWS[draws.getAndIncrement()];}};
        try{
            var bref=new LiveBlockUpdates[1];var wref=new LivePlayWorld[1];
            try(var level=new TicketedStockLevel(2,1,disk,p->{throw new AssertionError("generation");},new Immediate(),false,TICKS,age::get,BOUNDS);
                var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),new TicketedStockSimulation.Hooks(){
                    public void block(calcite.game.ScheduledBlockTicks.Owned t){bref[0].tick(t.tick().kind(),t.tick().position());}
                    public void fluid(calcite.game.ScheduledBlockTicks.Owned t){throw new AssertionError("unexpected fluid");}
                    public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long t)throws IOException{wref[0].saveTicks(p,q,t,TICKS);}
                },age::get)){
                level.restoreTickets(List.of(new TicketSavedData.Restored(CENTER,new Ticket(Type.FORCED,31))));
                for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);level.promoteWaitingBodies();level.settleBetweenTicks();
                var world=new LivePlayWorld(level,false,e->{if(e.block()==null)return;var p=calcite.world.BlockPos.unpack(e.block().packedPosition());int flags=wref[0].updateFlags();edits.add(new Edit(new BlockPos(p.x(),p.y(),p.z()),e.block().stateId(),flags));if((flags&2)!=0)pubs.sink(DIM).accept(e);bref[0].changed(e,flags);});wref[0]=world;world.bind(sim);
                var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),new LiveFluidWorld.Effects(){
                    public void destroyWithDrops(BlockPos p,int n){throw new AssertionError();}public void event(BlockPos p,int id,int data){throw new AssertionError();}
                    public void sound(BlockPos p,String id){throw new AssertionError();}public void blockChanged(BlockPos p){throw new AssertionError();}
                    public void stockSound(BlockPos p,String id,float vol,float pitch){pubs.stockBlockSound(DIM,p,id,vol,pitch,seeds.getAsLong());}
                },random,1,2,false,false,false);
                var blocks=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),fluids,512);bref[0]=blocks;
                var vibrations=new LiveSavedVibrations(level,world,blocks);vibrations.feedback((p,q,t)->{throw new AssertionError("receiver selection only");});blocks.dripleafVibrations(vibrations::dripleafChanged);
                sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,age.get(),0);check(level.blocksTicking(CENTER),"held ticking body");
                world.scheduleBlock(KIND,A,1,0);world.scheduleBlock(KIND,B,121,0);world.scheduleBlock(KIND,C,121,0);
                age.set(1);sim.tickAt(true,age.get(),0);receipt(world,disk,pubs,edits,A,2,1,0);check(world.hasBlockTick(KIND,A),"10 tick partial");
                age.set(10);sim.tickAt(true,age.get(),0);expected(world,A,2);check(edits.isEmpty()&&draws.get()==1,"not before delay");
                age.set(11);sim.tickAt(true,age.get(),0);receipt(world,disk,pubs,edits,A,3,11,1);check(world.hasBlockTick(KIND,A),"100 tick full");
                age.set(110);sim.tickAt(true,age.get(),0);expected(world,A,3);check(edits.isEmpty(),"not before full delay");
                age.set(111);sim.tickAt(true,age.get(),0);receipt(world,disk,pubs,edits,A,0,111,2);check(!world.hasBlockTick(KIND,A),"none does not queue");
                check(world.replace(POWER_B,REDSTONE,3).isPresent(),"real adjacent power");receipt(world,disk,pubs,edits,B,0,111,3);check(world.hasBlockTick(KIND,B),"existing timer retained on reset");
                check(world.replace(POWER_D,REDSTONE,3).isPresent(),"powered already-flat leaf");expected(world,D,0);check(edits.stream().noneMatch(e->e.pos.equals(D))&&draws.get()==4&&pubs.drain().stream().noneMatch(p->p.effect()!=null),"none reset no edit/event/draw");edits.clear();
                age.set(121);sim.tickAt(true,age.get(),0);receipt(world,disk,pubs,edits,C,0,121,4);expected(world,B,0);check(!world.hasBlockTick(KIND,B)&&!world.hasBlockTick(KIND,C)&&draws.get()==5,"powered saved tick reset and stale timer no draw");
            }
            var doc=disk.read(CENTER).orElseThrow();var col=SavedChunkFeed.decodeStock(doc,BOUNDS).world();for(var at:List.of(A,B,C,D))check(col.block(at.x(),at.y(),at.z())==leaf(0),"cold flat state");
            check(TICKS.read(CENTER,doc.tag()).blocks().isEmpty(),"cold timers consumed");
        } finally{try(var files=Files.walk(dir)){for(var file:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(file);}}
        System.out.println("stock dripleaf: 5 flags2 tilt edits, 5 physical source-less candidate receipts, 5 positional native-format sounds/float draws, exact 10/100 delays, powered reset + stale no-op, cold Anvil");
    }
    private static final class Columns implements TicketedStockChunks.Storage {
        private final Path dir;
        Columns(Path dir)throws IOException{this.dir=dir;Files.createDirectories(dir);}
        Optional<ChunkNbtDocument> read(ChunkPos p)throws IOException{
            try(var f=AnvilRegionFile.openReadOnly(dir,p.regionX(),p.regionZ())){return ChunkNbtDocument.readFrom(f,p);}
            catch(NoSuchFileException missing){return Optional.empty();}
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
                    if(p.equals(CENTER)&&y==0)INITIAL.forEach((at,s)->palette.set(at.x(),at.y(),at.z(),s));
                    doc=doc.withSection(ChunkSectionNbt.create(y).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),palette));
                }
                var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));
                if(p.equals(CENTER))f.put("block_entities",new ListTag(10,List.of(sensorRow())));
                doc=doc.withTag(new CompoundTag(f));write(doc);
            }
            var decoded=SavedChunkFeed.decodeStock(doc,BOUNDS);
            return Optional.of(new FreshStockLighting.Full(decoded.packet(),TICKS.read(p,doc.tag()),doc));
        }
        public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean ok)throws IOException{
            check(ok.get()&&Arrays.equals(read(p).orElseThrow().bytes(),before.bytes()),"physical owner compare and save");
            write(after);
        }
        public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos p,FreshStockLighting.Generated g,AtomicBoolean ok){throw new AssertionError("unexpected generation");}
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
