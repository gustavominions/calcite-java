package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.game.MovementShapeCatalog;
import calcite.game.ScheduledBlockTicks;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.random.RandomGenerator;

/** Real production weather-selected cactus/cane/bamboo selected source at a
 * held FULL seam and actual vertical ceiling. Native projection supplies independently
 * selected seed/cell, read cursor, rank33 receipts and growth decisions. */
public final class StockColumnPlantHeldTest {
    static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    static final ChunkPos CENTER=new ChunkPos(0,0);
    static final int AIR=s("air"),SAND=s("sand"),DIRT=s("dirt"),ICE=s("frosted_ice"),STONE=s("stone");
    static int s(String key){return BlockStateSyntax.parse(R,key,false).state();}
    static int bamboo(int age,String leaves,int stage){return s("bamboo[age="+age+",leaves="+leaves+",stage="+stage+"]");}
    static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    record Row(int kind,int scene,long seed,int y,int age,int height,boolean blocked,boolean want,
               boolean head,boolean flower,int hidden,boolean lower,int top,long phase,long cursor,String slots,String pending){
        static Row read(String line){
            String[] a=line.split("\t",-1);
            return new Row(Integer.parseInt(a[0]),Integer.parseInt(a[1]),Long.parseLong(a[2]),Integer.parseInt(a[3]),
                    Integer.parseInt(a[4]),Integer.parseInt(a[5]),Boolean.parseBoolean(a[6]),Boolean.parseBoolean(a[7]),
                    Boolean.parseBoolean(a[8]),Boolean.parseBoolean(a[9]),Integer.parseInt(a[10]),Boolean.parseBoolean(a[11]),
                    Integer.parseInt(a[12]),Long.parseLong(a[13]),Long.parseLong(a[14]),a[15],a[16]);
        }
        BlockPos at(){return new BlockPos(15,y,15);}
        int crop(int age){return s((kind==0?"cactus":"sugar_cane")+"[age="+age+"]");}
        int before(){return kind<2?crop(age):kind==2?bamboo(1,"large",0):s("bamboo_sapling");}
        Map<BlockPos,Integer> fixture(){
            var cells=new LinkedHashMap<BlockPos,Integer>();var p=at();
            for(int i=0;i<height;i++)cells.put(p.offset(0,-i,0),i==0?before():kind<2?crop(0):bamboo(1,"large",0));
            cells.put(p.offset(0,-height,0),kind<2?SAND:DIRT);
            if(kind==1)cells.put(p.offset(-1,-height,0),ICE);
            if(y<15)cells.put(p.offset(0,1,0),AIR);
            if(y<14)cells.put(p.offset(0,2,0),AIR);
            if(blocked)cells.put(p.offset(1,1,0),STONE);
            return cells;
        }
        List<Write> writes(){
            var result=new ArrayList<Write>();var p=at();
            if(kind<2){
                // Native attempts above y=15 return false; actual physical
                // writer must not produce an upper cell there.
                if(y<15&&head)result.add(new Write(p.offset(0,1,0),crop(0),3,phase));
                if(y<15&&flower)result.add(new Write(p.offset(0,1,0),s("cactus_flower"),3,phase));
                if(hidden>=0)result.add(new Write(p,crop(hidden),260,phase));
            }else if(kind==2){
                if(lower){
                    result.add(new Write(p.offset(0,-1,0),bamboo(1,"small",0),3,phase));
                    result.add(new Write(p.offset(0,-2,0),bamboo(1,"none",0),3,phase));
                }
                if(y<15&&top>=0)result.add(new Write(p.offset(0,1,0),bamboo(1,height>=3?"large":"small",top),3,cursor));
            }else if(y<15&&top>=0){
                result.add(new Write(p.offset(0,1,0),bamboo(0,"small",0),3,cursor));
                result.add(new Write(p,LiveBambooGrowth.DEFAULT,2,cursor));
            }
            return result;
        }
        Map<BlockPos,Integer> expected(){
            var cells=fixture();for(var w:writes())cells.put(w.pos(),w.state());return cells;
        }
    }
    record Write(BlockPos pos,int state,int flags,long cursor){}
    private static String slots(TicketedStockLevel level){
        return String.join(",",level.residentReadStatusSlots().stream().map(v->v.key()+":"+v.status()).toList());
    }
    private static String pending(TicketedStockLevel level){
        return String.join(",",level.pendingResidentReadRows().stream().map(v->v.key()+"@"+v.level()).toList());
    }
    public static void main(String[] args)throws Exception{
        List<String> lines;
        try(var in=Objects.requireNonNull(StockColumnPlantHeldTest.class.getResourceAsStream("stock-column-plant-held-source.tsv"))){
            lines=new String(in.readAllBytes(),StandardCharsets.US_ASCII).lines().toList();
        }
        Path root=Files.createTempDirectory("stock-column-plant-held");
        int count=0,changed=0,writes=0,hidden=0,flowers=0,heads=0,lower=0,ceilingHidden=0,ceilingLower=0,issued=0,cold=0,quiet=0,guarded=0;
        try{
            var cases=new ArrayList<String>(lines);
            cases.add(lines.get(3)); // normal cactus head, actual in-height editor control
            for(String line:cases){
                boolean guard=count==lines.size();
                var row=Row.read(line);var dir=Files.createDirectory(root.resolve(guard?"editor-refusal":"row-"+count));
                var storage=new Columns(dir,row,guard);
                var worldRef=new LivePlayWorld[1];var tickRef=new LiveRandomBlockTicks[1];var blocksRef=new LiveBlockUpdates[1];
                var trace=new ArrayList<Write>();var selected=new ArrayList<BlockPos>();
                var random=new StockLevelRandom(row.seed());
                try(var level=new TicketedStockLevel(2,1,storage,p->{throw new AssertionError("generation");},
                        new Immediate(),true,TICKS,()->0L,storage.bounds);
                    var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),
                        SavedWorldClocks.load(Optional.empty()),new TicketedStockSimulation.Hooks(){
                            public void block(ScheduledBlockTicks.Owned t){throw new AssertionError("unexpected scheduled block");}
                            public void fluid(ScheduledBlockTicks.Owned t){throw new AssertionError("unexpected fluid");}
                            public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long time)throws IOException{
                                worldRef[0].saveTicks(p,q,time,TICKS);
                            }
                            public void beginTick()throws IOException{worldRef[0].flush();}
                            public void precipitate(int x,int z,RandomGenerator source){throw new AssertionError("native no precipitation");}
                            public void randomTick(BlockPos pos,RandomGenerator source){
                                check(source==random,"actual same selected level random");
                                selected.add(pos);tickRef[0].tick(pos,source);
                            }
                        })){
                    var tickets=new ArrayList<TicketSavedData.Restored>();
                    for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)
                        tickets.add(new TicketSavedData.Restored(new ChunkPos(x,z),new Ticket(Type.PREGEN,33)));
                    tickets.add(new TicketSavedData.Restored(CENTER,new Ticket(Type.ENDER_PEARL,32)));
                    level.restoreTickets(tickets);
                    for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);
                    level.promoteWaitingBodies();level.settleBetweenTicks();
                    var world=new LivePlayWorld(level,true,e->{
                        if(e.block()==null)return;
                        var p=calcite.world.BlockPos.unpack(e.block().packedPosition());
                        trace.add(new Write(new BlockPos(p.x(),p.y(),p.z()),e.block().stateId(),worldRef[0].updateFlags(),random.snapshot().seed()));
                        blocksRef[0].changed(e,worldRef[0].updateFlags());
                    });worldRef[0]=world;world.bind(sim);
                    var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),
                            StockFluidFacts.open(Path.of(System.getenv("CALCITE_TEST_FEATURE_FACTS"))),new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int s){throw new AssertionError("unexpected drop");}
                        public void event(BlockPos p,int id,int data){throw new AssertionError("unexpected event");}
                        public void sound(BlockPos p,String id){throw new AssertionError("unexpected sound");}
                        public void blockChanged(BlockPos p){}
                    },random,1,2,false,false,false);
                    blocksRef[0]=new LiveBlockUpdates(world,key->R.blockStates().decode(new StringTag(key)),fluids,512);
                    var live=new LiveRandomBlockTicks(level,world,fluids,true);tickRef[0]=live;
                    live.stockFarmlandRain((p,plan)->false); // the actual production stock-owner binding
                    sim.bindRandomTicks(()->1,random);sim.tickAt(false,1,0);trace.clear();
                    check(sim.tickingNow().equals(Set.of(new BlockPos.ChunkPos(0,0))),"only already owned center ticks "+sim.tickingNow());
                    for(var p:List.of(CENTER,new ChunkPos(0,1),new ChunkPos(1,0),new ChunkPos(1,1)))
                        check(level.fullResidencyOrder(p)>0,"already held seam "+p);
                    int loads=storage.loads;
                    level.clearResidentReadSlots();check(level.pendingResidentReadRows().isEmpty(),"empty preexisting read cut");
                    check(world.state(row.at()).orElseThrow()==row.before(),"native selected input");
                    if(row.kind()>=2)check(Math.max(level.light(row.at().offset(0,1,0),true),level.light(row.at().offset(0,1,0),false))>=9,
                            "actual bright above including known top "+row);
                    if(guard){
                        var upper=row.at().offset(0,1,0);
                        check(world.state(upper).orElse(-1)==AIR&&level.editable(CENTER).orElseThrow().entityPositions().contains(
                                new calcite.world.BlockPos(upper.x(),upper.y(),upper.z())),"physical in-height orphan row blocks existing editor");
                    }
                    sim.tickAt(true,2,0);
                    check(selected.equals(List.of(row.at())),"actual selected production weather cell "+row+" "+selected);
                    check(random.snapshot().seed()==row.cursor(),"actual native level RNG "+row+" "+random.snapshot());
                    check(slots(level).equals(row.slots())&&pending(level).equals(row.pending()),
                            "native source FULL order "+row+" got "+slots(level)+" "+pending(level));
                    if(row.slots().isEmpty())quiet++;
                    var expected=guard?row.fixture():row.expected();
                    for(var entry:expected.entrySet())check(world.state(entry.getKey()).orElseThrow()==entry.getValue(),"actual growth at "+entry+" "+row);
                    check(trace.equals(guard?List.of():row.writes()),"actual source write flags/order/draw cut "+row+" "+trace);
                    if(row.y()==15)check(world.state(row.at().offset(0,1,0)).isEmpty(),"actual dimension ceiling no upper block");
                    var req=level.pendingResidentReadRows();level.settleBetweenTicks();
                    for(var read:req){check(level.hasReadTicket(ChunkPos.unpack(read.key()),read.level()),"actual UNKNOWN receipt");if(!guard)issued++;}
                    level.ageTickets(true);level.ageTickets(true);
                    for(var read:req)check(!level.hasReadTicket(ChunkPos.unpack(read.key()),read.level()),"UNKNOWN expiry");
                    check(storage.loads==loads,"no arbitrary terrain acquisition");
                    sim.checkpoint(2);
                }
                var expected=guard?row.fixture():row.expected();
                var images=new HashMap<ChunkPos,RuntimePalette>();
                for(var e:expected.entrySet()){
                    var p=e.getKey();var c=new ChunkPos(p.x()>>4,p.z()>>4);
                    var image=images.get(c);
                    if(image==null){image=storage.read(c).orElseThrow().section(0).orElseThrow()
                            .palette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates()).orElseThrow();images.put(c,image);}
                    check(image.get(p.x()&15,p.y(),p.z()&15)==e.getValue(),"physical cold seam "+p+" "+row);if(!guard)cold++;
                }
                if(guard){
                    check(storage.read(CENTER).orElseThrow().stockBlockEntityAt(row.at().offset(0,1,0)).isPresent(),
                            "physical editor refusal retains preexisting row");
                    guarded++;StockInsideReadOrderTest.cleanup(dir);continue;
                }
                count++;if(!trace.isEmpty())changed++;writes+=trace.size();
                for(var w:trace){
                    if(w.flags()==260){hidden++;if(row.y()==15)ceilingHidden++;}
                    else if(w.state()==s("cactus_flower"))flowers++;
                    else if(w.pos().y()>row.y())heads++;
                    else if(w.pos().y()<row.y()){lower++;if(row.y()==15)ceilingLower++;}
                }
                StockInsideReadOrderTest.cleanup(dir);
            }
        }finally{StockInsideReadOrderTest.cleanup(root);}
        check(count==25&&hidden==12&&ceilingHidden==6&&ceilingLower==4&&flowers==2&&heads==6&&lower==8&&quiet==3&&guarded==1&&issued==27,
                "source coverage "+count+"/"+changed+"/"+hidden+"/"+ceilingHidden+"/"+ceilingLower+"/"+flowers+"/"+heads+"/"+lower+"/"+quiet+"/"+issued);
        System.out.println(count+" actual weather-selected column turns, "+changed+" changed, "+writes+" ordered physical writes, "+hidden+
                " hidden ages incl "+ceilingHidden+" at ceiling, "+flowers+" flowers, "+heads+" new heads, "+lower+
                " lower leaf edits incl "+ceilingLower+" at ceiling, "+issued+" exact rank33 UNKNOWN receipts, "+cold+" cold cells, "+guarded+" actual in-height editor refusal");
    }
    private static final class Columns implements TicketedStockChunks.Storage{
        final Path dir;final Row row;final SavedChunkFeed.Dimension bounds=new SavedChunkFeed.Dimension(0,1,true);
        int loads;final boolean guard;
        Columns(Path dir,Row row,boolean guard){this.dir=dir;this.row=row;this.guard=guard;}
        Optional<ChunkNbtDocument> read(ChunkPos p)throws IOException{
            try(var f=AnvilRegionFile.openReadOnly(dir,p.regionX(),p.regionZ())){return ChunkNbtDocument.readFrom(f,p);}
            catch(NoSuchFileException missing){return Optional.empty();}
        }
        void write(ChunkNbtDocument doc)throws IOException{
            var p=doc.position();try(var f=AnvilRegionFile.open(dir,p.regionX(),p.regionZ(),true)){doc.writeTo(f,AnvilCompression.DEFLATE,1);}
        }
        public Optional<FreshStockLighting.Full> load(ChunkPos p)throws IOException{
            loads++;var doc=read(p).orElse(null);
            if(doc==null){
                var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),AIR);
                for(var entry:row.fixture().entrySet()){
                    var at=entry.getKey();
                    if(at.x()>>4==p.x()&&at.z()>>4==p.z())palette.set(at.x()&15,at.y(),at.z()&15,entry.getValue());
                }
                doc=ChunkNbtDocument.createFull(p,0).withSection(ChunkSectionNbt.create(0)
                        .withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),palette)
                        .withLight(true,new NibbleLayer(15)).withLight(false,new NibbleLayer(0)));
                var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));
                // The pre-existing editor rejects this orphan row on AIR.
                // The source regression proves it is NOT mistaken for a
                // known vertical miss; no change to either stored cell.
                if(guard&&p.equals(CENTER))f.put("block_entities",new ListTag(10,List.of(new CompoundTag(Map.of(
                        "id",new StringTag("minecraft:chest"),"x",new IntTag(15),"y",new IntTag(row.y()+1),"z",new IntTag(15),
                        "Items",new ListTag(10,List.of()))))));
                doc=doc.withTag(new CompoundTag(f));write(doc);
            }
            var decoded=SavedChunkFeed.decodeStock(doc,bounds);
            return Optional.of(new FreshStockLighting.Full(decoded.packet(),TICKS.read(p,doc.tag()),doc));
        }
        public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean ok)throws IOException{
            check(ok.get()&&Arrays.equals(read(p).orElseThrow().bytes(),before.bytes()),"physical source changed before save");write(after);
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
