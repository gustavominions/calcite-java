package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ScheduledBlockTicks;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.game.MovementShapeCatalog;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.random.RandomGenerator;

/** Native source-selected random tick, exact level random state, held physical stage and publication flags. */
public final class StockSaplingGrowthOwnerTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final BlockPos AT=new BlockPos(8,5,8);
    private static final int AIR=s("air"),DIRT=s("dirt");
    private static final String[] NAMES={"air","oak_sapling","spruce_sapling","birch_sapling","jungle_sapling",
            "acacia_sapling","cherry_sapling","dark_oak_sapling","pale_oak_sapling","poplar_sapling","mangrove_propagule"};
    private record Row(int which,int stage,int light,long seed,int after,int edits,int flags,long raw){}
    private record Edit(BlockPos pos,int state,int flags){}
    private static List<Row> nativeRows()throws IOException{
        try(var input=Objects.requireNonNull(StockSaplingGrowthOwnerTest.class.getResourceAsStream("stock-sapling-growth-native.tsv"))){
            var rows=new ArrayList<Row>();
            for(var line:new String(input.readAllBytes(),StandardCharsets.UTF_8).split("\n")){
                var f=Arrays.stream(line.split("\t")).mapToLong(Long::parseLong).toArray();
                rows.add(new Row((int)f[0],(int)f[1],(int)f[2],f[3],(int)f[4],(int)f[5],(int)f[6],f[7]));
            }
            return rows;
        }
    }
    private static int s(String id){return BlockStateSyntax.parse(R,id,false).state();}
    private static int initial(Row r,boolean wet){
        String n=NAMES[r.which];
        if(r.which!=10)return s(n+"[stage="+r.stage+"]");
        boolean hanging=r.stage>=2;
        int age=r.stage==3?3:0;
        return s(n+"[age="+age+",hanging="+hanging+",stage=0,waterlogged="+wet+"]");
    }
    private static int result(Row r,boolean wet){
        String n=NAMES[r.which];int prop=r.after%10;
        if(r.which!=10)return s(n+"[stage="+prop+"]");
        boolean hanging=prop>=5;
        return s(n+"[age="+(hanging?prop-5:0)+",hanging="+hanging+",stage="+(hanging?0:prop)+",waterlogged="+wet+"]");
    }
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static void same(Object x,Object y,String why){check(Objects.equals(x,y),why+": "+x+" != "+y);}
    private static void put(LivePlayWorld w,BlockPos p,int s)throws IOException{
        if(w.state(p).orElseThrow()!=s)check(w.replace(p,s,2).isPresent(),"put "+p);
    }
    public static void main(String[] args)throws Exception{
        var rows=nativeRows();same(1792,rows.size(),"reference rows");
        var root=Files.createTempDirectory("stock-sapling-growth");
        int total=0,edits=0,stage=0,matureNoTree=0,states=0;
        try{
            for(int light=0;light<4;light++){
                boolean sky=light==1||light==2;int darken=light==2?7:0;
                int selectedLight=light;
                var disk=new Columns(Files.createDirectory(root.resolve(""+light)),sky);
                var trace=new ArrayList<Edit>();var ref=new LivePlayWorld[1];var blockRef=new LiveBlockUpdates[1];var tickRef=new LiveRandomBlockTicks[1];var selected=new ArrayList<BlockPos>();
                try(var level=new TicketedStockLevel(2,1,disk,p->{throw new AssertionError("generation");},new Immediate(),sky,TICKS,()->0L,disk.bounds);
                    var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),new TicketedStockSimulation.Hooks(){
                        public void block(ScheduledBlockTicks.Owned t){}public void fluid(ScheduledBlockTicks.Owned t){}
                        public void save(BlockPos.ChunkPos at,SavedChunkTicks.Queues q,long t){}
                        public void randomTick(BlockPos p,RandomGenerator random){selected.add(p);tickRef[0].tick(p,random);}
                    })){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(CENTER,new Ticket(Type.FORCED,31))));
                    for(var p:level.fullDemand()){level.startWork(p,true);level.startWork(p,false);}
                    level.promoteWaitingBodies();level.settleBetweenTicks();
                    var world=new LivePlayWorld(level,sky,e->{
                        var p=calcite.world.BlockPos.unpack(e.block().packedPosition());
                        trace.add(new Edit(new BlockPos(p.x(),p.y(),p.z()),e.block().stateId(),ref[0].updateFlags()));
                        blockRef[0].changed(e,ref[0].updateFlags());
                    });ref[0]=world;world.bind(sim);
                    var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError("drop");}
                        public void event(BlockPos p,int id,int data){throw new AssertionError("event");}
                        public void sound(BlockPos p,String id){throw new AssertionError("sound");}
                        public void blockChanged(BlockPos p){throw new AssertionError("unexpected event");}
                    },new StockLevelRandom(0),1,2,false,false,false);
                    blockRef[0]=new LiveBlockUpdates(world,R::blockTypeId,fluids,512);
                    var tick=new LiveRandomBlockTicks(level,world,fluids,sky);tick.bindStockSaplingGrowth();
                    tick.environment(p->false,()->darken,p->{throw new AssertionError("pushup");});tickRef[0]=tick;
                    put(world,AT.offset(0,-1,0),DIRT);
                    if(light==3)put(world,AT.offset(1,1,0),s("soul_lantern"));
                    for(var row:rows)if(row.light==selectedLight){
                        // State-by-state source witness. Alternate the actual
                        // waterlogged property for propagules; it must survive stage edits.
                        boolean wet=row.which==10&&(row.seed&1L)!=0L;int before=initial(row,wet),next=result(row,wet);
                        if(row.which==10&&row.stage>=2)put(world,AT.offset(0,1,0),s("mangrove_leaves[persistent=true]"));
                        else put(world,AT.offset(0,1,0),AIR);
                        put(world,AT,before);trace.clear();
                        int block=world.light(AT.offset(0,1,0),false),open=sky?world.light(AT.offset(0,1,0),true)-darken:0;
                        if(row.which!=10)check(Math.max(block,open)>=9==(light==1||light==3),"fixture brightness "+light+" "+block+" "+open);
                        var r=new StockLevelRandom(row.seed);tick.tick(AT,r);
                        same(row.raw,r.snapshot().seed(),"native level entropy "+row);
                        same(next,world.state(AT).orElseThrow(),"native state "+row);
                        same(row.edits==0?List.of():List.of(new Edit(AT,next,row.flags)),trace,"native write flags "+row);
                        if(row.edits>0){
                            var doc=disk.read(CENTER).orElseThrow();var palette=doc.section(0).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates()).orElseThrow();
                            same(next,palette.get(AT.x(),AT.y(),AT.z()),"cold physical stage "+row);edits++;if(row.flags==260)stage++;
                        }
                        if(row.stage==1)matureNoTree++;
                        total++;
                    }
                    // A production-shaped simulation turn must select the actual
                    // block position from the independent blockRandom LCG.
                    put(world,AT,AIR);put(world,AT.offset(0,1,0),AIR);
                    sim.bindRandomTicks(()->0,new StockLevelRandom(0));sim.tickAt(false,0,0);
                    var chunks=new ArrayList<>(sim.tickingNow());check(chunks.stream().anyMatch(p->p.x()==0&&p.z()==0),"center ticking");
                    long seed=-1;BlockPos picked=null;long expectedSeed=-1;
                    for(int candidate=1;candidate<100000;candidate++){
                        var expected=new calcite.world.WorldgenRandom.Legacy(candidate);boolean noPrecipitation=true;
                        BlockPos q=null;int blockRandom=candidate;
                        for(var c:chunks){
                            if(expected.nextInt(48)==0){noPrecipitation=false;break;}
                            if(c.x()==0&&c.z()==0){
                                blockRandom=blockRandom*3+1013904223;int bits=blockRandom>>2;
                                int x=bits&15,y=(bits>>16)&15,z=(bits>>8)&15;
                                if(x<2||x>13||z<2||z>13||y<2||y>13||expected.nextInt(7)!=0){noPrecipitation=false;break;}
                                q=new BlockPos(x,y,z);
                            }
                        }
                        if(noPrecipitation&&q!=null){seed=candidate;picked=q;expectedSeed=expected.rawSeed();break;}
                    }
                    check(seed>=0,"find selected propagule seed");
                    int propagule=s("mangrove_propagule[age=4,hanging=false,stage=0,waterlogged=false]");
                    int grown=s("mangrove_propagule[age=4,hanging=false,stage=1,waterlogged=false]");
                    put(world,picked.offset(0,-1,0),DIRT);put(world,picked,propagule);
                    var source=new StockLevelRandom(seed);sim.bindRandomTicks(()->1,source);selected.clear();trace.clear();
                    sim.tickAt(true,1,0);same(List.of(picked),selected,"selected real block random tick");
                    same(List.of(new Edit(picked,grown,260)),trace,"top-level tick stage edit");
                    same(expectedSeed,source.snapshot().seed(),"whole selected turn RNG");
                    var cold=disk.read(CENTER).orElseThrow().section(0).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates()).orElseThrow();
                    same(grown,cold.get(picked.x(),picked.y(),picked.z()),"cold top-level stage");
                    // Wholly supported stage-0 states include every hanging=false
                    // age/water combination of mangrove, not just its default.
                    for(int age=0;age<=4;age++)for(boolean wet:new boolean[]{false,true}){
                        int before=s("mangrove_propagule[age="+age+",hanging=false,stage=0,waterlogged="+wet+"]");
                        int expected=s("mangrove_propagule[age="+age+",hanging=false,stage=1,waterlogged="+wet+"]");
                        same(expected,LiveSaplingGrowth.next(before),"complete standing state projection");states++;
                    }
                }
                var doc=disk.read(CENTER).orElseThrow();
                check(doc.section(0).isPresent(),"reopen actual Anvil");
            }
            same(rows.size(),total,"all native source rows");
            System.out.println(total+" native source-selected sapling cuts, "+edits+" physical exact writes ("+stage+" stage260), "+matureNoTree+" mature no-tree decisions, "+states+" standing mangrove state projections; four selected simulator turns; cold Anvil");
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
    private static final class Columns implements TicketedStockChunks.Storage{
        final Path dir;final boolean sky;final SavedChunkFeed.Dimension bounds;
        Columns(Path dir,boolean sky){this.dir=dir;this.sky=sky;bounds=new SavedChunkFeed.Dimension(0,1,sky);}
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
                var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),AIR);
                var section=ChunkSectionNbt.create(0).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),palette);
                if(sky)section=section.withLight(true,new NibbleLayer(15));
                doc=doc.withSection(section);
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
