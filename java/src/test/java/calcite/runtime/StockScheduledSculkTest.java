package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.game.FlowingFluid.Direction;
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

/** Reopen actual saved active sensor states, preserve block entities, and finish their saved turns. */
public final class StockScheduledSculkTest {
    // Source-format packet goldens: java/tools/stock_sculk_amethyst_wire_reference.py
    private static final String[] GOLDEN={
        "78e107040000003c0000004c000000443f8000003f59999ae220a8397b1dcdaf",
        "78e10704000000140000002c000000143f8000003f7333346e789e6aa1b965f4"
    };
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,2,false);
    private static final BlockPos DRY=new BlockPos(2,5,2), WET=new BlockPos(5,7,5),
            COLD=new BlockPos(7,9,8), CALM=new BlockPos(8,8,8), SHRIEK=new BlockPos(9,11,11),
            SUMMONING=new BlockPos(12,9,11), STALE=new BlockPos(1,8,12);
    private static final String NORMAL="sculk_sensor", CAL="calibrated_sculk_sensor", SHR="sculk_shrieker";
    private static final Map<BlockPos,String> TYPES=Map.of(DRY,NORMAL,WET,CAL,COLD,CAL,CALM,NORMAL,SHRIEK,SHR,SUMMONING,SHR);
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static int state(String id,String... kv){
        var p=new HashMap<String,Tag>();for(int i=0;i<kv.length;i+=2)p.put(kv[i],new StringTag(kv[i+1]));
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+id),"properties",new CompoundTag(p))));
    }
    private static int sense(String id,String phase,int power,boolean wet,String facing){
        return CAL.equals(id)?state(id,"sculk_sensor_phase",phase,"power",""+power,"waterlogged",""+wet,"facing",facing):
                state(id,"sculk_sensor_phase",phase,"power",""+power,"waterlogged",""+wet);
    }
    private static int shriek(boolean on,boolean summon){return state(SHR,"shrieking",""+on,"can_summon",""+summon,"waterlogged","true");}
    private static final Map<BlockPos,Integer> INITIAL=Map.of(
        DRY,sense(NORMAL,"active",14,false,""),WET,sense(CAL,"active",7,true,"west"),
        COLD,sense(CAL,"cooldown",11,false,"east"),CALM,sense(NORMAL,"inactive",5,false,""),
        SHRIEK,shriek(true,false),SUMMONING,shriek(true,true),STALE,state("stone"));
    private static final List<Saved> FIRST=List.of(DRY,WET,COLD,CALM,SHRIEK,SUMMONING,STALE).stream()
            .map(p->new Saved(state(TYPES.getOrDefault(p,NORMAL)),p,1,0)).toList();
    private static CompoundTag row(BlockPos p,String name){
        var f=new LinkedHashMap<String,Tag>();f.put("id",new StringTag("minecraft:"+name));
        f.put("x",new IntTag(p.x()));f.put("y",new IntTag(p.y()));f.put("z",new IntTag(p.z()));
        f.put(SHR.equals(name)?"warning_level":"last_vibration_frequency",new IntTag(3));
        f.put("listener",new CompoundTag(Map.of("event_delay",new IntTag(0),"selector",new CompoundTag(Map.of("tick",new LongTag(-1))))));
        return new CompoundTag(f);
    }
    private static final ListTag ROWS=new ListTag(10,List.of(DRY,WET,COLD,CALM,SHRIEK,SUMMONING).stream()
            .map(p->(Tag)row(p,TYPES.get(p))).toList());
    private static void signalTable(LiveBlockUpdates blocks) {
        int n=0;for(String facing:List.of("","north","south","east","west"))for(boolean wet:List.of(false,true))
            for(String phase:List.of("active","inactive","cooldown"))for(int power=0;power<16;power++) {
                int s=sense(facing.isEmpty()?NORMAL:CAL,phase,power,wet,facing);
                check(blocks.source(s),"source");for(var d:Direction.values()) {
                    check(blocks.weak(s,DRY,d,true)==(d.name().equalsIgnoreCase(facing)?0:power),"weak");
                    check(blocks.strong(s,DRY,d,true)==(d==Direction.UP?power:0),"strong");n+=2;
                }
            }
        check(n==5760,"all directional strengths");
    }
    public static void main(String[] args)throws Exception {
        var dir=Files.createTempDirectory("stock-sculk");var disk=new Columns(dir);var age=new AtomicLong(0);
        var sounds=new ArrayList<BlockPos>();var edits=new ArrayList<BlockPos>();var floats=new AtomicInteger();
        var pubs=new LiveBlockPublications();var seeds=pubs.soundSeeds("minecraft:overworld");
        var draws=new RandomGenerator(){
            public long nextLong(){throw new AssertionError("unexpected draw");}
            public float nextFloat(){return switch(floats.getAndIncrement()){case 0->.25f;case 1->.75f;default->throw new AssertionError("unexpected float draw");};}
        };
        try {
            for(int pass=0;pass<2;pass++){
                int round=pass;var bref=new LiveBlockUpdates[1];var wref=new LivePlayWorld[1];
                try(var level=new TicketedStockLevel(2,1,disk,p->{throw new AssertionError("generation");},new Immediate(),false,TICKS,age::get,BOUNDS);
                    var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),
                            new TicketedStockSimulation.Hooks(){
                                public void block(calcite.game.ScheduledBlockTicks.Owned t){bref[0].tick(t.tick().kind(),t.tick().position());}
                                public void fluid(calcite.game.ScheduledBlockTicks.Owned t){throw new AssertionError("no fluid");}
                                public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long t)throws IOException{wref[0].saveTicks(p,q,t,TICKS);}
                            },age::get)){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(CENTER,new Ticket(Type.FORCED,31))));
                    for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);
                    level.promoteWaitingBodies();level.settleBetweenTicks();
                    var world=new LivePlayWorld(level,false,e->{
                        if(e.block()==null)return;
                        var p=calcite.world.BlockPos.unpack(e.block().packedPosition());
                        edits.add(new BlockPos(p.x(),p.y(),p.z()));check(wref[0].updateFlags()==3,"native flags");
                        bref[0].changed(e,3);
                    });wref[0]=world;world.bind(sim);
                    var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError();}
                        public void event(BlockPos p,int id,int data){throw new AssertionError();}
                        public void sound(BlockPos p,String id){throw new AssertionError();}
                        public void stockSound(BlockPos p,String id,float vol,float pitch){
                            pubs.stockBlockSound("minecraft:overworld",p,id,vol,pitch,seeds.getAsLong());
                            check(id.equals("minecraft:block.sculk_sensor.clicking_stop")&&vol==1f&&
                                    Float.floatToRawIntBits(pitch)==Float.floatToRawIntBits((sounds.isEmpty()?.25f:.75f)*.2f+.8f),"native dry sound");
                            sounds.add(p);
                        }
                        public void blockChanged(BlockPos p){throw new AssertionError();}
                    },draws,1,2,false,false,false);
                    var blocks=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),fluids,512);
                    bref[0]=blocks;sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,age.get(),0);
                    check(level.blocksTicking(CENTER),"held ticking column");
                    if(round==0){
                        signalTable(blocks);check(edits.isEmpty(),"frozen first turn");
                        INITIAL.forEach((p,s)->check(world.state(p).orElseThrow()==s,"initial geometry"));
                        age.incrementAndGet();sim.tickAt(true,age.get(),0);
                        check(floats.get()==1&&sounds.equals(List.of(COLD)),"only initial dry cooldown");
                        check(world.state(DRY).orElseThrow()==sense(NORMAL,"cooldown",0,false,"")
                                &&world.state(WET).orElseThrow()==sense(CAL,"cooldown",0,true,"west")
                                &&world.state(COLD).orElseThrow()==sense(CAL,"inactive",11,false,"east")
                                &&world.state(SHRIEK).orElseThrow()==shriek(false,false),"remaining properties retained");
                        check(world.state(SUMMONING).orElseThrow()==INITIAL.get(SUMMONING)
                                &&world.state(CALM).orElseThrow()==INITIAL.get(CALM)&&world.state(STALE).orElseThrow()==INITIAL.get(STALE),"unsupported, no-op and wrong-kind");
                        check(edits.equals(List.of(DRY,WET,COLD,SHRIEK)),"first publication order "+edits);
                    }else{
                        age.addAndGet(9);sim.tickAt(true,age.get(),0);check(edits.size()==4,"not due until ten");
                        age.incrementAndGet();sim.tickAt(true,age.get(),0);
                        check(floats.get()==2&&sounds.equals(List.of(COLD,DRY)),"no wet click or random draw");
                        check(edits.equals(List.of(DRY,WET,COLD,SHRIEK,DRY,WET)),"reopened publication order");
                        check(world.state(DRY).orElseThrow()==sense(NORMAL,"inactive",0,false,"")&&
                                world.state(WET).orElseThrow()==sense(CAL,"inactive",0,true,"west"),"final states");
                    }
                }
                var packets=pubs.drain();check(packets.size()==1&&HexFormat.of().formatHex(packets.getFirst().body()).equals(GOLDEN[pass]),"registered native-format dry sound "+pass);
                var doc=disk.read(CENTER).orElseThrow();check(doc.tag().children().get("block_entities").equals(ROWS),"all physical block entity rows unchanged");
                var saved=TICKS.read(CENTER,doc.tag());
                check(saved.fluids().isEmpty()&&saved.blocks().equals(pass==0?List.of(new Saved(state(NORMAL),DRY,10,0),new Saved(state(CAL),WET,10,0)):List.of()),"physical delay/priority "+saved);
            }
        }finally{try(var files=Files.walk(dir)){for(var file:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(file);}}
        System.out.println("stock sculk: 5760 directional signal values, 6 ordered phase edits, 2 dry sounds, exact saved queues and 6 unchanged block entities across cold reopen");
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
                if(p.equals(CENTER)){f.put("block_entities",ROWS);f.putAll(TICKS.pack(0,new SavedChunkTicks.Queues(FIRST,List.of())).children());}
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
