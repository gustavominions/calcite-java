package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.game.FlowingFluid.Direction;
import calcite.game.MovementShapeCatalog;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.random.RandomGenerator;

/** Actual native observer afterRemoval output notification before outer publication. */
public final class StockObserverRemovalTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,2,false);
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final Direction[] FACES={Direction.DOWN,Direction.UP,Direction.NORTH,Direction.SOUTH,Direction.WEST,Direction.EAST,
            Direction.DOWN,Direction.NORTH,Direction.WEST,Direction.SOUTH};
    private static final int ACTUAL=6,COUNT=FACES.length;
    private static final int KIND=R.blockStates().decode(new StringTag("minecraft:observer"));
    private static final int HOPPER=R.blockStates().decode(new StringTag("minecraft:hopper"));
    private static final int STONE=R.blockStates().decode(new StringTag("minecraft:stone"));
    private static final Map<BlockPos,Integer> INITIAL=new LinkedHashMap<>();
    static {
        for(int i=0;i<COUNT;i++){
            INITIAL.put(pos(i),observer(FACES[i],i!=7));INITIAL.put(conductor(i),STONE);INITIAL.put(hopperAt(i),hopper(false));
        }
    }
    private static BlockPos pos(int i){return new BlockPos(3+(i%3)*5,i<ACTUAL?6:22,3+((i%6)/3)*6);}
    private static BlockPos conductor(int i){return FACES[i].opposite().move(pos(i));}
    private static BlockPos hopperAt(int i){return FACES[i].opposite().move(conductor(i));}
    private static int observer(Direction d,boolean powered){return R.blockStates().decode(new CompoundTag(Map.of(
            "id",new StringTag("minecraft:observer"),"properties",new CompoundTag(Map.of(
                    "facing",new StringTag(d.name().toLowerCase(Locale.ROOT)),"powered",new StringTag(Boolean.toString(powered)))))));}
    private static int hopper(boolean enabled){return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:hopper"),
            "properties",new CompoundTag(Map.of("enabled",new StringTag(Boolean.toString(enabled)),"facing",new StringTag("down"))))));}
    private static int removed(int i){return (i&1)==0?0:STONE;}
    private static CompoundTag row(int i){var p=hopperAt(i);return new CompoundTag(Map.of("id",new StringTag("minecraft:hopper"),
            "x",new IntTag(p.x()),"y",new IntTag(p.y()),"z",new IntTag(p.z()),"Items",new ListTag(0,List.of()),
            "TransferCooldown",new IntTag(0),"CustomName",new StringTag("observer output "+i)));}
    private static CompoundTag saved(ChunkNbtDocument doc,int i){
        var p=hopperAt(i);return ((ListTag)doc.tag().children().get("block_entities")).elements().stream().map(t->(CompoundTag)t)
                .filter(t->new IntTag(p.x()).equals(t.children().get("x"))&&new IntTag(p.y()).equals(t.children().get("y"))
                        &&new IntTag(p.z()).equals(t.children().get("z"))).findFirst().orElseThrow();
    }
    private static int block(ChunkNbtDocument doc,BlockPos p)throws IOException{
        return SavedChunkFeed.decodeStock(doc,BOUNDS).world().block(p.x()&15,p.y(),p.z()&15);
    }
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private record Edit(BlockPos pos,int state,int flags){}
    public static void main(String[] args)throws Exception{
        var dir=Files.createTempDirectory("stock-observer-removal");var disk=new Columns(dir);var age=new AtomicLong();
        var edits=new ArrayList<Edit>();var expected=new ArrayList<Edit>();
        try{
            for(int pass=0;pass<2;pass++){
                var bref=new LiveBlockUpdates[1];var wref=new LivePlayWorld[1];
                try(var level=new TicketedStockLevel(2,1,disk,p->{throw new AssertionError("generation");},new Immediate(),false,TICKS,age::get,BOUNDS);
                    var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),
                            new TicketedStockSimulation.Hooks(){
                                public void block(calcite.game.ScheduledBlockTicks.Owned t){throw new AssertionError("no time advanced");}
                                public void fluid(calcite.game.ScheduledBlockTicks.Owned t){throw new AssertionError("fluid");}
                                public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long t)throws IOException{wref[0].saveTicks(p,q,t,TICKS);}
                            },age::get)){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(CENTER,new Ticket(Type.FORCED,31))));
                    for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);
                    level.promoteWaitingBodies();level.settleBetweenTicks();
                    var world=new LivePlayWorld(level,false,e->{
                        if(e.block()==null)return;
                        var q=calcite.world.BlockPos.unpack(e.block().packedPosition());var at=new BlockPos(q.x(),q.y(),q.z());
                        edits.add(new Edit(at,e.block().stateId(),wref[0].updateFlags()));
                        try{
                            var doc=disk.read(CENTER).orElseThrow();check(block(doc,at)==e.block().stateId(),"durable block receipt "+at);
                            for(int i=0;i<COUNT;i++)if(at.equals(pos(i))){
                                // Native afterRemoval is before the outer observation.
                                check(block(doc,hopperAt(i))==hopper(i<ACTUAL),"before outer publication output state "+i);
                                check(wref[0].hasBlockTick(HOPPER,hopperAt(i))==(i<ACTUAL),"before outer publication output wake "+i);
                            }
                        }catch(IOException failure){throw new UncheckedIOException(failure);}
                        bref[0].changed(e,wref[0].updateFlags());
                    });wref[0]=world;world.bind(sim);
                    var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError("drops");}
                        public void event(BlockPos p,int id,int data){throw new AssertionError("level events");}
                        public void sound(BlockPos p,String id){throw new AssertionError("sound");}
                        public void blockChanged(BlockPos p){throw new AssertionError("fluid change");}
                        public void stockSound(BlockPos p,String id,float volume,float pitch){throw new AssertionError("stock sound");}
                    },new RandomGenerator(){public long nextLong(){throw new AssertionError("level RNG without redstone experiments");}},1,2,false,false,false);
                    var blocks=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),fluids,512);
                    bref[0]=blocks;sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,age.get(),0);
                    if(pass==1){
                        for(int i=0;i<COUNT;i++){
                            int replacement=i==8?observer(FACES[i],false):removed(i);
                            check(world.state(pos(i)).orElseThrow()==replacement,"cold removal/control "+i);
                            check(world.state(hopperAt(i)).orElseThrow()==hopper(i<ACTUAL),"cold output receiver "+i);
                            check(world.blockEntity(hopperAt(i)).orElseThrow().equals(row(i)),"cold receiver row "+i);
                            check(world.hasBlockTick(HOPPER,hopperAt(i))==(i<ACTUAL),"cold wake "+i);
                        }
                        continue;
                    }
                    for(int i=0;i<COUNT;i++){
                        if(i!=6)world.scheduleBlock(KIND,pos(i),20,0);
                        check(world.state(hopperAt(i)).orElseThrow()==hopper(false),"initial output receiver "+i);
                        check(world.blockEntity(hopperAt(i)).orElseThrow().equals(row(i)),"initial output metadata "+i);
                        if(i<ACTUAL)expected.add(new Edit(hopperAt(i),hopper(true),2));
                        int state=i==8?observer(FACES[i],false):removed(i),flags=i==9?2:3;
                        expected.add(new Edit(pos(i),state,flags));
                        if(i==0){
                            disk.refuse=true;
                            try{world.replace(pos(i),state,flags);throw new AssertionError("expected observer removal storage failure");}
                            catch(IOException failure){check(failure.getMessage().contains("expected observer removal refusal"),"specific failure");}
                            check(!disk.refuse&&edits.isEmpty()&&!world.hasBlockTick(HOPPER,hopperAt(i)),"failed removal has no publication/output wake");
                            check(block(disk.read(CENTER).orElseThrow(),pos(i))==observer(FACES[i],true),"physical original before retry");
                            world.flush();world.flush();
                        }else check(world.replace(pos(i),state,flags).isPresent(),"real removal/control "+i);
                        check(edits.equals(expected),"exact native output-before-removal order "+i+" "+edits);
                        check(world.state(pos(i)).orElseThrow()==state&&world.state(hopperAt(i)).orElseThrow()==hopper(i<ACTUAL),"native after-removal state "+i);
                        check(world.blockEntity(hopperAt(i)).orElseThrow().equals(row(i)),"receiver metadata retained "+i);
                    }
                }
                var doc=disk.read(CENTER).orElseThrow();var saved=TICKS.read(CENTER,doc.tag());
                var want=new ArrayList<calcite.game.ScheduledBlockTicks.Saved>();
                for(int i=0;i<ACTUAL;i++)want.add(new calcite.game.ScheduledBlockTicks.Saved(HOPPER,hopperAt(i),1,0));
                // Stale removed-observer pending rows remain the existing
                // scheduler's responsibility. Witness its actual new wake
                // rows and the live same-kind control tick independently.
                var wakes=saved.blocks().stream().filter(t->t.kind()==HOPPER).toList();
                check(wakes.equals(want)&&saved.fluids().isEmpty(),"physical output-only wake rows "+saved);
                check(saved.blocks().stream().anyMatch(t->t.kind()==KIND&&t.position().equals(pos(8))&&t.delay()==20),"same-kind tick remains");
            }
            check(edits.size()==16,"6 inner flags2 receivers, 6 outer removals, 4 control edits");
        }finally{try(var fs=Files.walk(dir)){for(var f:fs.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
        System.out.println("6 observer facings: 6 physical distance-two hopper flags2 enables BEFORE outer removals, 4 native guard controls, 6 output-only wake rows, failed-write retry and Anvil reopen");
    }
    private static final class Columns implements TicketedStockChunks.Storage {
        private final Path dir;
        boolean refuse;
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
                    if(p.equals(CENTER)){
                        int section=y;INITIAL.forEach((at,s)->{if((at.y()>>4)==section)palette.set(at.x(),at.y()&15,at.z(),s);});
                    }
                    doc=doc.withSection(ChunkSectionNbt.create(y).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),palette));
                }
                var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));
                if(p.equals(CENTER)){
                    var rows=new ArrayList<Tag>();for(int i=0;i<COUNT;i++)rows.add(row(i));f.put("block_entities",new ListTag(10,rows));
                }
                doc=doc.withTag(new CompoundTag(f));write(doc);
            }
            var decoded=SavedChunkFeed.decodeStock(doc,BOUNDS);
            return Optional.of(new FreshStockLighting.Full(decoded.packet(),TICKS.read(p,doc.tag()),doc));
        }
        public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean ok)throws IOException{
            check(ok.get()&&Arrays.equals(read(p).orElseThrow().bytes(),before.bytes()),"physical owner compare and save");
            if(refuse&&p.equals(CENTER)&&block(after,pos(0))==0&&block(before,pos(0))==observer(FACES[0],true)){
                refuse=false;throw new IOException("expected observer removal refusal");
            }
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
