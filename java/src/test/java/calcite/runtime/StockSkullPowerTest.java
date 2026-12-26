package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.game.FlowingFluid.Direction;
import calcite.game.MovementShapeCatalog;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.random.RandomGenerator;

/** Ordinary stock floor/wall skull powered property on actual neighbor edits. */
public final class StockSkullPowerTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,2,false);
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final List<String> SKULLS=List.of("skeleton_skull","skeleton_wall_skull","wither_skeleton_skull","wither_skeleton_wall_skull",
            "zombie_head","zombie_wall_head","player_head","player_wall_head","creeper_head","creeper_wall_head",
            "dragon_head","dragon_wall_head","piglin_head","piglin_wall_head");
    private static final String[] FACING={"north","east","south","west"};
    private static final int COUNT=SKULLS.size();
    private static final int STONE=R.blockStates().decode(new StringTag("minecraft:stone"));
    private static final int POWER=R.blockStates().decode(new StringTag("minecraft:redstone_block"));
    private static final Map<BlockPos,Integer> INITIAL=new LinkedHashMap<>();
    static {
        for(int i=0;i<COUNT;i++){
            if(!R.blockName(510+i).equals("minecraft:"+SKULLS.get(i)))throw new AssertionError("pinned skull type");
            INITIAL.put(pos(i),skull(i,false));INITIAL.put(support(i),STONE);
        }
    }
    private static BlockPos pos(int i){return new BlockPos(3+(i%4)*3,6,3+(i/4)*3);}
    private static BlockPos support(int i){return (i&1)==0?pos(i).offset(0,-1,0):
            Direction.valueOf(FACING[(i/2)%4].toUpperCase(Locale.ROOT)).opposite().move(pos(i));}
    private static BlockPos source(int i){return pos(i).offset(0,1,0);}
    private static int skull(int i,boolean powered){
        var props=new LinkedHashMap<String,Tag>();props.put("powered",new StringTag(Boolean.toString(powered)));
        if((i&1)==0)props.put("rotation",new StringTag(Integer.toString((i+3)%16)));
        else props.put("facing",new StringTag(FACING[(i/2)%4]));
        int state=R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+SKULLS.get(i)),"properties",new CompoundTag(props))));
        if(!R.commandText(state).contains("powered="+powered))throw new AssertionError("stock skull powered property");
        return state;
    }
    private static CompoundTag row(int i){
        var p=pos(i);var f=new LinkedHashMap<String,Tag>();
        f.put("id",new StringTag("minecraft:skull"));f.put("x",new IntTag(p.x()));f.put("y",new IntTag(p.y()));f.put("z",new IntTag(p.z()));
        if(i==6||i==7){
            f.put("profile",new CompoundTag(Map.of("name",new StringTag("Alex"),"id",new IntArrayTag(new int[]{0,0,0,123+i}))));
            f.put("note_block_sound",new StringTag("minecraft:block.note_block.harp"));
        }
        f.put("custom_name",new StringTag("skull "+i));
        return new CompoundTag(f);
    }
    private static int slot(BlockPos p){for(int i=0;i<COUNT;i++)if(p.equals(pos(i)))return i;return -1;}
    private static int block(ChunkNbtDocument doc,BlockPos p)throws IOException{
        return SavedChunkFeed.decodeStock(doc,BOUNDS).world().block(p.x()&15,p.y(),p.z()&15);
    }
    private static CompoundTag saved(ChunkNbtDocument doc,int i){
        var p=pos(i);return ((ListTag)doc.tag().children().get("block_entities")).elements().stream().map(t->(CompoundTag)t)
                .filter(t->new IntTag(p.x()).equals(t.children().get("x"))&&new IntTag(p.y()).equals(t.children().get("y"))
                        &&new IntTag(p.z()).equals(t.children().get("z"))).findFirst().orElseThrow();
    }
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private record Edit(int slot,int state,int flags){}
    public static void main(String[] args)throws Exception{
        var dir=Files.createTempDirectory("stock-skull-power");var disk=new Columns(dir);var age=new AtomicLong();
        var edits=new ArrayList<Edit>();var expected=new ArrayList<Edit>();
        try{
            // Both rounds reopen real saved Anvil state. After pass 0 all
            // skulls stay powered; pass 1 removes each real source again.
            for(int pass=0;pass<2;pass++){
                var bref=new LiveBlockUpdates[1];var wref=new LivePlayWorld[1];
                try(var level=new TicketedStockLevel(2,1,disk,p->{throw new AssertionError("generation");},new Immediate(),false,TICKS,age::get,BOUNDS);
                    var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),
                            new TicketedStockSimulation.Hooks(){
                                public void block(calcite.game.ScheduledBlockTicks.Owned t){throw new AssertionError("block tick: "+t);}
                                public void fluid(calcite.game.ScheduledBlockTicks.Owned t){throw new AssertionError("fluid");}
                                public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long t)throws IOException{wref[0].saveTicks(p,q,t,TICKS);}
                            },age::get)){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(CENTER,new Ticket(Type.FORCED,31))));
                    for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);
                    level.promoteWaitingBodies();level.settleBetweenTicks();
                    var world=new LivePlayWorld(level,false,e->{
                        if(e.block()==null)return;
                        var q=calcite.world.BlockPos.unpack(e.block().packedPosition());var at=new BlockPos(q.x(),q.y(),q.z());
                        int i=slot(at);
                        if(i>=0){
                            edits.add(new Edit(i,e.block().stateId(),wref[0].updateFlags()));
                            try{
                                var doc=disk.read(CENTER).orElseThrow();
                                check(block(doc,at)==e.block().stateId(),"durable before flags2 publication");
                                check(saved(doc,i).equals(row(i)),"physical skull row retained "+i);
                            }catch(IOException failure){throw new UncheckedIOException(failure);}
                        }
                        bref[0].changed(e,wref[0].updateFlags());
                    });wref[0]=world;world.bind(sim);
                    var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError("drops");}
                        public void event(BlockPos p,int id,int data){throw new AssertionError("level events");}
                        public void sound(BlockPos p,String id){throw new AssertionError("sound");}
                        public void blockChanged(BlockPos p){throw new AssertionError("fluid change");}
                        public void stockSound(BlockPos p,String id,float volume,float pitch){throw new AssertionError("stock sound");}
                    },new RandomGenerator(){public long nextLong(){throw new AssertionError("level RNG");}},1,2,false,false,false);
                    var blocks=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),fluids,512);
                    bref[0]=blocks;sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,age.get(),0);
                    var initialDoc=disk.read(CENTER).orElseThrow();
                    var projected=SavedChunkFeed.decodeStock(initialDoc,BOUNDS).packet().blockEntities();
                    check(projected.size()==COUNT,"all skull packet entities retained");
                    boolean powered=pass==0;
                    for(int i=0;i<COUNT;i++){
                        check(world.state(pos(i)).orElseThrow()==skull(i,!powered),"cold physical initial skull "+i);
                        check(world.blockEntity(pos(i)).orElseThrow().equals(row(i)),"actual cold skull row "+i);
                        expected.add(new Edit(i,skull(i,powered),2));
                        if(pass==0&&i==6){
                            disk.refuse=true;
                            try{world.replace(source(i),POWER,3);throw new AssertionError("expected powered skull refusal");}
                            catch(UncheckedIOException failure){check(failure.getCause().getMessage().contains("expected skull power refusal"),"specific failure");}
                            check(!disk.refuse&&edits.size()==expected.size()-1,"failed replacement not published");
                            check(block(disk.read(CENTER).orElseThrow(),pos(i))==skull(i,false),"unchanged physical skull before retry");
                            world.flush();world.flush();
                        }else check(world.replace(source(i),powered?POWER:0,3).isPresent(),"actual adjacent source "+i);
                        check(edits.equals(expected)&&world.state(pos(i)).orElseThrow()==skull(i,powered),"native flags2/facing/rotation "+i);
                        check(world.blockEntity(pos(i)).orElseThrow().equals(row(i)),"actual skull metadata after edge "+i);
                        // Real neutral held-cell mutations cause neighbor notices
                        // without changing the skull's incoming signal.
                        var neutral=(i&1)==0?pos(i).offset(1,0,0):pos(i).offset(0,-1,0);
                        check(world.replace(neutral,STONE,3).isPresent(),"neutral neighbor placed "+i);
                        check(world.replace(neutral,0,3).isPresent(),"neutral neighbor removed "+i);
                        check(edits.equals(expected),"unchanged powered state does not publish");
                    }
                    var finalDoc=disk.read(CENTER).orElseThrow();
                    check(SavedChunkFeed.decodeStock(finalDoc,BOUNDS).packet().blockEntities().equals(projected),"unchanged projected skull packet metadata");
                    age.incrementAndGet();sim.tickAt(true,age.get(),0);
                }
                var doc=disk.read(CENTER).orElseThrow();
                var saved=TICKS.read(CENTER,doc.tag());check(saved.blocks().isEmpty()&&saved.fluids().isEmpty(),"no fabricated skull queue");
                for(int i=0;i<COUNT;i++){
                    check(block(doc,pos(i))==skull(i,pass==0),"physical final skull power "+i);
                    check(saved(doc,i).equals(row(i)),"physical final skull metadata "+i);
                }
            }
            check(edits.size()==28,"exactly 28 flags2 skull edges");
        }finally{try(var fs=Files.walk(dir)){for(var f:fs.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
        System.out.println("14 stock floor/wall skull types: 28 durable flags2 power edges, 56 unchanged-power neighbor edits, exact rotation/facing/profile/sound metadata and packet projection, failed-write retry and Anvil reopen");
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
                    var rows=new ArrayList<Tag>();for(int i=0;i<COUNT;i++)rows.add(row(i));f.put("block_entities",new ListTag(10,rows));
                }
                doc=doc.withTag(new CompoundTag(f));write(doc);
            }
            var decoded=SavedChunkFeed.decodeStock(doc,BOUNDS);
            return Optional.of(new FreshStockLighting.Full(decoded.packet(),TICKS.read(p,doc.tag()),doc));
        }
        public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean ok)throws IOException{
            check(ok.get()&&Arrays.equals(read(p).orElseThrow().bytes(),before.bytes()),"physical owner compare and save");
            if(refuse&&p.equals(CENTER)&&block(after,pos(6))==skull(6,true)&&block(before,pos(6))==skull(6,false)){
                refuse=false;throw new IOException("expected skull power refusal");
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
