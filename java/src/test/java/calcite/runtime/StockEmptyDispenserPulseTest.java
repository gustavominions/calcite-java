package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.game.FlowingFluid.Direction;
import calcite.game.MovementShapeCatalog;
import calcite.game.SignalQueries;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.random.RandomGenerator;

/** Real ordinary empty dispenser/dropper redstone activation and scheduled failure. */
public final class StockEmptyDispenserPulseTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,2,false);
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final String DIM="minecraft:overworld";
    private static final Direction[] FACES={Direction.DOWN,Direction.UP,Direction.NORTH,Direction.SOUTH,Direction.WEST,Direction.EAST};
    private static final int COUNT=12,FILLED=COUNT,NONEMPTY=COUNT+1,PENDING=COUNT+2,MISMATCH=COUNT+3,MISSING=COUNT+4,TOTAL=COUNT+5;
    private static final int POWER=R.blockStates().decode(new StringTag("minecraft:redstone_block"));
    private static final int GLASS=R.blockStates().decode(new StringTag("minecraft:glass"));
    private static final Map<BlockPos,Integer> INITIAL=new LinkedHashMap<>();
    static{for(int i=0;i<TOTAL;i++)INITIAL.put(pos(i),state(i,false));}
    private static BlockPos pos(int i){return new BlockPos(2+(i%4)*3,6,2+(i/4)*3);}
    private static String name(int i){return i<6||i==NONEMPTY||i==MISMATCH?"minecraft:dispenser":"minecraft:dropper";}
    private static boolean quasi(int i){return i<COUNT&&i%3==0;}
    private static BlockPos source(int i){return pos(i).offset(quasi(i)?1:0,1,0);}
    private static BlockPos neutral(int i){return pos(i).offset(1,0,0);}
    private static int state(int i,boolean triggered){
        var props=new CompoundTag(Map.of("facing",new StringTag(FACES[i%6].name().toLowerCase(Locale.ROOT)),
                "triggered",new StringTag(Boolean.toString(triggered))));
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag(name(i)),"properties",props)));
    }
    private static int kind(int i){return R.blockStates().decode(new StringTag(name(i)));}
    private static ListTag occupied(){return new ListTag(10,List.of(new CompoundTag(Map.of("Slot",new ByteTag((byte)0),"id",new StringTag("minecraft:stone"),"count",new IntTag(1)))));}
    private static CompoundTag row(int i,boolean filled){
        var p=pos(i);var f=new LinkedHashMap<String,Tag>();
        f.put("id",new StringTag(i==MISMATCH?"minecraft:dropper":name(i)));f.put("x",new IntTag(p.x()));f.put("y",new IntTag(p.y()));f.put("z",new IntTag(p.z()));
        if(i==PENDING)f.put("LootTable",new StringTag("minecraft:chests/simple_dungeon"));
        else if(i==NONEMPTY||filled)f.put("Items",occupied());
        else if(i!=0)f.put("Items",new ListTag(0,List.of())); // absent Items also = empty native store
        f.put("CustomName",new StringTag("pulse "+i));return new CompoundTag(f);
    }
    private static int slot(BlockPos p){for(int i=0;i<TOTAL;i++)if(p.equals(pos(i)))return i;return -1;}
    private static int block(ChunkNbtDocument doc,BlockPos p)throws IOException{
        return SavedChunkFeed.decodeStock(doc,BOUNDS).world().block(p.x()&15,p.y(),p.z()&15);
    }
    private static CompoundTag saved(ChunkNbtDocument doc,int i){
        var p=pos(i);return ((ListTag)doc.tag().children().get("block_entities")).elements().stream().map(t->(CompoundTag)t)
                .filter(t->new IntTag(p.x()).equals(t.children().get("x"))&&new IntTag(p.y()).equals(t.children().get("y"))
                        &&new IntTag(p.z()).equals(t.children().get("z"))).findFirst().orElseThrow();
    }
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static SignalQueries signals(LiveBlockUpdates blocks){return new SignalQueries(new SignalQueries.World(){
        public int state(BlockPos p){return blocks.read(p);}
        public SignalQueries.Kind kind(int s){return blocks.kind(s);}
        public boolean conductor(int s,BlockPos p){return blocks.conductor(s,p);}
        public boolean source(int s){return blocks.source(s);}
        public int weak(int s,BlockPos p,Direction d,boolean w){return blocks.weak(s,p,d,w);}
        public int strong(int s,BlockPos p,Direction d,boolean w){return blocks.strong(s,p,d,w);}
        public int wirePower(int s){return blocks.wirePower(s);}
    });}
    private static byte[] event(int i)throws IOException{
        var out=new ByteArrayOutputStream();var data=new DataOutputStream(out);var p=pos(i);
        data.writeByte(48);data.writeInt(1001);data.writeLong(((long)p.x()<<38)|((long)p.z()<<12)|p.y());data.writeInt(0);data.writeBoolean(false);return out.toByteArray();
    }
    private record Edit(int slot,int state,int flags){}
    public static void main(String[] args)throws Exception{
        check(R.blockName(114).equals("minecraft:dispenser")&&R.blockName(540).equals("minecraft:dropper"),"pinned classes");
        var dir=Files.createTempDirectory("stock-empty-dispenser");var disk=new Columns(dir);var age=new AtomicLong();
        var edits=new ArrayList<Edit>();var expected=new ArrayList<Edit>();var runs=new ArrayList<Integer>();
        try{
            for(int pass=0;pass<2;pass++){
                var bref=new LiveBlockUpdates[1];var wref=new LivePlayWorld[1];var pubs=new LiveBlockPublications();
                try(var level=new TicketedStockLevel(2,1,disk,p->{throw new AssertionError("generation");},new Immediate(),false,TICKS,age::get,BOUNDS);
                    var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),
                            new TicketedStockSimulation.Hooks(){
                                public void block(calcite.game.ScheduledBlockTicks.Owned t){runs.add(slot(t.tick().position()));bref[0].tick(t.tick().kind(),t.tick().position());}
                                public void fluid(calcite.game.ScheduledBlockTicks.Owned t){throw new AssertionError("fluid ticks");}
                                public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long t)throws IOException{wref[0].saveTicks(p,q,t,TICKS);}
                            },age::get)){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(CENTER,new Ticket(Type.FORCED,31))));
                    for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);
                    level.promoteWaitingBodies();level.settleBetweenTicks();
                    var world=new LivePlayWorld(level,false,e->{
                        if(e.block()==null)return;
                        var q=calcite.world.BlockPos.unpack(e.block().packedPosition());var at=new BlockPos(q.x(),q.y(),q.z());int i=slot(at);
                        if(i>=0){
                            edits.add(new Edit(i,e.block().stateId(),wref[0].updateFlags()));
                            try{check(block(disk.read(CENTER).orElseThrow(),at)==e.block().stateId(),"durable trigger publication "+i);}
                            catch(IOException failure){throw new UncheckedIOException(failure);}
                            if(e.block().stateId()==state(i,true))check(wref[0].hasBlockTick(kind(i),at),"schedule before rising state publication "+i);
                        }
                        bref[0].changed(e,wref[0].updateFlags());
                    });wref[0]=world;world.bind(sim);
                    var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError("no actual dispensing here");}
                        public void event(BlockPos p,int id,int data){check(id==1001&&data==0,"native empty failure event");pubs.levelEvent(DIM,p,id,data);}
                        public void sound(BlockPos p,String id){throw new AssertionError("level failure event only");}
                        public void blockChanged(BlockPos p){throw new AssertionError("fluid effect");}
                        public void stockSound(BlockPos p,String id,float volume,float pitch){throw new AssertionError("no registered sound");}
                    },new RandomGenerator(){public long nextLong(){throw new AssertionError("empty slot selection must not draw");}},1,2,false,false,false);
                    var blocks=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),fluids,512);bref[0]=blocks;
                    sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,age.get(),0);var signal=signals(blocks);
                    if(pass==0){
                        for(int i=0;i<=FILLED;i++){
                            check(world.state(pos(i)).orElseThrow()==state(i,false)&&StockEmptyDispenser.empty(world,pos(i),state(i,false)),"actual empty store at admission "+i);
                            expected.add(new Edit(i,state(i,true),2));
                            if(i==1){
                                disk.refuse=true;
                                try{world.replace(source(i),POWER,3);throw new AssertionError("expected rising dispenser write refusal");}
                                catch(UncheckedIOException failure){check(failure.getCause().getMessage().contains("expected dispenser trigger refusal"),"specific failure");}
                                check(!disk.refuse&&edits.size()==expected.size()-1&&!world.hasBlockTick(kind(i),pos(i)),"no early timer/trigger on failure");
                                check(block(disk.read(CENTER).orElseThrow(),pos(i))==state(i,false),"old physical state");world.flush();world.flush();
                            }else {
                                check(world.replace(source(i),POWER,3).isPresent(),"actual source placement "+i);
                                if(quasi(i)){
                                    check(world.state(pos(i)).orElseThrow()==state(i,false)&&!signal.hasNeighbor(pos(i),true)&&signal.hasNeighbor(pos(i).offset(0,1,0),true),"above-only quasi signal without a direct notice "+i);
                                    check(world.replace(neutral(i),GLASS,3).isPresent(),"actual nonconducting adjacent notice "+i);
                                }
                            }
                            check(edits.equals(expected)&&world.state(pos(i)).orElseThrow()==state(i,true)&&world.hasBlockTick(kind(i),pos(i)),"rising trigger with timer "+i);
                            if(!quasi(i)){
                                check(world.replace(neutral(i),GLASS,3).isPresent()&&world.replace(neutral(i),0,3).isPresent(),"extra same-power notice "+i);
                                check(edits.equals(expected),"no repeated high state");
                            }
                            if(i==FILLED)check(world.blockEntityField(pos(i),"Items",occupied()),"actual slot filled before due");
                            if((i&1)==0||i==FILLED){
                                expected.add(new Edit(i,state(i,false),2));check(world.replace(source(i),0,3).isPresent(),"power removed "+i);
                                if(quasi(i))check(world.replace(neutral(i),0,3).isPresent(),"quasi falling notice "+i);
                                check(edits.equals(expected)&&world.state(pos(i)).orElseThrow()==state(i,false),"falling triggered clear "+i);
                                check(world.hasBlockTick(kind(i),pos(i)),"quick pulse still has native dispense timer "+i);
                            }
                        }
                        for(int i=NONEMPTY;i<TOTAL;i++){
                            check(world.replace(source(i),POWER,3).isPresent(),"actual unsupported control power "+i);
                            check(world.state(pos(i)).orElseThrow()==state(i,false)&&!world.hasBlockTick(kind(i),pos(i)),"unsupported content/row not activated "+i);
                        }
                        check(edits.equals(expected)&&pubs.drain().isEmpty()&&runs.isEmpty(),"no immediate failure before due");
                    }else{
                        for(int i=0;i<=FILLED;i++){
                            check(world.hasBlockTick(kind(i),pos(i)),"physical pending timer on cold open "+i);
                            check(world.state(pos(i)).orElseThrow()==state(i,(i&1)!=0&&i!=FILLED),"cold rising/falling state "+i);
                            check(world.blockEntity(pos(i)).orElseThrow().equals(row(i,i==FILLED)),"cold actual storage row "+i);
                        }
                        age.set(3);sim.tickAt(true,age.get(),0);check(runs.isEmpty()&&pubs.drain().isEmpty(),"no early failure at 3");
                        age.set(4);sim.tickAt(true,age.get(),0);
                        var wantRuns=java.util.stream.IntStream.rangeClosed(0,FILLED).boxed().toList();
                        check(runs.equals(wantRuns),"due native block tick order "+runs);
                        var rows=pubs.drain();check(rows.size()==COUNT,"filled-after-trigger emits no empty failure");
                        for(int i=0;i<COUNT;i++){
                            var row=rows.get(i);check(Arrays.equals(row.body(),event(i))&&row.radius()==64&&row.except()==-1&&row.dimension().equals(DIM),"exact native failure body "+i);
                        }
                        for(int i=0;i<=FILLED;i++)check(!world.hasBlockTick(kind(i),pos(i)),"no periodic repeated dispense "+i);
                        age.set(5);sim.tickAt(true,age.get(),0);check(runs.equals(wantRuns)&&pubs.drain().isEmpty(),"steady power does not repeat");
                        for(int i=1;i<COUNT;i+=2){
                            expected.add(new Edit(i,state(i,false),2));check(world.replace(source(i),0,3).isPresent(),"sustained power cleared "+i);
                            if(quasi(i))check(world.replace(neutral(i),0,3).isPresent(),"quasi falling notice "+i);
                            check(edits.equals(expected)&&!world.hasBlockTick(kind(i),pos(i)),"falling after dispense no new timer "+i);
                        }
                    }
                }
                var doc=disk.read(CENTER).orElseThrow();var saved=TICKS.read(CENTER,doc.tag());
                var want=new ArrayList<calcite.game.ScheduledBlockTicks.Saved>();
                if(pass==0)for(int i=0;i<=FILLED;i++)want.add(new calcite.game.ScheduledBlockTicks.Saved(kind(i),pos(i),4,0));
                check(saved.blocks().equals(want)&&saved.fluids().isEmpty(),"physical actual dispense queue "+saved);
                for(int i=0;i<TOTAL;i++)if(i!=MISSING)check(saved(doc,i).equals(row(i,i==FILLED)),"physical unchanged dispenser row "+i);
            }
            check(edits.size()==26&&edits.equals(expected),"13 rises +13 falls, no extra replacements");
        }finally{try(var fs=Files.walk(dir)){for(var f:fs.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
        System.out.println("12 stock dispenser/dropper facings: 26 flags2 trigger/fall states incl filled-after control, 13 durable four-tick rows, 4 above-only quasi pulses, 12 exact empty failure level-event bodies/no RNG, 4 unsupported canonical guards, quick/steady pulse and failed-write/cold Anvil proof");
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
                    var rows=new ArrayList<Tag>();for(int i=0;i<TOTAL;i++)if(i!=MISSING)rows.add(row(i,false));f.put("block_entities",new ListTag(10,rows));
                }
                doc=doc.withTag(new CompoundTag(f));write(doc);
            }
            var decoded=SavedChunkFeed.decodeStock(doc,BOUNDS);
            return Optional.of(new FreshStockLighting.Full(decoded.packet(),TICKS.read(p,doc.tag()),doc));
        }
        public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean ok)throws IOException{
            check(ok.get()&&Arrays.equals(read(p).orElseThrow().bytes(),before.bytes()),"physical owner compare and save");
            if(refuse&&p.equals(CENTER)&&block(after,pos(1))==state(1,true)&&block(before,pos(1))==state(1,false)){
                refuse=false;throw new IOException("expected dispenser trigger refusal");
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
