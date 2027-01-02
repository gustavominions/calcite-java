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

/** Real production weather-selected crop/stem/pitcher source at a
 * four-column FULL seam. Native source projection supplies independently
 * selected seed/cell, read cursor, rank33 receipts and growth decisions. */
public final class StockCropHeldOwnerTest {
    static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    static final ChunkPos CENTER=new ChunkPos(0,0);
    static final int AIR=s("air"),DRY=s("farmland[moisture=0]"),WET=s("farmland[moisture=7]");
    static final String[] NAMES={"wheat","carrots","potatoes","beetroots","torchflower_crop","pumpkin_stem","melon_stem","pitcher_crop"};
    static final int[][] SIDES={{-1,0},{1,0},{0,-1},{0,1},{-1,-1},{1,-1},{1,1},{-1,1}};
    static int s(String key){return BlockStateSyntax.parse(R,key,false).state();}
    static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    record Row(int kind,int scene,long seed,int y,int age,int mask,int soil,boolean bright,
               boolean changed,int dir,long cursor,String slots,String pending){
        static Row read(String line){
            String[] a=line.split("\t",-1);
            return new Row(Integer.parseInt(a[0]),Integer.parseInt(a[1]),Long.parseLong(a[2]),Integer.parseInt(a[3]),
                    Integer.parseInt(a[4]),Integer.parseInt(a[5]),Integer.parseInt(a[6]),Boolean.parseBoolean(a[7]),
                    Boolean.parseBoolean(a[8]),Integer.parseInt(a[9]),Long.parseLong(a[10]),a[11],a[12]);
        }
        boolean stem(){return kind==5||kind==6;}
        boolean pitcher(){return kind==7;}
        BlockPos at(){return new BlockPos(15,y,15);}
        int plant(int age){return pitcher()?s("pitcher_crop[age="+age+",half=lower]"):
                kind==4&&age==2?s("torchflower"):s(NAMES[kind]+"[age="+age+"]");}
        Map<BlockPos,Integer> fixture(){
            var cells=new LinkedHashMap<BlockPos,Integer>();
            var p=at();
            for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++){
                int bit=-1;for(int i=0;i<SIDES.length;i++)if(SIDES[i][0]==x&&SIDES[i][1]==z)bit=i;
                cells.put(p.offset(x,-1,z),soil==0||x==0&&z==0?WET:DRY);
                cells.put(p.offset(x,0,z),x==0&&z==0?plant(age):bit>=0&&(mask&(1<<bit))!=0?plant(1):AIR);
            }
            cells.put(p.offset(0,1,0),pitcher()&&age>=3?s("pitcher_crop[age="+age+",half=upper]"):AIR);
            return cells;
        }
        Map<BlockPos,Integer> expected(){
            var cells=fixture();if(!changed)return cells;var p=at();
            if(dir>=0){
                var target=p.offset(dir==1?1:0,0,dir==2?1:0);String fruit=kind==5?"pumpkin":"melon";
                cells.put(target,s(fruit));cells.put(p,s("attached_"+fruit+"_stem[facing="+(dir==1?"east":"south")+"]"));
            }else{
                cells.put(p,plant(age+1));
                if(pitcher()&&age+1>=3)cells.put(p.offset(0,1,0),s("pitcher_crop[age="+(age+1)+",half=upper]"));
            }
            return cells;
        }
        List<Write> writes(){
            var p=at();var next=expected();if(!changed)return List.of();
            if(dir>=0){
                var target=p.offset(dir==1?1:0,0,dir==2?1:0);
                return List.of(new Write(target,next.get(target),3),new Write(p,next.get(p),3));
            }
            var lower=new Write(p,next.get(p),2);
            return pitcher()&&age+1>=3?List.of(lower,new Write(p.offset(0,1,0),next.get(p.offset(0,1,0)),3)):List.of(lower);
        }
    }
    record Write(BlockPos pos,int state,int flags){}
    private static String slots(TicketedStockLevel level){
        return String.join(",",level.residentReadStatusSlots().stream().map(v->v.key()+":"+v.status()).toList());
    }
    private static String pending(TicketedStockLevel level){
        return String.join(",",level.pendingResidentReadRows().stream().map(v->v.key()+"@"+v.level()).toList());
    }
    public static void main(String[] args)throws Exception{
        List<String> lines;
        try(var in=Objects.requireNonNull(StockCropHeldOwnerTest.class.getResourceAsStream("stock-crop-held-owner-source.tsv"))){
            lines=new String(in.readAllBytes(),StandardCharsets.US_ASCII).lines().toList();
        }
        Path root=Files.createTempDirectory("stock-crop-held-owner");
        int count=0,changed=0,writes=0,fruit=0,pitcher=0,issued=0,cold=0,quiet=0;
        try{
            for(String line:lines){
                var row=Row.read(line);var dir=Files.createDirectory(root.resolve("row-"+count));
                var storage=new Columns(dir,row);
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
                        trace.add(new Write(new BlockPos(p.x(),p.y(),p.z()),e.block().stateId(),worldRef[0].updateFlags()));
                        blocksRef[0].changed(e,worldRef[0].updateFlags());
                    });worldRef[0]=world;world.bind(sim);
                    var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),new LiveFluidWorld.Effects(){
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
                    check(world.state(row.at()).orElseThrow()==row.plant(row.age()),"native selected input");
                    check(Math.max(level.light(row.at(),true),level.light(row.at(),false))==(row.bright()?15:7),"actual saved light");
                    sim.tickAt(true,2,0);
                    check(selected.equals(List.of(row.at())),"actual selected production weather cell "+row+" "+selected);
                    check(random.snapshot().seed()==row.cursor(),"actual native level RNG "+row+" "+random.snapshot());
                    check(slots(level).equals(row.slots())&&pending(level).equals(row.pending()),
                            "native source FULL order "+row+" got "+slots(level)+" "+pending(level));
                    if(row.slots().isEmpty())quiet++;
                    var expected=row.expected();
                    for(var entry:expected.entrySet())check(world.state(entry.getKey()).orElseThrow()==entry.getValue(),"actual growth at "+entry+" "+row);
                    if(row.stem()){
                        check(trace.stream().map(w->List.of(w.pos,w.state)).toList().equals(row.writes().stream().map(w->List.of(w.pos,w.state)).toList()),
                                "actual stem nested final write order "+row+" "+trace);
                    }else check(trace.equals(row.writes()),"actual source write flags/order "+row+" "+trace);
                    var req=level.pendingResidentReadRows();level.settleBetweenTicks();
                    for(var read:req){check(level.hasReadTicket(ChunkPos.unpack(read.key()),read.level()),"actual UNKNOWN receipt");issued++;}
                    level.ageTickets(true);level.ageTickets(true);
                    for(var read:req)check(!level.hasReadTicket(ChunkPos.unpack(read.key()),read.level()),"UNKNOWN expiry");
                    check(storage.loads==loads,"no arbitrary terrain acquisition");
                    sim.checkpoint(2);
                }
                var expected=row.expected();
                var images=new HashMap<ChunkPos,RuntimePalette>();
                for(var e:expected.entrySet()){
                    var p=e.getKey();var c=new ChunkPos(p.x()>>4,p.z()>>4);
                    var image=images.get(c);
                    if(image==null){image=storage.read(c).orElseThrow().section(0).orElseThrow()
                            .palette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates()).orElseThrow();images.put(c,image);}
                    check(image.get(p.x()&15,p.y(),p.z()&15)==e.getValue(),"physical cold seam "+p+" "+row);cold++;
                }
                count++;if(row.changed())changed++;writes+=trace.size();if(row.dir()>=0)fruit++;
                if(row.pitcher()&&row.changed()&&row.age()>=2)pitcher++;
                StockInsideReadOrderTest.cleanup(dir);
            }
            // Actual missing FULL neighbor is not promoted/acquired by
            // this candidate. The legacy scalar route remains separate.
            var refusal=Row.read(lines.getFirst());
            var dir=Files.createDirectory(root.resolve("unheld-control"));
            var storage=new Columns(dir,refusal);
            try(var level=new TicketedStockLevel(2,1,storage,p->{throw new AssertionError("generation");},
                    new Immediate(),true,TICKS,()->0L,storage.bounds)){
                var tickets=new ArrayList<TicketSavedData.Restored>();
                for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)
                    tickets.add(new TicketSavedData.Restored(new ChunkPos(x,z),new Ticket(Type.PREGEN,33)));
                tickets.add(new TicketSavedData.Restored(CENTER,new Ticket(Type.ENDER_PEARL,32)));
                level.restoreTickets(tickets);
                var missing=new ChunkPos(1,1);
                for(var p:level.fullDemand())if(!p.equals(missing))TicketedStockReadinessTest.install(level,p);
                level.promoteWaitingBodies();level.settleBetweenTicks();
                var world=new LivePlayWorld(level,true,e->{throw new AssertionError("unproved candidate edit");});
                var random=new StockLevelRandom(refusal.seed());
                check(random.nextInt(48)!=0,"same native selected prefix");
                check(level.fullResidencyOrder(CENTER)>0&&world.state(refusal.at()).orElse(-1)==refusal.plant(refusal.age())
                        &&level.fullResidencyOrder(missing)==0&&world.state(refusal.at().offset(1,-1,1)).isEmpty(),
                        "actual held center with missing southeast");
                var before=random.snapshot();int loads=storage.loads;level.clearResidentReadSlots();
                check(!LiveStockCropTicks.tick(refusal.plant(refusal.age()),refusal.at(),level,world,true,random)
                        &&random.snapshot().equals(before)&&slots(level).isEmpty()&&pending(level).isEmpty()
                        &&storage.loads==loads&&level.fullResidencyOrder(missing)==0,
                        "missing holder candidate must not change RNG, cache, or acquire terrain");
            }
            StockInsideReadOrderTest.cleanup(dir);
        }finally{StockInsideReadOrderTest.cleanup(root);}
        check(count==32&&changed==16&&fruit==4&&pitcher==2&&quiet==7&&issued==100,
                "source coverage "+count+"/"+changed+"/"+fruit+"/"+pitcher+"/"+quiet+"/"+issued);
        System.out.println(count+" actual weather-selected source turns, "+changed+" changed, "+writes+" ordered writes, "+fruit+
                " cross-column fruit pairs, "+pitcher+" pitcher pairs, "+issued+" exact rank33 UNKNOWN receipts, "+cold+" cold seam cells, one actual missing-holder refusal");
    }
    private static final class Columns implements TicketedStockChunks.Storage{
        final Path dir;final Row row;final SavedChunkFeed.Dimension bounds=new SavedChunkFeed.Dimension(0,1,true);
        int loads;
        Columns(Path dir,Row row){this.dir=dir;this.row=row;}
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
                        .withLight(true,new NibbleLayer(row.bright()?15:7)).withLight(false,new NibbleLayer(0)));
                var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));doc=doc.withTag(new CompoundTag(f));write(doc);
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
