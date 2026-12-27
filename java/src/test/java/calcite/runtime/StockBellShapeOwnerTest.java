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

/** Real held BellBlock shape publications and physical stock block entities. */
public final class StockBellShapeOwnerTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,2,false);
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final String[] ATTACH={"floor","ceiling","single_wall","double_wall"};
    private static final Direction[] FACING={Direction.NORTH,Direction.SOUTH,Direction.WEST,Direction.EAST};
    private static final int STONE=state("stone"),AIR=state("air"),SLAB=state("stone_slab","type","bottom"),
            FENCE=state("oak_fence"),GATE=state("oak_fence_gate"),POWER=state("redstone_block");
    private static int state(String name,String... kv){
        var f=new LinkedHashMap<String,Tag>();for(int i=0;i<kv.length;i+=2)f.put(kv[i],new StringTag(kv[i+1]));
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+name),"properties",new CompoundTag(f))));
    }
    private static int bell(int attachment,Direction facing,boolean power){
        return state("bell","attachment",ATTACH[attachment],"facing",facing.name().toLowerCase(Locale.ROOT),"powered",""+power);
    }
    private static BlockPos at(int i){int k=i%8;return new BlockPos(3+6*(k%2),4+6*(i/8),2+3*(k/2));}
    private static CompoundTag row(BlockPos p){
        return new CompoundTag(Map.of("id",new StringTag("minecraft:bell"),"x",new IntTag(p.x()),"y",new IntTag(p.y()),"z",new IntTag(p.z())));
    }
    private static void check(boolean v,String why){if(!v)throw new AssertionError(why);}
    private static void eq(Object a,Object b){check(Objects.equals(a,b),a+" != "+b);}
    private static final Map<BlockPos,Integer> INITIAL=new LinkedHashMap<>();
    private static final List<Tag> ROWS=new ArrayList<>();
    static{
        for(int i=0;i<32;i++){
            int attach=i/8;var facing=FACING[(i/2)%4];var p=at(i);boolean powered=(i&1)!=0;
            INITIAL.put(p,bell(attach,facing,powered));ROWS.add(row(p));
            var support=attach==0?Direction.DOWN:attach==1?Direction.UP:facing;
            INITIAL.put(support.move(p),STONE);
            if(attach==3)INITIAL.put(support.opposite().move(p),STONE);
            // Powered states have an actual independent signal, preventing
            // the later discovered native BellBlock neighbor owner from falling.
            if(powered)INITIAL.put((attach==1?Direction.DOWN:Direction.UP).move(p),POWER);
        }
    }
    private static void matrix(){
        int cases=0;var states=new HashSet<Integer>();
        for(int a=0;a<4;a++)for(var f:FACING)for(boolean power:new boolean[]{false,true}){
            int s=bell(a,f,power);states.add(s);check(StockBellShape.handles(s),"pinned BellBlock owner");
            for(var d:Direction.values())for(int survive=-1;survive<=1;survive++)for(int sturdy=-1;sturdy<=1;sturdy++){
                int support=(a==0?Direction.DOWN:a==1?Direction.UP:f).ordinal();
                int expected=s;
                if(a!=3&&d.ordinal()==support&&survive==0)expected=AIR;
                else if(!(a!=3&&d.ordinal()==support&&survive<0)&&f.ordinal()/2==d.ordinal()/2){
                    if(a==3&&sturdy==0)expected=bell(2,d.opposite(),power);
                    if(a==2&&d.ordinal()==(support^1)&&sturdy==1)expected=bell(3,f,power);
                }
                int sv=survive,st=sturdy,attachment=a;var survivalReads=new AtomicInteger();var sturdyReads=new AtomicInteger();
                int got=StockBellShape.updated(s,d.ordinal(),()->{
                    check(attachment!=3&&d.ordinal()==support,"native survival only notified support");survivalReads.incrementAndGet();return sv;
                },face->{
                    check(face==(attachment==3?d.ordinal():f.ordinal()),"native selected full face");
                    sturdyReads.incrementAndGet();return st;
                });
                eq(got,expected);check(survivalReads.get()<=1&&sturdyReads.get()<=1,"bounded branch reads");cases++;
            }
        }
        eq(states.size(),32);eq(cases,1728);
    }
    private static final BlockPos GUARD=new BlockPos(13,28,13);
    private static final CompoundTag GUARD_ROW;
    static{
        INITIAL.put(GUARD,bell(0,Direction.NORTH,false));INITIAL.put(Direction.DOWN.move(GUARD),STONE);
        var fields=new LinkedHashMap<>(row(GUARD).children());fields.put("CustomName",new StringTag("opaque bell owner"));
        GUARD_ROW=new CompoundTag(fields);ROWS.add(GUARD_ROW);
    }
    private record Edit(BlockPos pos,int state,int flags){}
    private static void put(LivePlayWorld w,BlockPos p,int s)throws IOException{
        if(w.state(p).orElseThrow()!=s)check(w.replace(p,s,3).isPresent(),"held edit "+p);
    }
    public static void main(String[] args)throws Exception{
        matrix();String assets=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(assets==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS/features.gz");return;}
        var facts=StockFluidFacts.open(Path.of(assets).resolve("features.gz"));
        check(facts.centerSupport(FENCE,Direction.DOWN.ordinal())&&!facts.sturdy(FENCE,Direction.DOWN.ordinal()),"center-only ceiling fixture");
        check(!facts.sturdy(SLAB,Direction.UP.ordinal()),"bottom slab lacks full upper support");
        var dir=Files.createTempDirectory("stock-bell-shape");var disk=new Columns(dir);
        var expected=new LinkedHashMap<BlockPos,Integer>();var removals=new ArrayList<BlockPos>();
        try{
            for(int pass=0;pass<2;pass++){
                var bref=new LiveBlockUpdates[1];var wref=new LivePlayWorld[1];var edits=new ArrayList<Edit>();var effects=new ArrayList<BlockPos>();
                try(var level=new TicketedStockLevel(2,1,disk,p->{throw new AssertionError("generation");},new Immediate(),false,TICKS,()->0L,BOUNDS);
                    var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),
                    new TicketedStockSimulation.Hooks(){
                        public void block(calcite.game.ScheduledBlockTicks.Owned t){throw new AssertionError("bell shape tick");}
                        public void fluid(calcite.game.ScheduledBlockTicks.Owned t){throw new AssertionError("bell fluid tick");}
                        public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long time)throws IOException{wref[0].saveTicks(p,q,time,TICKS);}
                    },()->0L)){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(COL,new Ticket(Type.FORCED,31))));
                    for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);
                    level.promoteWaitingBodies();level.settleBetweenTicks();
                    var world=new LivePlayWorld(level,false,e->{
                        if(e.block()==null)return;
                        var q=calcite.world.BlockPos.unpack(e.block().packedPosition());var p=new BlockPos(q.x(),q.y(),q.z());
                        edits.add(new Edit(p,e.block().stateId(),wref[0].updateFlags()));bref[0].changed(e,wref[0].updateFlags());
                    });wref[0]=world;world.bind(sim);
                    var random=new Random(0);var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),facts,new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError("unexpected drops route");}
                        public void event(BlockPos p,int id,int old){eq(id,2001);check(StockBellShape.handles(old),"bell old state");effects.add(p);}
                        public void sound(BlockPos p,String id){throw new AssertionError("bell not ringing in this shape");}
                        public void blockChanged(BlockPos p){throw new AssertionError("fluid");}
                    },random,1,2,false,false,false);
                    var blocks=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),fluids,512);bref[0]=blocks;
                    // Exercise the actual natural-removal routing and physical
                    // block entity state owner; the independent loot calculator
                    // is not mocked as a native loot comparison.
                    blocks.naturalPlantRemoval((p,old,next,r)->{
                        check(StockBellShape.handles(old)&&next==AIR&&world.state(p).orElseThrow()==old,"native air removal");
                        try{var saved=world.blockEntity(p);if(saved.isEmpty()||!world.canRemoveBellShape(p)||
                                    world.removeBellShape(p,saved.get()).isEmpty())return false;removals.add(p);return true;}
                        catch(IOException ex){throw new UncheckedIOException(ex);}
                    });
                    sim.bindRandomTicks(()->0,random);sim.tickAt(false,0,0);
                    for(int i=0;i<32;i++){
                        int attach=i/8;var facing=FACING[(i/2)%4];var p=at(i);boolean powered=(i&1)!=0;
                        if(pass==1){
                            int wanted=expected.get(p);eq(world.state(p).orElseThrow(),wanted);
                            eq(world.blockEntity(p),wanted==AIR?Optional.empty():Optional.of(row(p)));continue;
                        }
                        int current=bell(attach,facing,powered);eq(world.state(p).orElseThrow(),current);eq(world.blockEntity(p).orElseThrow(),row(p));
                        check(world.replace(p,AIR,3).isEmpty(),"ordinary generic deletion remains unavailable");
                        var side=facing.ordinal()<4?Direction.WEST:Direction.NORTH;
                        edits.clear();put(world,side.move(p),STONE);eq(edits,List.of(new Edit(side.move(p),STONE,3)));
                        if(attach==0){
                            if(!powered){put(world,Direction.DOWN.move(p),SLAB);current=AIR;}
                        }else if(attach==1){
                            edits.clear();put(world,Direction.UP.move(p),FENCE);eq(world.state(p).orElseThrow(),current);
                            check(world.blockEntity(p).orElseThrow().equals(row(p)),"center-only ceiling");
                            if(!powered){put(world,Direction.UP.move(p),GATE);current=AIR;}
                        }else if(attach==2){
                            var added=facing.opposite().move(p);edits.clear();put(world,added,STONE);
                            current=bell(3,facing,powered);
                            eq(edits,List.of(new Edit(added,STONE,3),new Edit(p,current,2)));
                            eq(world.blockEntity(p).orElseThrow(),row(p));
                            edits.clear();put(world,added,AIR);current=bell(2,facing,powered);
                            eq(edits,List.of(new Edit(added,AIR,3),new Edit(p,current,2)));
                            if(!powered){put(world,facing.move(p),AIR);current=AIR;}
                        }else{
                            var removedSide=facing.move(p);edits.clear();put(world,removedSide,AIR);
                            current=bell(2,facing.opposite(),powered);
                            eq(edits,List.of(new Edit(removedSide,AIR,3),new Edit(p,current,2)));
                            eq(world.blockEntity(p).orElseThrow(),row(p));
                            edits.clear();put(world,removedSide,STONE);current=bell(3,facing.opposite(),powered);
                            eq(edits,List.of(new Edit(removedSide,STONE,3),new Edit(p,current,2)));
                            if(!powered){
                                put(world,facing.opposite().move(p),AIR);put(world,facing.move(p),AIR);current=AIR;
                            }
                        }
                        expected.put(p,current);eq(world.state(p).orElseThrow(),current);
                        eq(world.blockEntity(p),current==AIR?Optional.empty():Optional.of(row(p)));
                    }
                    if(pass==0){
                        put(world,Direction.DOWN.move(GUARD),AIR);
                        check(!world.canRemoveBellShape(GUARD)&&world.removeBellShape(GUARD,GUARD_ROW).isEmpty(),"opaque bell row refuses dedicated removal");
                        eq(removals.size(),16);eq(effects,removals);
                    }
                    eq(world.state(GUARD).orElseThrow(),bell(0,Direction.NORTH,false));eq(world.blockEntity(GUARD).orElseThrow(),GUARD_ROW);
                }
                var persisted=disk.read(COL).orElseThrow();
                var decoded=SavedChunkFeed.decodeStock(persisted,BOUNDS);
                for(var e:expected.entrySet())eq(decoded.world().block(e.getKey().x(),e.getKey().y(),e.getKey().z()),e.getValue());
                eq(((ListTag)persisted.tag().children().get("block_entities")).elements().size(),17);
                var ticks=TICKS.read(COL,persisted.tag());check(ticks.blocks().isEmpty()&&ticks.fluids().isEmpty(),"no shape tick");
            }
        }finally{try(var fs=Files.walk(dir)){for(var f:fs.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
        System.out.println("stock bell: 1728 source-rule/refusal rows across 32 states, 32 held placements, reciprocal flags2 wall conversions, full floor/center ceiling distinction, 16 natural removal routes, 16 retained canonical block entities + opaque refused row on cold Anvil reopen");
    }
    private static final class Columns implements TicketedStockChunks.Storage {
        private final Path dir;
        Columns(Path dir){this.dir=dir;}
        Optional<ChunkNbtDocument> read(ChunkPos p)throws IOException{
            try(var f=AnvilRegionFile.openReadOnly(dir,p.regionX(),p.regionZ())){return ChunkNbtDocument.readFrom(f,p);}
            catch(NoSuchFileException e){return Optional.empty();}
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
                    if(p.equals(COL))for(var e:INITIAL.entrySet()){
                        var at=e.getKey();if((at.y()>>4)==y)palette.set(at.x(),at.y()&15,at.z(),e.getValue());
                    }
                    doc=doc.withSection(ChunkSectionNbt.create(y).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),palette));
                }
                var tags=new LinkedHashMap<>(doc.tag().children());tags.put("isLightOn",new ByteTag((byte)1));
                if(p.equals(COL))tags.put("block_entities",new ListTag(10,ROWS));
                doc=doc.withTag(new CompoundTag(tags));write(doc);
            }
            var d=SavedChunkFeed.decodeStock(doc,BOUNDS);
            return Optional.of(new FreshStockLighting.Full(d.packet(),TICKS.read(p,doc.tag()),doc));
        }
        public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean permit)throws IOException{
            check(permit.get()&&Arrays.equals(read(p).orElseThrow().bytes(),before.bytes()),"real Anvil compare");write(after);
        }
        public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos p,FreshStockLighting.Generated g,AtomicBoolean permit){throw new AssertionError("generation");}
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
