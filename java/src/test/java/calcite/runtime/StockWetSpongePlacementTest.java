package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.game.FlowingFluid;
import calcite.game.MovementShapeCatalog;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.random.RandomGenerator;

/** Actual stock ordinary wet sponge replacement, final native dry publication. */
public final class StockWetSpongePlacementTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,2,false);
    private static final BlockPos SOURCE=new BlockPos(4,6,4);
    private static final int AIR=state("air"),WET=state("wet_sponge"),DRY=state("sponge"),STONE=state("stone");
    private static int state(String name){return R.blockStates().decode(new StringTag("minecraft:"+name));}
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private record Case(boolean hot,boolean stone,boolean refuse,float draw){int expected(){return hot?DRY:WET;}}
    private static List<Case> cases(){return List.of(new Case(true,false,true,0f),new Case(true,true,false,.75f),new Case(false,true,false,.5f));}
    private static int savedBlock(ChunkNbtDocument doc)throws IOException{return SavedChunkFeed.decodeStock(doc,BOUNDS).world().block(SOURCE.x(),SOURCE.y(),SOURCE.z());}
    public static void main(String[] args)throws Exception{
        for(Case c:cases())run(c);
        System.out.println("stock wet sponge: 3 actual Anvil ordinary placements, dry final-only in hot realm, 1 denied write/retry, 2 exact dry event/sound receipts, cold wet control unchanged");
    }
    private static void run(Case c)throws Exception{
        var dir=Files.createTempDirectory("wet-sponge-final");var disk=new Columns(dir,c);var age=new AtomicLong(0);
        var edits=new AtomicInteger();var events=new AtomicInteger();var draws=new AtomicInteger();var sounds=new AtomicInteger();
        var wref=new LivePlayWorld[1];var bref=new LiveBlockUpdates[1];
        var pubs=new LiveBlockPublications();var seeds=pubs.soundSeeds("minecraft:the_nether");var trace=new ArrayList<String>();
        try{
            try(var level=new TicketedStockLevel(2,1,disk,p->{throw new AssertionError("generation");},new Immediate(),false,TICKS,age::get,BOUNDS);
                var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),new TicketedStockSimulation.Hooks(){
                    public void block(calcite.game.ScheduledBlockTicks.Owned t){throw new AssertionError("no timer");}public void fluid(calcite.game.ScheduledBlockTicks.Owned t){throw new AssertionError();}
                    public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long time)throws IOException{wref[0].saveTicks(p,q,time,TICKS);}
                },age::get)){
                level.restoreTickets(List.of(new TicketSavedData.Restored(CENTER,new Ticket(Type.FORCED,31))));
                for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);level.promoteWaitingBodies();level.settleBetweenTicks();
                var world=new LivePlayWorld(level,false,e->{
                    check(e.block()!=null&&e.block().packedPosition()==SOURCE.pack()&&e.block().stateId()==c.expected()&&wref[0].updateFlags()==3&&edits.incrementAndGet()==1&&events.get()==0&&draws.get()==0,"single final outward flags3");
                    try{check(savedBlock(disk.read(CENTER).orElseThrow())==c.expected(),"physical before outward edit");}catch(IOException x){throw new java.io.UncheckedIOException(x);}
                    trace.add("publish:"+(c.hot()?"dry":"wet")+":3");bref[0].changed(e,wref[0].updateFlags());
                });wref[0]=world;world.bind(sim);
                var random=new RandomGenerator(){
                    public long nextLong(){throw new AssertionError("no extra native draw");}
                    public float nextFloat(){check(c.hot()&&draws.incrementAndGet()==1&&events.get()==1&&edits.get()==1,"native only pitch draw after event");return c.draw();}
                };
                var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),new LiveFluidWorld.Effects(){
                    public void destroyWithDrops(BlockPos p,int n){throw new AssertionError();}
                    public void event(BlockPos p,int id,int data){check(c.hot()&&p.equals(SOURCE)&&id==2009&&data==0&&events.incrementAndGet()==1&&edits.get()==1&&draws.get()==0,"native dry event after publication");trace.add("event:2009:0");pubs.levelEvent("minecraft:the_nether",p,id,data);}
                    public void sound(BlockPos p,String id){throw new AssertionError();}public void blockChanged(BlockPos p){throw new AssertionError();}
                    public void stockSound(BlockPos p,String id,float volume,float pitch){
                        check(c.hot()&&p.equals(SOURCE)&&id.equals("minecraft:block.wet_sponge.dries")&&volume==1f&&Float.floatToRawIntBits(pitch)==Float.floatToRawIntBits((1f+c.draw()*.2f)*.7f)&&sounds.incrementAndGet()==1&&events.get()==1&&draws.get()==1,"native sound/pitch");
                        trace.add("sound:"+Integer.toUnsignedString(Float.floatToRawIntBits(pitch)));pubs.stockBlockSound("minecraft:the_nether",p,id,volume,pitch,seeds.getAsLong());
                    }
                },random,1,2,c.hot(),true,false);
                var blocks=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),fluids,512);bref[0]=blocks;
                sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,0,0);
                check(world.state(SOURCE).orElseThrow()==AIR,"actual empty placement cell");
                if(c.refuse()){
                    try{world.replace(SOURCE,WET,3);throw new AssertionError("expected source save refusal");}
                    catch(IOException failure){check(failure.getMessage().contains("expected final sponge refusal"),"specific source refusal");}
                    check(savedBlock(disk.read(CENTER).orElseThrow())==AIR&&edits.get()==0&&events.get()==0&&draws.get()==0&&sounds.get()==0&&pubs.drain().isEmpty(),"no premature wet/dry effect");
                    world.flush();world.flush();
                }else check(world.replace(SOURCE,WET,3).isPresent(),"actual placement");
                check(world.state(SOURCE).orElseThrow()==c.expected()&&edits.get()==1&&events.get()==(c.hot()?1:0)&&draws.get()==events.get()&&sounds.get()==events.get(),"one final durable result");
                var output=pubs.drain();check(output.size()==(c.hot()?2:0),"only dry event and sound");
                if(c.hot()){
                    check(HexFormat.of().formatHex(output.get(0).body()).equals("30000007d900000100000040060000000000"),"native dry event wire");
                    check(HexFormat.of().formatHex(output.get(1).body()).equals(c.draw()==0?"78cc09040000002400000034000000243f8000003f333333e220a8397b1dcdaf":"78cc09040000002400000034000000243f8000003f4e147ae220a8397b1dcdaf"),"native dry sound wire");
                }
            }
            var after=disk.read(CENTER).orElseThrow();check(savedBlock(after)==c.expected()&&TICKS.read(CENTER,after.tag()).blocks().isEmpty(),"cold final state/no timer");
            check(disk.saves.get()==1,"only one physical source replacement");
            System.out.println((c.hot()?1:0)+"|"+Integer.toUnsignedString(Float.floatToRawIntBits(c.draw()))+"|"+String.join(",",trace));
        }finally{try(var files=Files.walk(dir)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
    private static final class Columns implements TicketedStockChunks.Storage{
        private final Path dir;private final Case c;private boolean refuse;private final AtomicInteger saves=new AtomicInteger();
        Columns(Path dir,Case c){this.dir=dir;this.c=c;refuse=c.refuse();}
        Optional<ChunkNbtDocument> read(ChunkPos p)throws IOException{try(var f=AnvilRegionFile.openReadOnly(dir,p.regionX(),p.regionZ())){return ChunkNbtDocument.readFrom(f,p);}catch(NoSuchFileException missing){return Optional.empty();}}
        void write(ChunkNbtDocument doc)throws IOException{var p=doc.position();try(var f=AnvilRegionFile.open(dir,p.regionX(),p.regionZ(),true)){doc.writeTo(f,AnvilCompression.DEFLATE,1);}}
        public Optional<FreshStockLighting.Full> load(ChunkPos p)throws IOException{
            var doc=read(p).orElse(null);if(doc==null){
                doc=ChunkNbtDocument.createFull(p,0);
                for(int y=0;y<2;y++){
                    var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
                    if(p.equals(CENTER)&&y==0&&c.stone())palette.set(SOURCE.x(),SOURCE.y()-1,SOURCE.z(),STONE);
                    doc=doc.withSection(ChunkSectionNbt.create(y).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),palette));
                }
                var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));doc=doc.withTag(new CompoundTag(f));write(doc);
            }
            var decoded=SavedChunkFeed.decodeStock(doc,BOUNDS);return Optional.of(new FreshStockLighting.Full(decoded.packet(),TICKS.read(p,doc.tag()),doc));
        }
        public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean ok)throws IOException{
            check(ok.get()&&Arrays.equals(read(p).orElseThrow().bytes(),before.bytes()),"physical CAS");
            if(p.equals(CENTER)&&savedBlock(before)!=savedBlock(after)){
                check(savedBlock(before)==AIR&&savedBlock(after)==c.expected(),"no transient wet save");
                if(refuse){refuse=false;throw new IOException("expected final sponge refusal");}saves.incrementAndGet();
            }
            write(after);
        }
        public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos p,FreshStockLighting.Generated g,AtomicBoolean ok){throw new AssertionError();}
    }
    private static final class Immediate extends AbstractExecutorService{
        public void execute(Runnable job){job.run();}public void shutdown(){}
        public List<Runnable> shutdownNow(){return List.of();}public boolean isShutdown(){return false;}public boolean isTerminated(){return false;}public boolean awaitTermination(long t,TimeUnit u){return true;}
    }
}
