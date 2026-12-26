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

/** Actual cold stock dry sponge with exactly one isolated held source-water neighbor. */
public final class StockSingleSourceSpongeTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,2,false);
    private static final BlockPos SOURCE=new BlockPos(4,6,4);
    private static final int AIR=state("air"),WET=state("wet_sponge"),DRY=state("sponge"),STONE=state("stone"),WATER=state("water");
    private static int state(String name){return R.blockStates().decode(new StringTag("minecraft:"+name));}
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private record Case(FlowingFluid.Direction side,boolean refuse){BlockPos water(){return side.move(SOURCE);}}
    private static List<Case> cases(){return List.of(new Case(FlowingFluid.Direction.EAST,true),new Case(FlowingFluid.Direction.DOWN,false),new Case(FlowingFluid.Direction.NORTH,false));}
    private static int savedBlock(ChunkNbtDocument doc,BlockPos pos)throws IOException{return SavedChunkFeed.decodeStock(doc,BOUNDS).world().block(pos.x(),pos.y(),pos.z());}
    private static void diskReceipt(ChunkNbtDocument doc,Case c,boolean finalState)throws IOException{
        check(savedBlock(doc,SOURCE)==(finalState?WET:AIR)&&savedBlock(doc,c.water())==(finalState?AIR:WATER),"physical combined source/water receipt");
    }
    public static void main(String[] args)throws Exception{
        for(Case c:cases())run(c);
        System.out.println("stock single-source sponge: three actual held cold Anvil placements, one denied pair write/retry, one physical pair, native water flags11 then wet flags2 then registered sound; no transient dry or RNG");
    }
    private static void run(Case c)throws Exception{
        var dir=Files.createTempDirectory("single-source-sponge");var disk=new Columns(dir,c);var age=new AtomicLong(0);
        var edits=new AtomicInteger();var sounds=new AtomicInteger();
        var wref=new LivePlayWorld[1];var bref=new LiveBlockUpdates[1];
        var pubs=new LiveBlockPublications();var seeds=pubs.soundSeeds("minecraft:overworld");var trace=new ArrayList<String>();
        try{
            try(var level=new TicketedStockLevel(2,1,disk,p->{throw new AssertionError("generation");},new Immediate(),false,TICKS,age::get,BOUNDS);
                var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),new TicketedStockSimulation.Hooks(){
                    public void block(calcite.game.ScheduledBlockTicks.Owned t){throw new AssertionError("no timer");}public void fluid(calcite.game.ScheduledBlockTicks.Owned t){throw new AssertionError();}
                    public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long time)throws IOException{wref[0].saveTicks(p,q,time,TICKS);}
                },age::get)){
                level.restoreTickets(List.of(new TicketSavedData.Restored(CENTER,new Ticket(Type.FORCED,31))));
                for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);level.promoteWaitingBodies();level.settleBetweenTicks();
                var world=new LivePlayWorld(level,false,e->{
                    int seq=edits.incrementAndGet();
                    check(e.block()!=null&&sounds.get()==0,"outward before absorb sound");
                    if(seq==1){check(e.block().packedPosition()==c.water().pack()&&e.block().stateId()==AIR&&wref[0].updateFlags()==11,"native water first flags11");trace.add("water:air:11");}
                    else {check(seq==2&&e.block().packedPosition()==SOURCE.pack()&&e.block().stateId()==WET&&wref[0].updateFlags()==2,"native wet second flags2");trace.add("sponge:wet:2");}
                    try{diskReceipt(disk.read(CENTER).orElseThrow(),c,true);}catch(IOException x){throw new java.io.UncheckedIOException(x);}
                    pubs.sink("minecraft:overworld").accept(e);bref[0].changed(e,wref[0].updateFlags());
                });wref[0]=world;world.bind(sim);
                var random=new RandomGenerator(){
                    public long nextLong(){throw new AssertionError("no extra native draw");}
                    public float nextFloat(){throw new AssertionError("no sponge pitch draw");}
                };
                var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),new LiveFluidWorld.Effects(){
                    public void destroyWithDrops(BlockPos p,int n){throw new AssertionError();}
                    public void event(BlockPos p,int id,int data){throw new AssertionError("no level event");}
                    public void sound(BlockPos p,String id){throw new AssertionError();}public void blockChanged(BlockPos p){throw new AssertionError();}
                    public void stockSound(BlockPos p,String id,float volume,float pitch){
                        check(p.equals(SOURCE)&&id.equals("minecraft:block.sponge.absorb")&&volume==1&&pitch==1&&sounds.incrementAndGet()==1&&edits.get()==2,"native absorb sound after wet");
                        trace.add("sound:block.sponge.absorb");pubs.stockBlockSound("minecraft:overworld",p,id,volume,pitch,seeds.getAsLong());
                    }
                },random,1,2,false,true,false);
                var blocks=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),fluids,512);bref[0]=blocks;
                sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,0,0);
                check(world.state(SOURCE).orElseThrow()==AIR&&world.state(c.water()).orElseThrow()==WATER,"actual held empty/source cells");
                if(c.refuse()){
                    try{world.replace(SOURCE,DRY,3);throw new AssertionError("expected source save refusal");}
                    catch(IOException failure){check(failure.getMessage().contains("expected pair sponge refusal"),"specific source refusal");}
                    diskReceipt(disk.read(CENTER).orElseThrow(),c,false);check(edits.get()==0&&sounds.get()==0&&pubs.drain().isEmpty(),"no premature effect");
                    world.flush();world.flush();
                }else check(world.replace(SOURCE,DRY,3).isPresent(),"actual placement");
                check(world.state(SOURCE).orElseThrow()==WET&&world.state(c.water()).orElseThrow()==AIR&&edits.get()==2&&sounds.get()==1,"one final durable pair");
                var output=pubs.drain();var updates=output.stream().filter(p->!p.light()&&p.effect()==null).toList();
                check(updates.size()==1,"one final section packet");var packet=calcite.wire.PlayWorldPackets.readSectionBlocks(updates.getFirst().body());
                var cells=new HashMap<Long,Integer>();for(var block:packet.blocks())cells.put(packet.position().block(block.index()).pack(),block.stateId());
                check(cells.equals(Map.of(SOURCE.pack(),WET,c.water().pack(),AIR)),"only final two states encoded");
                var sound=output.stream().filter(p->p.effect()!=null).toList();check(sound.size()==1,"only native absorb sound");
                check(HexFormat.of().formatHex(sound.getFirst().body()).equals("78c608040000002400000034000000243f8000003f800000e220a8397b1dcdaf"),"native exact absorb sound wire");
            }
            var after=disk.read(CENTER).orElseThrow();diskReceipt(after,c,true);check(TICKS.read(CENTER,after.tag()).blocks().isEmpty(),"cold final pair/no block timer");
            check(disk.saves.get()==1,"only one physical source pair replacement");
            System.out.println(c.side().name().toLowerCase(java.util.Locale.ROOT)+"|"+String.join(",",trace));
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
                    if(p.equals(CENTER)&&y==0)palette.set(c.water().x(),c.water().y(),c.water().z(),WATER);
                    doc=doc.withSection(ChunkSectionNbt.create(y).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),palette));
                }
                var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));doc=doc.withTag(new CompoundTag(f));write(doc);
            }
            var decoded=SavedChunkFeed.decodeStock(doc,BOUNDS);return Optional.of(new FreshStockLighting.Full(decoded.packet(),TICKS.read(p,doc.tag()),doc));
        }
        public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean ok)throws IOException{
            check(ok.get()&&Arrays.equals(read(p).orElseThrow().bytes(),before.bytes()),"physical CAS");
            if(p.equals(CENTER)&&savedBlock(before,SOURCE)!=savedBlock(after,SOURCE)){
                diskReceipt(before,c,false);diskReceipt(after,c,true);
                if(refuse){refuse=false;throw new IOException("expected pair sponge refusal");}saves.incrementAndGet();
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
