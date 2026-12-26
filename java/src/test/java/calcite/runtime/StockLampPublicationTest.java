package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.game.MovementShapeCatalog;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.random.RandomGenerator;

/** Native lamp flags 2 preserve shape propagation without receiver fanout. */
public final class StockLampPublicationTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,2,false);
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final String DIM="minecraft:overworld";

    private static final BlockPos LAMP=new BlockPos(4,6,4),SOURCE=LAMP.offset(0,-1,0),OBSERVER=LAMP.offset(-1,0,0),
            REPEATER=LAMP.offset(1,0,0),REAR=REPEATER.offset(1,0,0);
    private static int state(String id,String... kv){
        var props=new HashMap<String,Tag>();for(int i=0;i<kv.length;i+=2)props.put(kv[i],new StringTag(kv[i+1]));
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+id),"properties",new CompoundTag(props))));
    }
    private static int lamp(boolean on){return state("redstone_lamp","lit",""+on);}
    private static int observer(boolean on){return state("observer","facing","east","powered",""+on);}
    private static final int REPEATER_OFF=state("repeater","facing","east","delay","1","locked","false","powered","false"),
            LAMP_KIND=state("redstone_lamp"),OBSERVER_KIND=state("observer"),REPEATER_KIND=state("repeater"),
            STONE=state("stone"),POWER=state("redstone_block");
    private static final Map<BlockPos,Integer> INITIAL=Map.of(
            LAMP,lamp(false),SOURCE,STONE,OBSERVER,observer(false),REPEATER,REPEATER_OFF,
            REPEATER.offset(0,-1,0),STONE,REAR,POWER);
    private record Edit(BlockPos pos,int flags,int state){}
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static void expect(LivePlayWorld w,BlockPos p,int s){
        check(w.state(p).orElseThrow()==s,"actual state "+p+" "+R.commandText(w.state(p).orElseThrow())+" expected "+R.commandText(s));
    }
    private static void stillRepeater(LivePlayWorld world){
        expect(world,REPEATER,REPEATER_OFF);
        check(!world.hasBlockTick(REPEATER_KIND,REPEATER),"lamp emitted an imaginary neighbor notification");
    }
    public static void main(String[] args)throws Exception{
        var dir=Files.createTempDirectory("stock-lamp-flags");var disk=new Columns(dir);var age=new AtomicLong();
        var edits=new ArrayList<Edit>();
        try{
            for(int pass=0;pass<2;pass++){
                var bref=new LiveBlockUpdates[1];var wref=new LivePlayWorld[1];
                try(var level=new TicketedStockLevel(2,1,disk,p->{throw new AssertionError("generation");},new Immediate(),false,TICKS,age::get,BOUNDS);
                    var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),
                            new TicketedStockSimulation.Hooks(){
                                public void block(calcite.game.ScheduledBlockTicks.Owned t){bref[0].tick(t.tick().kind(),t.tick().position());}
                                public void fluid(calcite.game.ScheduledBlockTicks.Owned t){throw new AssertionError("fluid");}
                                public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long t)throws IOException{wref[0].saveTicks(p,q,t,TICKS);}
                            },age::get)){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(CENTER,new Ticket(Type.FORCED,31))));
                    for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);
                    level.promoteWaitingBodies();level.settleBetweenTicks();
                    var world=new LivePlayWorld(level,false,e->{
                        if(e.block()==null)return;
                        var q=calcite.world.BlockPos.unpack(e.block().packedPosition());var pos=new BlockPos(q.x(),q.y(),q.z());
                        if(!pos.equals(SOURCE))edits.add(new Edit(pos,wref[0].updateFlags(),e.block().stateId()));
                        bref[0].changed(e,wref[0].updateFlags());
                    });wref[0]=world;world.bind(sim);
                    var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError();}
                        public void event(BlockPos p,int id,int data){throw new AssertionError();}
                        public void sound(BlockPos p,String id){throw new AssertionError();}
                        public void blockChanged(BlockPos p){throw new AssertionError();}
                    },new RandomGenerator(){public long nextLong(){throw new AssertionError("no level draw");}},1,2,false,false,false);
                    var blocks=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),fluids,512);bref[0]=blocks;
                    sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,age.get(),0);
                    stillRepeater(world);expect(world,REAR,POWER);
                    if(pass==0){
                        expect(world,LAMP,lamp(false));expect(world,OBSERVER,observer(false));
                        check(world.replace(SOURCE,POWER,3).isPresent(),"ordinary source rise");
                        expect(world,LAMP,lamp(true));expect(world,OBSERVER,observer(false));stillRepeater(world);
                        check(world.hasBlockTick(OBSERVER_KIND,OBSERVER),"flags 2 still propagates shape");
                        check(edits.equals(List.of(new Edit(LAMP,2,lamp(true)))),"native initial publication");
                        age.set(1);sim.tickAt(true,age.get(),0);expect(world,OBSERVER,observer(false));stillRepeater(world);
                        age.set(2);sim.tickAt(true,age.get(),0);
                        expect(world,OBSERVER,observer(true));stillRepeater(world);
                        check(world.replace(SOURCE,STONE,3).isPresent(),"ordinary source fall");
                        expect(world,LAMP,lamp(true));check(world.hasBlockTick(LAMP_KIND,LAMP),"four-turn lamp release");
                        check(edits.equals(List.of(new Edit(LAMP,2,lamp(true)),new Edit(OBSERVER,2,observer(true)))),"shape pulse then pending release");
                    }else{
                        expect(world,LAMP,lamp(true));expect(world,OBSERVER,observer(true));expect(world,SOURCE,STONE);
                        check(world.hasBlockTick(OBSERVER_KIND,OBSERVER)&&world.hasBlockTick(LAMP_KIND,LAMP),"restored physical queues");
                        age.set(3);sim.tickAt(true,age.get(),0);expect(world,OBSERVER,observer(true));expect(world,LAMP,lamp(true));
                        age.set(4);sim.tickAt(true,age.get(),0);expect(world,OBSERVER,observer(false));expect(world,LAMP,lamp(true));stillRepeater(world);
                        age.set(5);sim.tickAt(true,age.get(),0);
                        check(world.replace(SOURCE,POWER,3).isPresent(),"repower before pending release");
                        age.set(6);sim.tickAt(true,age.get(),0);expect(world,LAMP,lamp(true));expect(world,OBSERVER,observer(false));stillRepeater(world);
                        check(!world.hasBlockTick(LAMP_KIND,LAMP),"stale release consumed without state change");
                        check(world.replace(SOURCE,STONE,3).isPresent(),"second source fall");
                        age.set(9);sim.tickAt(true,age.get(),0);expect(world,LAMP,lamp(true));stillRepeater(world);
                        age.set(10);sim.tickAt(true,age.get(),0);expect(world,LAMP,lamp(false));expect(world,OBSERVER,observer(false));stillRepeater(world);
                        check(world.hasBlockTick(OBSERVER_KIND,OBSERVER),"off publication also shape-propagates");
                        age.set(12);sim.tickAt(true,age.get(),0);expect(world,OBSERVER,observer(true));stillRepeater(world);
                        age.set(14);sim.tickAt(true,age.get(),0);expect(world,OBSERVER,observer(false));stillRepeater(world);
                    }
                }
                var saved=TICKS.read(CENTER,disk.read(CENTER).orElseThrow().tag());
                check(saved.fluids().isEmpty(),"no fluid ticks");
                var expected=pass==0?List.of(new calcite.game.ScheduledBlockTicks.Saved(OBSERVER_KIND,OBSERVER,2,0),
                        new calcite.game.ScheduledBlockTicks.Saved(LAMP_KIND,LAMP,4,0)):List.of();
                check(saved.blocks().equals(expected),"physical queue "+saved.blocks());
            }
            check(edits.equals(List.of(new Edit(LAMP,2,lamp(true)),new Edit(OBSERVER,2,observer(true)),
                    new Edit(OBSERVER,2,observer(false)),new Edit(LAMP,2,lamp(false)),
                    new Edit(OBSERVER,2,observer(true)),new Edit(OBSERVER,2,observer(false)))),"exact ordered state publications "+edits);
        }finally{try(var fs=Files.walk(dir)){for(var f:fs.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
        System.out.println("native lamp flags2: two lamp publications and four actual observer half-pulses, no unrelated repeater notification, stale release suppressed, physical 2/4-turn queues over Anvil reopen");
    }
    private static final class Columns implements TicketedStockChunks.Storage {
        private final Path dir;
        Columns(Path dir){this.dir=dir;}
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
