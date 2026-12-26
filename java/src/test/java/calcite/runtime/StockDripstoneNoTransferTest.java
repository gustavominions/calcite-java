package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.game.MovementShapeCatalog;
import calcite.game.ScheduledBlockTicks.Saved;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.random.RandomGenerator;

/** From actual held random tick producer to cold saved scheduled native drip consumer. */
public final class StockDripstoneNoTransferTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,2,false);
    private static final BlockPos ROOT=new BlockPos(6,20,8);
    private static final int AIR=state("air"),STONE=state("stone"),TIP=state("pointed_dripstone","thickness","tip","vertical_direction","down","waterlogged","false"),
        MID=state("pointed_dripstone","thickness","middle","vertical_direction","down","waterlogged","false"),
        WATER=state("water"),LAVA=state("lava"),WATER_FLOW=state("water","level","1"),LAVA_FLOW=state("lava","level","1"),EMPTY=state("cauldron");
    private static int state(String name,String... props){
        var values=new LinkedHashMap<String,Tag>();for(int i=0;i<props.length;i+=2)values.put(props[i],new StringTag(props[i+1]));
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+name),"properties",new CompoundTag(values))));
    }
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private record Case(int length,int source,int stone,float first,float second){
        BlockPos tip(){return ROOT.offset(0,1-length,0);}
        int sourceIndex(){return source==AIR?0:source==WATER_FLOW?1:source==LAVA_FLOW?2:source==WATER?3:4;}
    }
    private static List<Case> cases(){return List.of(new Case(1,AIR,0,0f,0f),new Case(5,WATER_FLOW,0,0f,0f),new Case(2,LAVA_FLOW,0,0f,.5f),
            new Case(5,WATER,0,0f,0f),new Case(1,LAVA,0,.5f,0f),new Case(2,WATER,1,0f,0f),new Case(5,LAVA,10,0f,0f),
            new Case(5,WATER,10,.5f,.5f));}
    public static void main(String[] args)throws Exception{
        for(Case c:cases())run(c);
        System.out.println("stock dripstone misses: 8 actual random/Anvil cases (air, flowing water/lava, ten clear, solid stone), native two draw order and byte-identical physical columns without timers/events/edits");
    }
    private static void run(Case c)throws Exception{
        var dir=Files.createTempDirectory("stock-drip-no-transfer");var disk=new Columns(dir,c);var age=new AtomicLong(0);var draws=new AtomicInteger();
        var wref=new LivePlayWorld[1];var bref=new LiveBlockUpdates[1];
        try{
            byte[] before;
            try(var level=new TicketedStockLevel(2,1,disk,p->{throw new AssertionError("generation");},new Immediate(),false,TICKS,age::get,BOUNDS);
                var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),new TicketedStockSimulation.Hooks(){
                    public void block(calcite.game.ScheduledBlockTicks.Owned t){throw new AssertionError("no timer");}public void fluid(calcite.game.ScheduledBlockTicks.Owned t){throw new AssertionError();}
                    public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long time)throws IOException{wref[0].saveTicks(p,q,time,TICKS);}
                },age::get)){
                level.restoreTickets(List.of(new TicketSavedData.Restored(CENTER,new Ticket(Type.FORCED,31))));
                for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);level.promoteWaitingBodies();level.settleBetweenTicks();
                var world=new LivePlayWorld(level,false,e->{throw new AssertionError("no edit");});wref[0]=world;world.bind(sim);
                var random=new RandomGenerator(){
                    public long nextLong(){throw new AssertionError("no further growth draw");}
                    public float nextFloat(){int n=draws.getAndIncrement();if(n==0)return c.first();check(n==1,"only transfer then growth draw");return c.second();}
                };
                var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),new LiveFluidWorld.Effects(){
                    public void destroyWithDrops(BlockPos p,int n){throw new AssertionError();}public void event(BlockPos p,int id,int data){throw new AssertionError("no tip event");}
                    public void sound(BlockPos p,String id){throw new AssertionError();}public void blockChanged(BlockPos p){throw new AssertionError();}
                },random,1,2,false,true,false);
                var blocks=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),fluids,512);bref[0]=blocks;
                var owner=new LiveRandomBlockTicks(level,world,fluids,false);owner.stockDripstone(new LiveStockDripstone(world,fluids,blocks::blockKind));
                sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,0,0);
                before=disk.read(CENTER).orElseThrow().bytes();
                check(world.state(ROOT.offset(0,1,0)).orElseThrow()==STONE&&world.state(ROOT.offset(0,2,0)).orElseThrow()==c.source()&&world.state(c.tip()).orElseThrow()==TIP,"held exact geometry");
                owner.tick(ROOT,random);check(draws.get()==2,"actual native two draw miss");
                check(Arrays.equals(before,disk.read(CENTER).orElseThrow().bytes()),"no physical mutation after miss");
            }
            var after=disk.read(CENTER).orElseThrow();check(Arrays.equals(before,after.bytes())&&TICKS.read(CENTER,after.tag()).blocks().isEmpty(),"cold physical receipt unchanged");
            System.out.println(c.length()+"|"+c.sourceIndex()+"|"+c.stone()+"|"+Integer.toUnsignedString(Float.floatToRawIntBits(c.first()))+"|"+Integer.toUnsignedString(Float.floatToRawIntBits(c.second()))+"|"+draws.get());
        }finally{try(var files=Files.walk(dir)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
    private static final class Columns implements TicketedStockChunks.Storage{
        private final Path dir;private final Case c;
        Columns(Path dir,Case c){this.dir=dir;this.c=c;}
        Optional<ChunkNbtDocument> read(ChunkPos p)throws IOException{try(var f=AnvilRegionFile.openReadOnly(dir,p.regionX(),p.regionZ())){return ChunkNbtDocument.readFrom(f,p);}catch(NoSuchFileException missing){return Optional.empty();}}
        void write(ChunkNbtDocument doc)throws IOException{var p=doc.position();try(var f=AnvilRegionFile.open(dir,p.regionX(),p.regionZ(),true)){doc.writeTo(f,AnvilCompression.DEFLATE,1);}}
        private void at(RuntimePalette palette,int section,BlockPos p,int state){if((p.y()>>4)==section)palette.set(p.x()&15,p.y()&15,p.z()&15,state);}
        public Optional<FreshStockLighting.Full> load(ChunkPos p)throws IOException{
            var doc=read(p).orElse(null);if(doc==null){
                doc=ChunkNbtDocument.createFull(p,0);
                for(int y=0;y<2;y++){
                    var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
                    if(p.equals(CENTER)){
                        for(int i=0;i<c.length();i++)at(palette,y,ROOT.offset(0,-i,0),i==c.length()-1?TIP:MID);
                        at(palette,y,ROOT.offset(0,1,0),STONE);at(palette,y,ROOT.offset(0,2,0),c.source());
                        if(c.stone()>0){at(palette,y,c.tip().offset(0,-c.stone(),0),STONE);at(palette,y,c.tip().offset(0,-c.stone()-1,0),EMPTY);}
                    }
                    doc=doc.withSection(ChunkSectionNbt.create(y).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),palette));
                }
                var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));doc=doc.withTag(new CompoundTag(f));write(doc);
            }
            var decoded=SavedChunkFeed.decodeStock(doc,BOUNDS);return Optional.of(new FreshStockLighting.Full(decoded.packet(),TICKS.read(p,doc.tag()),doc));
        }
        public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean ok)throws IOException{check(ok.get()&&Arrays.equals(read(p).orElseThrow().bytes(),before.bytes()),"physical CAS");write(after);}
        public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos p,FreshStockLighting.Generated g,AtomicBoolean ok){throw new AssertionError();}
    }
    private static final class Immediate extends AbstractExecutorService{
        public void execute(Runnable job){job.run();}public void shutdown(){}public List<Runnable> shutdownNow(){return List.of();}
        public boolean isShutdown(){return false;}public boolean isTerminated(){return false;}public boolean awaitTermination(long t,TimeUnit u){return true;}
    }
}
