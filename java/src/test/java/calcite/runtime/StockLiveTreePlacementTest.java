package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.game.MovementShapeCatalog;
import calcite.game.ScheduledBlockTicks;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.random.RandomGenerator;

/** Actual stock mature sapling selected tick, physical palette writes,
 * deferred leaf schedules, rollback and untouched unsupported source. */
public final class StockLiveTreePlacementTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final BlockPos AT=new BlockPos(8,5,8);
    private static final int AIR=s("air"),DIRT=s("dirt"),GRASS=s("grass_block"),STONE=s("stone");
    private static final String[] NAMES={"oak_sapling","birch_sapling","spruce_sapling","jungle_sapling","acacia_sapling","cherry_sapling","dark_oak_sapling","pale_oak_sapling","poplar_sapling","spruce_sapling"};
    private static final int SHELF=R.blockTypeId("minecraft:shelf_mushroom"),PODZOL=s("podzol[snowy=false]");
    private record Write(BlockPos pos,int state,int flags){}
    private record Row(int kind,int seed,int scene,String feature,boolean success,long random,List<Write> writes,List<String> ticks){}
    private static int s(String n){return BlockStateSyntax.parse(R,n,false).state();}
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static List<Row> rows(String fixture)throws Exception{
        var out=new ArrayList<Row>();Row row=null;
        try(var input=fixture!=null?Files.newBufferedReader(Path.of(fixture)):new BufferedReader(new InputStreamReader(new java.util.zip.GZIPInputStream(
                Objects.requireNonNull(StockLiveTreePlacementTest.class.getResourceAsStream("/calcite/world/stock-live-tree-native.tsv.gz"))),java.nio.charset.StandardCharsets.UTF_8))){
            for(String line;(line=input.readLine())!=null;){String[] f=line.split("\t");
                switch(f[0]){
                    case "S"->{row=new Row(Integer.parseInt(f[1]),Integer.parseInt(f[2]),Integer.parseInt(f[3]),f[4],f[5].equals("1"),Long.parseLong(f[6]),new ArrayList<>(),new ArrayList<>());out.add(row);}
                    case "W"->row.writes.add(new Write(new BlockPos(Integer.parseInt(f[1]),Integer.parseInt(f[2]),Integer.parseInt(f[3])),Integer.parseInt(f[4]),Integer.parseInt(f[5])));
                    case "E"->{}
                    case "T"->row.ticks.add(String.join("\t",Arrays.copyOfRange(f,1,f.length)));
                    default->throw new AssertionError(line);
                }
            }
        }
        return out;
    }
    private static boolean giant(Row row){return row.kind==9;}
    private static BlockPos root(Row row){return giant(row)?new BlockPos(row.scene==3?15:8,8,row.scene==3?15:8):AT;}
    private static List<BlockPos> sources(Row row){
        int width=row.kind>=6&&row.kind!=8?2:1;var result=new ArrayList<BlockPos>();
        for(int z=0;z<width;z++)for(int x=0;x<width;x++)result.add(root(row).offset(x,0,z));return result;
    }
    private static int sapling(Row r,BlockPos p){return s(NAMES[r.kind]+"[stage="+(p.equals(root(r))?1:0)+"]");}
    private static int prior(Row r,BlockPos p){
        return sources(r).contains(p)?sapling(r,p):
                p.y()==StockLiveTreeTestTerrain.groundY(root(r).y(),giant(r),r.scene,p.x(),p.z())?
                        StockLiveTreeTestTerrain.ground(giant(r),r.scene,p.x(),p.z()):r.scene==1&&p.equals(root(r).offset(0,1,0))?STONE:AIR;
    }
    public static void main(String[] args)throws Exception{
        var facts=Path.of(args[0]);var nativeRows=rows(args.length>1?args[1]:null);var root=Files.createTempDirectory("mature-stock-tree");
        var unique=new LinkedHashMap<String,Row>();
        for(var row:nativeRows)unique.putIfAbsent(row.feature+":"+row.scene+":"+
                row.writes.stream().anyMatch(w->R.blockType(w.state)==SHELF),row);
        int changes=0,ticks=0,trees=0,refused=0,shelves=0,podzols=0;var shelfTrees=new HashSet<String>();var giantTrees=new HashSet<String>();
        try{
            int run=0;
            for(var r:unique.values()){
                var disk=new Columns(Files.createDirectory(root.resolve(""+run++)),r);var at=root(r);
                var trace=new ArrayList<Write>();var ref=new LivePlayWorld[1];var blockRef=new LiveBlockUpdates[1];
                var finalStates=new LinkedHashMap<BlockPos,Integer>();var expected=new ArrayList<Write>();
                for(var source:sources(r)){expected.add(new Write(source,AIR,818));finalStates.put(source,AIR);}
                for(var w:r.writes){int old=finalStates.getOrDefault(w.pos,prior(r,w.pos));if(old!=w.state){expected.add(w);finalStates.put(w.pos,w.state);}}
                if(!r.success)for(var source:sources(r)){int old=sapling(r,source);expected.add(new Write(source,old,260));finalStates.put(source,old);}
                try(var level=new TicketedStockLevel(2,1,disk,p->{throw new AssertionError("generation");},new Immediate(),true,TICKS,()->0L,disk.bounds);
                    var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),new TicketedStockSimulation.Hooks(){
                        public void block(ScheduledBlockTicks.Owned t){}
                        public void fluid(ScheduledBlockTicks.Owned t){}
                        public void save(BlockPos.ChunkPos at,SavedChunkTicks.Queues q,long time)throws IOException{ref[0].saveTicks(at,q,time,TICKS);}
                    })){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(CENTER,new Ticket(Type.FORCED,31))));
                    for(var p:level.fullDemand()){level.startWork(p,true);level.startWork(p,false);}
                    level.promoteWaitingBodies();level.settleBetweenTicks();
                    var world=new LivePlayWorld(level,true,e->{
                        var p=calcite.world.BlockPos.unpack(e.block().packedPosition());
                        trace.add(new Write(new BlockPos(p.x(),p.y(),p.z()),e.block().stateId(),ref[0].updateFlags()));
                        blockRef[0].changed(e,ref[0].updateFlags());
                    });ref[0]=world;world.bind(sim);
                    var random=new StockLevelRandom(r.seed);
                    var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),StockFluidFacts.open(facts),new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError("unexpected drop");}
                        public void event(BlockPos p,int id,int data){throw new AssertionError("unexpected event");}
                        public void sound(BlockPos p,String id){throw new AssertionError("unexpected sound");}
                        public void blockChanged(BlockPos p){}
                    },random,1,2,false,false,false);
                    var blocks=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),fluids,512);blockRef[0]=blocks;
                    var live=new LiveRandomBlockTicks(level,world,fluids,true);live.bindStockSaplingGrowth();
                    live.bindStockMatureSaplings(new LiveMatureSapling(world,blocks,StockLiveTreePlan.open(facts)));
                    sim.bindRandomTicks(()->0,random);sim.tickAt(false,0,0);trace.clear();
                    var selected=sources(r).getLast(); // exercise SE entry of mega footprint
                    if(r.kind<6||r.kind==8)selected=at;
                    else {
                        world.replace(at,s(NAMES[r.kind]+"[stage=0]"),2);
                        int mature=s(NAMES[r.kind]+"[stage=1]");world.replace(selected,mature,2);trace.clear();
                        // Source stage at the clicked SE differs from the native
                        // fixture's abstract mature source, but all four stages
                        // are restored as physically observed if feature fails.
                        if(!r.success){for(var p:sources(r)){int i=expected.size()-sources(r).size()+sources(r).indexOf(p);int state=p.equals(selected)?mature:s(NAMES[r.kind]+"[stage=0]");expected.set(i,new Write(p,state,260));finalStates.put(p,state);}}
                    }
                    if(r.success){
                        // A real unsupported cell inside the full sterile
                        // notice window refuses the entire positive plan.
                        var bad=at.offset(6,1,6);var glass=s("glass");
                        world.replace(bad,glass,2);trace.clear();var untouched=random.snapshot();
                        live.tick(selected,random);eq(untouched,random.snapshot());eq(List.of(),trace);
                        eq(glass,world.state(bad).orElseThrow());eq(s(NAMES[r.kind]+"[stage=1]"),world.state(selected).orElseThrow());
                        world.replace(bad,AIR,2);trace.clear();refused++;
                    }
                    live.tick(selected,random);eq(r.random,random.snapshot().seed());
                    if(!expected.equals(trace)){int mismatch=0;while(mismatch<expected.size()&&mismatch<trace.size()&&expected.get(mismatch).equals(trace.get(mismatch)))mismatch++;
                        throw new AssertionError(r.feature+" scene "+r.scene+" @"+mismatch+" expected "+(mismatch<expected.size()?expected.get(mismatch):"END")+" got "+(mismatch<trace.size()?trace.get(mismatch):"END"));}
                    for(var state:finalStates.entrySet())eq(state.getValue(),world.state(state.getKey()).orElseThrow());
                    sim.checkpoint(0);
                }
                var actualTicks=new ArrayList<String>();var byColumn=new HashMap<ChunkPos,List<String>>();
                for(var state:finalStates.entrySet()){
                    var p=state.getKey();var c=new ChunkPos(p.x()>>4,p.z()>>4);var doc=disk.read(c).orElseThrow();
                    var palette=doc.section(p.y()>>4).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates()).orElseThrow();
                    eq(state.getValue(),palette.get(p.x()&15,p.y()&15,p.z()&15));
                }
                for(int dz=-1;dz<=1;dz++)for(int dx=-1;dx<=1;dx++){
                    var c=new ChunkPos(dx,dz);var doc=disk.read(c).orElseThrow();
                    var scheduled=TICKS.read(c,doc.tag()).blocks();var perColumn=new ArrayList<String>();
                    for(var t:scheduled){var p=t.position();var raw=R.blockType(t.kind())+"\t"+p.x()+"\t"+p.y()+"\t"+p.z()+"\t"+t.delay()+"\t"+t.priority();perColumn.add(raw);actualTicks.add(raw);}
                    byColumn.put(c,perColumn);
                }
                var expectedTicks=new HashMap<ChunkPos,List<String>>();
                for(String tick:r.ticks){String[] f=tick.split("\t");var c=new ChunkPos(Integer.parseInt(f[1])>>4,Integer.parseInt(f[3])>>4);expectedTicks.computeIfAbsent(c,ignored->new ArrayList<>()).add(tick);}
                for(var col:byColumn.entrySet())eq(expectedTicks.getOrDefault(col.getKey(),List.of()),col.getValue());
                changes+=expected.size();ticks+=actualTicks.size();if(r.success)trees++;
                for(var w:expected){
                    if(R.blockType(w.state)==SHELF){shelves++;shelfTrees.add(r.feature);}
                    if(w.state==PODZOL){podzols++;giantTrees.add(r.feature);}
                }
            }
            if(nativeRows.stream().anyMatch(r->r.kind==8))eq(Set.of("minecraft:red_poplar","minecraft:orange_poplar","minecraft:yellow_poplar"),shelfTrees);
            if(nativeRows.stream().anyMatch(r->r.kind==9))eq(Set.of("minecraft:mega_spruce","minecraft:mega_pine"),giantTrees);
            System.out.println(unique.size()+" physical mature random-tick scenes, "+trees+" trees, "+changes+" ordered physical writes, "+ticks+" exact native cold leaf ticks, "+refused+" untouched sterile-window refusals, "+shelves+" cold attached shelves, "+podzols+" cold podzol changes, rollback and SE mega roots");
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
    private static final class Columns implements TicketedStockChunks.Storage{
        final Path dir;final boolean sky;final SavedChunkFeed.Dimension bounds;final Row row;
        Columns(Path dir,Row row){this.dir=dir;this.sky=true;this.row=row;bounds=new SavedChunkFeed.Dimension(0,giant(row)?4:2,true);}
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
                for(int section=0;section<(giant(row)?4:2);section++){
                    var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),AIR);
                    for(int x=0;x<16;x++)for(int z=0;z<16;z++){
                        int wx=(p.x()<<4)+x,wz=(p.z()<<4)+z,gy=StockLiveTreeTestTerrain.groundY(root(row).y(),giant(row),row.scene,wx,wz);
                        if(gy>>4==section)palette.set(x,gy&15,z,StockLiveTreeTestTerrain.ground(giant(row),row.scene,wx,wz));
                    }
                    for(var source:sources(row))if(source.y()>>4==section&&p.equals(new ChunkPos(source.x()>>4,source.z()>>4)))
                        palette.set(source.x()&15,source.y()&15,source.z()&15,sapling(row,source));
                    if(p.equals(CENTER)){
                        int top=root(row).y()+1;if(row.scene==1&&top>>4==section)palette.set(8,top&15,8,STONE);
                    }
                    doc=doc.withSection(ChunkSectionNbt.create(section).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),palette).withLight(true,new NibbleLayer(15)));
                }
                var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));
                doc=doc.withTag(new CompoundTag(f));write(doc);
            }
            var decoded=SavedChunkFeed.decodeStock(doc,bounds);
            return Optional.of(new FreshStockLighting.Full(decoded.packet(),TICKS.read(p,doc.tag()),doc));
        }
        public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean ok)throws IOException{
            check(ok.get()&&Arrays.equals(read(p).orElseThrow().bytes(),before.bytes()),"physical compare and save");
            write(after);
        }
        public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos p,FreshStockLighting.Generated g,AtomicBoolean ok){throw new AssertionError("generation");}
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
