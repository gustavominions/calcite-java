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

/** Native hopper power flags on the actual held block/transfer owner. */
public final class StockHopperPowerTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,2,false);
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final Direction[] FACES={Direction.DOWN,Direction.NORTH,Direction.SOUTH,Direction.WEST,Direction.EAST};
    private static final int COUNT=FACES.length;
    private static final int KIND=R.blockStates().decode(new StringTag("minecraft:hopper"));
    private static final int BARREL=R.blockStates().decode(new StringTag("minecraft:barrel"));
    private static final int STONE=R.blockStates().decode(new StringTag("minecraft:stone"));
    private static final int POWER=R.blockStates().decode(new StringTag("minecraft:redstone_block"));
    private static final Map<BlockPos,Integer> INITIAL=new LinkedHashMap<>();
    static {
        for(int i=0;i<COUNT;i++){
            INITIAL.put(pos(i),hopper(i,true));INITIAL.put(target(i),BARREL);
        }
    }
    private static BlockPos pos(int i){return new BlockPos(3+(i%3)*5,6,3+(i/3)*5);}
    private static BlockPos target(int i){return FACES[i].move(pos(i));}
    private static BlockPos source(int i){return pos(i).offset(0,1,0);}
    private static BlockPos neutral(int i){return i==0?pos(i).offset(1,0,0):pos(i).offset(0,-1,0);}
    private static int hopper(int i,boolean enabled){return R.blockStates().decode(new CompoundTag(Map.of(
            "id",new StringTag("minecraft:hopper"),"properties",new CompoundTag(Map.of(
                    "facing",new StringTag(FACES[i].name().toLowerCase(Locale.ROOT)),
                    "enabled",new StringTag(Boolean.toString(enabled)))))));}
    private static CompoundTag item(int count){return new CompoundTag(Map.of("Slot",new ByteTag((byte)0),
            "id",new StringTag("minecraft:stone"),"count",new IntTag(count)));}
    private static ListTag items(int count){return count==0?new ListTag(0,List.of()):new ListTag(10,List.of(item(count)));}
    private static CompoundTag row(BlockPos p,String kind,int count,int cooldown,int marker){
        var f=new LinkedHashMap<String,Tag>();f.put("id",new StringTag("minecraft:"+kind));
        f.put("x",new IntTag(p.x()));f.put("y",new IntTag(p.y()));f.put("z",new IntTag(p.z()));
        f.put("Items",items(count));f.put("CustomName",new StringTag(kind+" #"+marker));
        if(kind.equals("hopper"))f.put("TransferCooldown",new IntTag(cooldown));
        return new CompoundTag(f);
    }
    private static int slot(BlockPos p){for(int i=0;i<COUNT;i++)if(p.equals(pos(i)))return i;return -1;}
    private static int block(ChunkNbtDocument doc,BlockPos p)throws IOException{
        return SavedChunkFeed.decodeStock(doc,BOUNDS).world().block(p.x()&15,p.y(),p.z()&15);
    }
    private static CompoundTag saved(ChunkNbtDocument doc,BlockPos p){
        return ((ListTag)doc.tag().children().get("block_entities")).elements().stream().map(t->(CompoundTag)t)
                .filter(t->new IntTag(p.x()).equals(t.children().get("x"))&&new IntTag(p.y()).equals(t.children().get("y"))
                        &&new IntTag(p.z()).equals(t.children().get("z"))).findFirst().orElseThrow();
    }
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static void counts(LivePlayWorld world,int i,int h,int b,int cooldown){
        check(world.blockEntity(pos(i)).orElseThrow().equals(row(pos(i),"hopper",h,cooldown,i)),"live hopper exact row "+i);
        check(world.blockEntity(target(i)).orElseThrow().equals(row(target(i),"barrel",b,0,i)),"live barrel exact row "+i);
    }
    private static void diskCounts(Columns disk,int i,boolean enabled,int h,int b,int cooldown)throws IOException{
        var doc=disk.read(CENTER).orElseThrow();check(block(doc,pos(i))==hopper(i,enabled),"physical enabled/facing "+i);
        check(saved(doc,pos(i)).equals(row(pos(i),"hopper",h,cooldown,i)),"saved hopper exact row "+i);
        check(saved(doc,target(i)).equals(row(target(i),"barrel",b,0,i)),"saved barrel exact row "+i);
    }
    private record Edit(int slot,int state,int flags){}
    public static void main(String[] args)throws Exception{
        var dir=Files.createTempDirectory("stock-hopper-power");var disk=new Columns(dir);var age=new AtomicLong();
        var edits=new ArrayList<Edit>();var expected=new ArrayList<Edit>();var ticks=new ArrayList<Integer>();
        try{
            for(int pass=0;pass<2;pass++){
                var bref=new LiveBlockUpdates[1];var wref=new LivePlayWorld[1];
                try(var level=new TicketedStockLevel(2,1,disk,p->{throw new AssertionError("generation");},new Immediate(),false,TICKS,age::get,BOUNDS);
                    var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),
                            new TicketedStockSimulation.Hooks(){
                                public void block(calcite.game.ScheduledBlockTicks.Owned t){
                                    check(t.tick().kind()==KIND,"unexpected scheduled kind");ticks.add(slot(t.tick().position()));
                                    bref[0].tick(t.tick().kind(),t.tick().position());
                                }
                                public void fluid(calcite.game.ScheduledBlockTicks.Owned t){throw new AssertionError("fluid");}
                                public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long t)throws IOException{wref[0].saveTicks(p,q,t,TICKS);}
                            },age::get)){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(CENTER,new Ticket(Type.FORCED,31))));
                    for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);
                    level.promoteWaitingBodies();level.settleBetweenTicks();
                    var world=new LivePlayWorld(level,false,e->{
                        if(e.block()==null)return;
                        var q=calcite.world.BlockPos.unpack(e.block().packedPosition());var at=new BlockPos(q.x(),q.y(),q.z());
                        int i=slot(at);
                        if(i>=0){
                            edits.add(new Edit(i,e.block().stateId(),wref[0].updateFlags()));
                            try {check(block(disk.read(CENTER).orElseThrow(),at)==e.block().stateId(),"durable before flags2 publication");}
                            catch(IOException failure){throw new UncheckedIOException(failure);}
                        }
                        bref[0].changed(e,wref[0].updateFlags());
                    });wref[0]=world;world.bind(sim);
                    var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError("drops");}
                        public void event(BlockPos p,int id,int data){throw new AssertionError("level events");}
                        public void sound(BlockPos p,String id){throw new AssertionError("sound");}
                        public void blockChanged(BlockPos p){throw new AssertionError("fluid change");}
                        public void stockSound(BlockPos p,String id,float volume,float pitch){throw new AssertionError("stock sound");}
                    },new RandomGenerator(){public long nextLong(){throw new AssertionError("level RNG");}},1,2,false,false,false);
                    var blocks=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),fluids,512);
                    bref[0]=blocks;sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,age.get(),0);
                    if(pass==1){
                        for(int i=0;i<COUNT;i++){
                            check(world.state(pos(i)).orElseThrow()==hopper(i,true),"reopened facing/enable "+i);
                            counts(world,i,2,1,8);check(world.hasBlockTick(KIND,pos(i)),"reopened scheduled transfer "+i);
                        }
                        continue;
                    }
                    for(int i=0;i<COUNT;i++){
                        counts(world,i,3,0,0);blocks.resumeBlockEntity(world.blockEntity(pos(i)).orElseThrow());
                        check(world.hasBlockTick(KIND,pos(i)),"existing hopper wake");
                        check(world.replace(source(i),POWER,3).isPresent(),"actual rising held neighbor");
                        expected.add(new Edit(i,hopper(i,false),2));
                        check(edits.equals(expected)&&world.state(pos(i)).orElseThrow()==hopper(i,false),"native disable flags2/facing");
                        check(world.replace(neutral(i),STONE,3).isPresent(),"ordinary unchanged power neighbor");
                        check(world.replace(neutral(i),0,3).isPresent(),"ordinary unchanged power neighbor removed");
                        check(edits.equals(expected),"unchanged enabled has no publish");
                        diskCounts(disk,i,false,3,0,0);
                    }
                    age.set(1);sim.tickAt(true,age.get(),0);
                    check(ticks.equals(List.of(0,1,2,3,4)),"old disabled wakes reached existing owner once");
                    for(int i=0;i<COUNT;i++){
                        counts(world,i,3,0,0);check(!world.hasBlockTick(KIND,pos(i)),"disabled does not schedule further Java transfer");
                        expected.add(new Edit(i,hopper(i,true),2));
                        if(i==0){
                            disk.refuse=true;
                            try{world.replace(source(i),0,3);throw new AssertionError("expected re-enable save failure");}
                            catch(UncheckedIOException failure){check(failure.getCause().getMessage().contains("expected hopper re-enable refusal"),"specific failure");}
                            check(!disk.refuse&&edits.size()==expected.size()-1&&!world.hasBlockTick(KIND,pos(i)),"failed enabled publication/wake silent");
                            diskCounts(disk,i,false,3,0,0);
                            world.flush();world.flush();
                        }else check(world.replace(source(i),0,3).isPresent(),"actual falling held neighbor");
                        check(edits.equals(expected)&&world.state(pos(i)).orElseThrow()==hopper(i,true),"native re-enable flags2/facing");
                        check(world.hasBlockTick(KIND,pos(i)),"one wake after durable enabled publication");
                        diskCounts(disk,i,true,3,0,0);
                    }
                    age.set(2);sim.tickAt(true,age.get(),0);
                    check(ticks.equals(List.of(0,1,2,3,4,0,1,2,3,4)),"one new wake per enabled owner in order");
                    check(edits.equals(expected),"no spurious block transitions on transfer");
                    for(int i=0;i<COUNT;i++){counts(world,i,2,1,8);diskCounts(disk,i,true,2,1,8);}
                }
                var saved=TICKS.read(CENTER,disk.read(CENTER).orElseThrow().tag());
                var want=new ArrayList<calcite.game.ScheduledBlockTicks.Saved>();
                for(int i=0;i<COUNT;i++)want.add(new calcite.game.ScheduledBlockTicks.Saved(KIND,pos(i),8,0));
                check(saved.blocks().equals(want)&&saved.fluids().isEmpty(),"actual posttransfer queue "+saved);
            }
            check(edits.size()==10,"exactly ten physical flags2 publications");
        }finally{try(var fs=Files.walk(dir)){for(var f:fs.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
        System.out.println("5 hopper facings: 10 durable flags2 enable/disable edges, 10 silent unchanged-signal edits, 5 blocked old wakes and 5 actual barrel transfers, failed re-enable write retry, 5 physical cooldown/queue rows across Anvil reopen");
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
                    if(p.equals(CENTER)&&y==0)INITIAL.forEach((at,s)->palette.set(at.x(),at.y(),at.z(),s));
                    doc=doc.withSection(ChunkSectionNbt.create(y).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),palette));
                }
                var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));
                if(p.equals(CENTER)){
                    var rows=new ArrayList<Tag>();for(int i=0;i<COUNT;i++){
                        rows.add(row(pos(i),"hopper",3,0,i));rows.add(row(target(i),"barrel",0,0,i));
                    }
                    f.put("block_entities",new ListTag(10,rows));
                }
                doc=doc.withTag(new CompoundTag(f));write(doc);
            }
            var decoded=SavedChunkFeed.decodeStock(doc,BOUNDS);
            return Optional.of(new FreshStockLighting.Full(decoded.packet(),TICKS.read(p,doc.tag()),doc));
        }
        public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean ok)throws IOException{
            check(ok.get()&&Arrays.equals(read(p).orElseThrow().bytes(),before.bytes()),"physical owner compare and save");
            if(refuse&&p.equals(CENTER)&&block(after,pos(0))==hopper(0,true)&&block(before,pos(0))==hopper(0,false)){
                refuse=false;throw new IOException("expected hopper re-enable refusal");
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
