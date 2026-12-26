package calcite.runtime;

import calcite.game.BlockPos;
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

/** Real saved stock plates + scheduled ticks; entity occupancy is the isolated input. */
public final class StockPressurePlateSoundsTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,2,false);
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final String DIM="minecraft:overworld";
    // Separate Calx builtin registry ordinals: block (registry 5), click_off (registry 1); click_on follows it.
    private static final int[] TYPES={307,309,310,311,312,313,314,315,316,317,318,319,528,529,987,988,1038};
    private static final int[] OFF={1102,1307,1307,1307,1307,1307,242,1307,1307,1307,1307,93,689,689,781,781,1102};
    private static final Map<BlockPos,Integer> INITIAL=new HashMap<>();
    static {for(int i=0;i<TYPES.length;i++){
        var p=pos(i);INITIAL.put(p,plate(i,0));INITIAL.put(p.offset(0,-1,0),R.blockStates().decode(new StringTag("minecraft:stone")));
    }}
    private static BlockPos pos(int i){return new BlockPos(2+(i%5)*3,6,2+(i/5)*3);}
    private static int slot(BlockPos pos){for(int i=0;i<TYPES.length;i++)if(pos(i).equals(pos))return i;throw new AssertionError(pos);}
    private static boolean weighted(int i){return TYPES[i]==528||TYPES[i]==529;}
    private static int plate(int i,int power){
        boolean weighted=weighted(i);
        var props=new CompoundTag(Map.of(weighted?"power":"powered",new StringTag(weighted?Integer.toString(power):Boolean.toString(power>0))));
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag(R.blockName(TYPES[i])),"properties",props)));
    }
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static long nativeSeed(int n){
        long z=n*0x9e3779b97f4a7c15L;
        z=(z^(z>>>30))*0xbf58476d1ce4e5b9L;
        z=(z^(z>>>27))*0x94d049bb133111ebL;
        return z^(z>>>31);
    }
    // Independent of the Java packet writer and its registry/seed helpers.
    private static byte[] reference(int i,boolean on,int n)throws IOException{
        var bytes=new ByteArrayOutputStream();var out=new DataOutputStream(bytes);
        int v=OFF[i]+(on?2:1);out.writeByte(120);
        while((v&~127)!=0){out.writeByte(v|128);v>>>=7;}
        out.writeByte(v);out.writeByte(4);
        var p=pos(i);out.writeInt(8*p.x()+4);out.writeInt(8*p.y()+4);out.writeInt(8*p.z()+4);
        out.writeFloat(1f);out.writeFloat(1f);out.writeLong(nativeSeed(n));return bytes.toByteArray();
    }
    private static void packets(List<LiveBlockPublications.Packet> rows,List<Integer> order,boolean on)throws IOException{
        check(rows.size()==order.size(),"exact packet count "+rows.size());
        for(int n=0;n<rows.size();n++){
            var row=rows.get(n);int i=order.get(n);
            check(row.radius()==16&&row.dimension().equals(DIM)&&row.column().equals(CENTER),"audience");
            check(Arrays.equals(row.body(),reference(i,on,n+1)),"raw native-format body "+i+" seed "+(n+1));
        }
    }
    public static void main(String[] args)throws Exception{
        var dir=Files.createTempDirectory("stock-pressure-sounds");var disk=new Columns(dir);
        var age=new AtomicLong();var occupancy=new AtomicInteger(1);
        try{
            for(int pass=0;pass<2;pass++){
                var bref=new LiveBlockUpdates[1];var wref=new LivePlayWorld[1];
                var pubs=new LiveBlockPublications();var seeds=pubs.soundSeeds(DIM);var edited=new ArrayList<Integer>();
                try(var level=new TicketedStockLevel(2,1,disk,p->{throw new AssertionError("generation");},new Immediate(),false,TICKS,age::get,BOUNDS);
                    var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),
                            new TicketedStockSimulation.Hooks(){
                                public void block(calcite.game.ScheduledBlockTicks.Owned t){bref[0].tick(t.tick().kind(),t.tick().position());}
                                public void fluid(calcite.game.ScheduledBlockTicks.Owned t){throw new AssertionError("fluid tick");}
                                public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long t)throws IOException{wref[0].saveTicks(p,q,t,TICKS);}
                            },age::get)){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(CENTER,new Ticket(Type.FORCED,31))));
                    for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);
                    level.promoteWaitingBodies();level.settleBetweenTicks();
                    var world=new LivePlayWorld(level,false,e->{
                        if(e.block()==null)return;
                        var q=calcite.world.BlockPos.unpack(e.block().packedPosition());
                        edited.add(slot(new BlockPos(q.x(),q.y(),q.z())));
                        check(wref[0].updateFlags()==2,"plate set flags");
                        bref[0].changed(e,wref[0].updateFlags());
                    });wref[0]=world;world.bind(sim);
                    var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError();}
                        public void event(BlockPos p,int id,int data){throw new AssertionError();}
                        public void sound(BlockPos p,String id){throw new AssertionError("direct holder");}
                        public void blockChanged(BlockPos p){throw new AssertionError();}
                        public void stockSound(BlockPos p,String id,float volume,float pitch){
                            check(edited.getLast()==slot(p),"state before sound");
                            pubs.stockBlockSound(DIM,p,id,volume,pitch,seeds.getAsLong());
                        }
                    },new RandomGenerator(){public long nextLong(){throw new AssertionError("no level draw");}},1,2,false,false,false);
                    var blocks=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),fluids,512);
                    blocks.plateEntities((box,onlyLiving)->occupancy.get());bref[0]=blocks;
                    sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,age.get(),0);
                    if(pass==0){
                        var order=new ArrayList<Integer>();
                        for(int i=0;i<TYPES.length;i++){
                            check(world.state(pos(i)).orElseThrow()==plate(i,0),"initial unpowered");
                            blocks.plateEntered(pos(i));blocks.plateEntered(pos(i));order.add(i);
                        }
                        check(edited.equals(order),"one edit per press");packets(pubs.drain(),order,true);
                        occupancy.set(11);age.set(10);sim.tickAt(true,age.get(),0);
                        check(world.state(pos(12)).orElseThrow()==plate(12,11)&&world.state(pos(13)).orElseThrow()==plate(13,2),"weighted changes");
                        check(pubs.drain().isEmpty()&&edited.subList(17,edited.size()).equals(List.of(12,13)),"nonzero -> nonzero has no sound");
                    }else{
                        occupancy.set(0);age.set(19);sim.tickAt(true,age.get(),0);
                        check(edited.isEmpty()&&pubs.drain().isEmpty(),"no early release");
                        age.set(20);sim.tickAt(true,age.get(),0);
                        check(edited.size()==17&&new HashSet<>(edited).size()==17,"each plate released once");
                        packets(pubs.drain(),edited,false);
                        for(int i=0;i<TYPES.length;i++){
                            check(world.state(pos(i)).orElseThrow()==plate(i,0),"released");
                            blocks.plateEntered(pos(i));
                        }
                        check(pubs.drain().isEmpty()&&edited.size()==17,"empty reentry silent");
                    }
                }
                var saved=TICKS.read(CENTER,disk.read(CENTER).orElseThrow().tag());
                check(saved.fluids().isEmpty()&&saved.blocks().size()==(pass==0?17:0),"durable queued plate count");
                if(pass==0)for(var tick:saved.blocks())check(tick.delay()==10&&tick.priority()==0&&tick.kind()==plate(slot(tick.position()),0),"saved delay/kind");
            }
        }finally{try(var fs=Files.walk(dir)){for(var f:fs.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
        System.out.println("17 stock pressure plates; 34 exact source-format registered sound packet bodies, weighted rechecks silent, physical queues across reopen");
    }
    private static final class Columns implements TicketedStockChunks.Storage {
        private final Path dir;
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
