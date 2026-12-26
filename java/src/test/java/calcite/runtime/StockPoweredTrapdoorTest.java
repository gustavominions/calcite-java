package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.AuthoritativeMovement;
import calcite.game.AuthoritativeMovement.Mode;
import calcite.game.PlayerBlockUse;
import calcite.game.PlayDiggingBinding;
import calcite.game.Vec3;
import calcite.wire.PlayBlockUsePackets;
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

/** Actual powered stock trapdoors, durable pre-publication feedback and water retry. */
public final class StockPoweredTrapdoorTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,2,false);
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final String DIM="minecraft:overworld";



    private static final int PLAYER=73,PEER=86,COUNT=22;
    private static final Map<BlockPos,Integer> INITIAL=new HashMap<>();
    private record Trapdoor(int block,String name,int close,int open){}
    private static final List<Trapdoor> TYPES=loadTypes();
    private static List<Trapdoor> loadTypes(){
        try(var in=StockPoweredTrapdoorTest.class.getResourceAsStream("stock-powered-trapdoor.tsv")){
            if(in==null)throw new AssertionError("source holder fixture");
            var rows=new ArrayList<Trapdoor>();
            for(var line:new String(in.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8).lines().toList()){
                var fields=line.split("\t");
                rows.add(new Trapdoor(Integer.parseInt(fields[0]),fields[1],Integer.parseInt(fields[2]),Integer.parseInt(fields[3])));
            }
            if(rows.size()!=COUNT)throw new AssertionError(rows);
            return List.copyOf(rows);
        }catch(IOException failure){throw new UncheckedIOException(failure);}
    }
    private static final String[] HORIZONTAL={"south","west","north","east"};
    private static final float[] DRAWS={0f,.25f,.5f,.75f,Math.nextDown(1f),.125f,.875f,.375f,.625f};
    private static final int STONE=R.blockStates().decode(new StringTag("minecraft:stone"));
    private static final int POWER=R.blockStates().decode(new StringTag("minecraft:redstone_block"));
    static {for(int i=0;i<COUNT;i++){
        var d=TYPES.get(i);check(R.blockName(d.block).equals("minecraft:"+d.name),"pinned block type");
        INITIAL.put(pos(i),trapdoor(i,initialOpen(i),false));
        INITIAL.put(pos(i).offset(0,-1,0),STONE);
    }}
    private static BlockPos pos(int i){return new BlockPos(2+(i%5)*3,6,2+(i/5)*3);}
    private static int slot(BlockPos p){for(int i=0;i<COUNT;i++)if(pos(i).equals(p))return i;return -1;}
    private static boolean initialOpen(int i){return i%3==1;}
    private static boolean wet(int i){return (i&1)==0;}
    private static int trapdoor(int i,boolean open,boolean powered){
        var props=new CompoundTag(Map.of("facing",new StringTag(HORIZONTAL[i%4]),
                "waterlogged",new StringTag(Boolean.toString(wet(i))),
                "half",new StringTag((i&1)==0?"top":"bottom"),
                "powered",new StringTag(Boolean.toString(powered)),
                "open",new StringTag(Boolean.toString(open))));
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag(R.blockName(TYPES.get(i).block)),"properties",props)));
    }
    private static int block(ChunkNbtDocument doc,BlockPos p)throws IOException{
        return SavedChunkFeed.decodeStock(doc,BOUNDS).world().block(p.x()&15,p.y(),p.z()&15);
    }
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static long nativeSeed(int n){
        long z=n*0x9e3779b97f4a7c15L;
        z=(z^(z>>>30))*0xbf58476d1ce4e5b9L;
        z=(z^(z>>>27))*0x94d049bb133111ebL;
        return z^(z>>>31);
    }
    private static byte[] reference(int i,boolean on,int n,float pitch)throws IOException{
        var bytes=new ByteArrayOutputStream();var out=new DataOutputStream(bytes);
        var d=TYPES.get(i);int v=(on?d.open:d.close)+1;out.writeByte(120);
        while((v&~127)!=0){out.writeByte(v|128);v>>>=7;}
        out.writeByte(v);out.writeByte(4);
        var p=pos(i);out.writeInt(8*p.x()+4);out.writeInt(8*p.y()+4);out.writeInt(8*p.z()+4);
        out.writeFloat(1f);out.writeFloat(pitch);out.writeLong(nativeSeed(n));return bytes.toByteArray();
    }
    private record Expect(int slot,boolean on,float pitch){}
    private static void packets(List<LiveBlockPublications.Packet> rows,List<Expect> expected)throws IOException{
        check(rows.size()==expected.size(),"exact packet count "+rows.size());
        for(int j=0;j<rows.size();j++){
            var row=rows.get(j);var e=expected.get(j);
            check(row.radius()==16&&row.dimension().equals(DIM)&&row.column().equals(CENTER)&&row.except()==-1,"broadcast");
            check(Arrays.equals(row.body(),reference(e.slot,e.on,j+1,e.pitch)),"raw native-format body "+e.slot+" seed "+(j+1));
        }
        check(LiveBlockPublications.packetsFor(rows,PLAYER,(d,p,l)->true,(d,p,r)->true).size()==rows.size(),"player audience");
        check(LiveBlockPublications.packetsFor(rows,PEER,(d,p,l)->true,(d,p,r)->true).size()==rows.size(),"peer audience");
        check(LiveBlockPublications.packetsFor(rows,PEER,(d,p,l)->true,(d,p,r)->false).isEmpty(),"radius audience");
    }
    private record Edit(int slot,int flags,int state){}
    public static void main(String[] args)throws Exception{
        var dir=Files.createTempDirectory("stock-power-trapdoor");var disk=new Columns(dir);var age=new AtomicLong();int totalSounds=0;
        try{
            for(int pass=0;pass<2;pass++){
                var bref=new LiveBlockUpdates[1];var wref=new LivePlayWorld[1];
                var pubs=new LiveBlockPublications();var seeds=pubs.soundSeeds(DIM);
                var edits=new ArrayList<Edit>();var expected=new ArrayList<Edit>();var sounds=new ArrayList<Expect>();
                var events=new ArrayList<String>();var wantEvents=new ArrayList<String>();var drained=new ArrayList<Integer>();
                var draws=new AtomicInteger();var random=new RandomGenerator(){
                    public long nextLong(){throw new AssertionError("no gameplay long draw");}
                    public float nextFloat(){
                        int n=draws.getAndIncrement();check(n<sounds.size(),"unexpected level float");
                        return DRAWS[n%DRAWS.length];
                    }
                };
                try(var level=new TicketedStockLevel(2,1,disk,p->{throw new AssertionError("generation");},new Immediate(),false,TICKS,age::get,BOUNDS);
                    var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),
                            new TicketedStockSimulation.Hooks(){
                                public void block(calcite.game.ScheduledBlockTicks.Owned t){throw new AssertionError("block tick");}
                                public void fluid(calcite.game.ScheduledBlockTicks.Owned t){
                                    check(t.tick().kind()==1&&t.tick().trigger()==5&&t.tick().priority()==0,"ordinary water queue");
                                    drained.add(slot(t.tick().position()));
                                }
                                public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long t)throws IOException{wref[0].saveTicks(p,q,t,TICKS);}
                            },age::get)){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(CENTER,new Ticket(Type.FORCED,31))));
                    for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);
                    level.promoteWaitingBodies();level.settleBetweenTicks();
                    var world=new LivePlayWorld(level,false,e->{
                        if(e.block()==null)return;
                        var q=calcite.world.BlockPos.unpack(e.block().packedPosition());
                        int i=slot(new BlockPos(q.x(),q.y(),q.z()));
                        if(i>=0){
                            edits.add(new Edit(i,wref[0].updateFlags(),e.block().stateId()));
                            events.add("edit "+i);
                        }
                        bref[0].changed(e,wref[0].updateFlags());
                    });wref[0]=world;world.bind(sim);
                    var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError();}
                        public void event(BlockPos p,int id,int data){throw new AssertionError();}
                        public void sound(BlockPos p,String id){throw new AssertionError("direct holder");}
                        public void blockChanged(BlockPos p){throw new AssertionError();}
                        public void stockSound(BlockPos p,String id,float volume,float pitch,int except){
                            int i=slot(p);events.add("sound "+i);
                            check(edits.size()+1==expected.size(),"sound before cell publication");
                            try{
                                check(block(disk.read(CENTER).orElseThrow(),p)==expected.getLast().state,"physical save before feedback");
                            }catch(IOException failure){throw new UncheckedIOException(failure);}
                            pubs.stockBlockSound(DIM,p,id,volume,pitch,seeds.getAsLong(),except);
                        }
                    },random,1,2,false,false,false);
                    var blocks=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),fluids,512);
                    bref[0]=blocks;sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,age.get(),0);
                    for(int i=0;i<COUNT;i++){
                        check(world.state(pos(i)).orElseThrow()==trapdoor(i,pass==0?initialOpen(i):true,pass!=0),"physical reopen "+i);
                        check(world.state(pos(i).offset(0,-1,0)).orElseThrow()==(pass==0?STONE:POWER),"source reopen "+i);
                    }
                    for(int i=0;i<COUNT;i++){
                        boolean high=pass==0,willSound=pass==1||!initialOpen(i);
                        expected.add(new Edit(i,2,trapdoor(i,high,high)));
                        if(willSound){
                            wantEvents.add("sound "+i);sounds.add(new Expect(i,high,DRAWS[sounds.size()%DRAWS.length]*.1f+.9f));
                        }
                        wantEvents.add("edit "+i);
                        if(pass==0&&i==0){
                            disk.refuse=true;
                            try{
                                world.replace(pos(i).offset(0,-1,0),POWER,3);
                                throw new AssertionError("expected failed trapdoor save");
                            }catch(UncheckedIOException failure){
                                check(failure.getCause().getMessage().contains("expected trapdoor storage refusal"),"exact refusal");
                            }
                            check(!disk.refuse&&events.isEmpty()&&edits.isEmpty()&&draws.get()==0&&pubs.drain().isEmpty(),"failed receipt emitted nothing");
                            check(block(disk.read(CENTER).orElseThrow(),pos(i))==trapdoor(i,false,false),"failed receipt not physical");
                            world.flush(); // Retry pending save and the exact deferred feedback, once.
                            world.flush();
                        }else check(world.replace(pos(i).offset(0,-1,0),high?POWER:STONE,3).isPresent(),"ordinary power edit");
                        check(world.state(pos(i)).orElseThrow()==trapdoor(i,high,high),"retained trapdoor facts "+i);
                        check(edits.equals(expected)&&events.equals(wantEvents),"native feedback/publication order "+i+" "+events);
                        check(draws.get()==sounds.size(),"sound draw count");
                        // Another ordinary neighbor changes, but the power has not changed.
                        check(world.replace(pos(i).offset(0,1,0),STONE,3).isPresent(),"neighbor edit");
                        check(world.replace(pos(i).offset(0,1,0),0,3).isPresent(),"neighbor reverse");
                        check(edits.equals(expected)&&events.equals(wantEvents)&&draws.get()==sounds.size(),"no stale power edge");
                    }
                    packets(pubs.drain(),sounds);totalSounds+=sounds.size();
                    if(pass==0){
                        age.set(2);sim.tickAt(true,age.get(),0);check(drained.isEmpty(),"not early");
                    }else{
                        age.set(4);sim.tickAt(true,age.get(),0);check(drained.isEmpty(),"restored not early");
                        age.set(5);sim.tickAt(true,age.get(),0);
                        var wetSlots=java.util.stream.IntStream.range(0,COUNT).filter(StockPoweredTrapdoorTest::wet).boxed().toList();
                        check(drained.equals(wetSlots),"physical FIFO water dedup "+drained);
                    }
                }
                var doc=disk.read(CENTER).orElseThrow();var saved=TICKS.read(CENTER,doc.tag());
                check(saved.blocks().isEmpty()&&saved.fluids().equals(pass==0?
                        java.util.stream.IntStream.range(0,COUNT).filter(StockPoweredTrapdoorTest::wet)
                            .mapToObj(i->new calcite.game.ScheduledBlockTicks.Saved(1,pos(i),3,0)).toList():List.of()),
                        "physical wet-only queue "+saved);
            }
        }finally{try(var fs=Files.walk(dir)){for(var f:fs.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
        System.out.println("22 stock redstone trapdoors: 44 flag/state transitions, "+totalSounds+" exact broadcast bodies/draws before publications, write refusal/retry, 11 deduplicated wet ticks over Anvil reopen");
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
                doc=doc.withTag(new CompoundTag(f));write(doc);
            }
            var decoded=SavedChunkFeed.decodeStock(doc,BOUNDS);
            return Optional.of(new FreshStockLighting.Full(decoded.packet(),TICKS.read(p,doc.tag()),doc));
        }
        public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean ok)throws IOException{
            check(ok.get()&&Arrays.equals(read(p).orElseThrow().bytes(),before.bytes()),"physical owner compare and save");
            if(refuse&&p.equals(CENTER)&&block(after,pos(0))==trapdoor(0,true,true)
                    &&block(before,pos(0))==trapdoor(0,false,false)){
                refuse=false;throw new IOException("expected trapdoor storage refusal");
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
