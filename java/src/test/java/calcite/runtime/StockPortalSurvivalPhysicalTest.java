package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.game.FlowingFluid.Direction;
import calcite.game.PlayDiggingBinding;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import static calcite.runtime.StockPortalSurvivalNativeTest.eq;

/** Actual stock factory, authored empty portal loot and saved local shape collapse. No portal creation/travel. */
public final class StockPortalSurvivalPhysicalTest {
    private static final String DIM="minecraft:the_nether";
    private static final ChunkPos CENTER=new ChunkPos(80,90);
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final int X=StockPortalSurvivalNativeTest.X,Z=StockPortalSurvivalNativeTest.Z,
            FRAME=StockPortalSurvivalNativeTest.FRAME,STONE=StockPortalSurvivalNativeTest.STONE,AIR=0;
    private record Frame(BlockPos root,int width,int height,boolean axisX){
        BlockPos p(int col,int dy){return root.offset(axisX?col:0,dy,axisX?0:col);}
        int state(){return axisX?X:Z;}
        List<BlockPos> inside(){
            var cells=new ArrayList<BlockPos>();for(int y=0;y<height;y++)for(int col=0;col<width;col++)cells.add(p(col,y));
            return cells;
        }
        void seed(Map<BlockPos,Integer> cells){
            for(var p:inside())cells.put(p,state());
            for(int col=0;col<width;col++){cells.put(p(col,-1),FRAME);cells.put(p(col,height),FRAME);}
            for(int y=0;y<height;y++){cells.put(p(-1,y),FRAME);cells.put(p(width,y),FRAME);}
        }
    }
    private record Edit(BlockPos p,int state,int flags){}
    private static void check(boolean ok,String note){if(!ok)throw new AssertionError(note);}
    private static BlockPos at(int x,int z){return new BlockPos(CENTER.x()*16+x,64,CENTER.z()*16+z);}
    private static void fixture(Path region,Map<BlockPos,Integer> cells)throws Exception{
        // Actual saved stock FULL cells before opening the real factory. The
        // test never creates portal blocks through a player/command path.
        for(int cx=-2;cx<=2;cx++)for(int cz=-2;cz<=2;cz++){
            var p=new ChunkPos(CENTER.x()+cx,CENTER.z()+cz);
            var doc=ChunkNbtDocument.createFull(p,0);
            var tags=new LinkedHashMap<>(doc.tag().children());tags.put("isLightOn",new ByteTag((byte)1));doc=doc.withTag(new CompoundTag(tags));
            for(int section=3;section<=4;section++){
                var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),AIR);
                for(var entry:cells.entrySet()){
                    var q=entry.getKey();
                    if((q.x()>>4)==p.x()&&(q.z()>>4)==p.z()&&(q.y()>>4)==section)
                        palette.set(q.x()&15,q.y()&15,q.z()&15,entry.getValue());
                }
                doc=doc.withSection(ChunkSectionNbt.create(section).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),palette));
            }
            try(var f=AnvilRegionFile.open(region,p.regionX(),p.regionZ(),true)){doc.writeTo(f,AnvilCompression.DEFLATE,1);}
        }
    }
    private static void loaded(TicketedStockLevel level)throws Exception{
        level.restoreTickets(List.of(new TicketSavedData.Restored(CENTER,new Ticket(Type.FORCED,31))));
        level.settleBetweenTicks();
        for(var p:level.fullDemand().stream().filter(at->Math.abs(at.x()-CENTER.x())<=2&&Math.abs(at.z()-CENTER.z())<=2).toList()){
            long end=System.nanoTime()+30_000_000_000L;
            while(!level.available(p)){
                level.startWork(p,true);level.startWork(p,false);level.settleBetweenTicks();
                if(System.nanoTime()>end)throw new AssertionError("saved portal fixture "+p);
                Thread.sleep(1);
            }
        }
        level.promoteWaitingBodies();level.settleBetweenTicks();
    }
    private static boolean event(List<LiveBlockPublications.Packet> packets,BlockPos pos,int state){
        byte[] expected=PlayDiggingBinding.levelEvent(2001,pos,state,false);
        return packets.stream().anyMatch(p->Arrays.equals(p.body(),expected));
    }
    private static void collapse(Frame frame,LivePlayWorld world,LiveBlockPublications pubs,List<Edit> edits,Map<BlockPos,Integer> cells)throws Exception{
        for(var p:frame.inside())eq(frame.state(),world.state(p).orElseThrow());
        var broken=frame.p(-1,0);eq(FRAME,world.state(broken).orElseThrow());
        edits.clear();pubs.drain();
        check(world.replace(broken,AIR,3).isPresent(),"actual frame support removal");
        eq(AIR,world.state(broken).orElseThrow());
        var expected=new HashSet<Edit>();expected.add(new Edit(broken,AIR,3));cells.put(broken,AIR);
        for(var p:frame.inside()){
            eq(AIR,world.state(p).orElseThrow());expected.add(new Edit(p,AIR,3));cells.put(p,AIR);
        }
        eq(expected,new HashSet<>(edits));eq(expected.size(),edits.size());eq(new Edit(broken,AIR,3),edits.getFirst());
        var feedback=pubs.drain();
        for(var p:frame.inside())check(event(feedback,p,frame.state()),"ordinary committed break event "+p);
    }
    public static void main(String[] args)throws Exception{
        var assets=Path.of(args[0]);var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var temp=Files.createTempDirectory("stock-portal-survival");
        var keep=new Frame(at(2,2),2,3,true);
        var brokenX=new Frame(at(8,6),2,3,true);
        var brokenZ=new Frame(at(12,14),3,4,false);
        var cells=new LinkedHashMap<BlockPos,Integer>();
        keep.seed(cells);brokenX.seed(cells);brokenZ.seed(cells);
        try{
            var root=temp.resolve("world");StockWorldInitializer.createFlat(root,assets,42);
            var region=Files.createDirectories(root.resolve("dimensions/minecraft/the_nether/region"));fixture(region,cells);
            try(var save=SavedWorldStart.open(root)){
                var pubs=new LiveBlockPublications();var edits=new ArrayList<Edit>();var worldRef=new LivePlayWorld[1];
                var ctor=Class.forName("calcite.OnlineWorldFactory").getDeclaredConstructor(
                        Path.class,PinnedVanillaRegistrySnapshot.class,LiveBlockPublications.class,
                        java.util.function.BiConsumer.class,java.util.function.BooleanSupplier.class,boolean.class);
                ctor.setAccessible(true);
                var factory=(PreparedCohortService.TicketedWorldFactory)ctor.newInstance(assets,registry,pubs,
                        (java.util.function.BiConsumer<String,LiveChunkEditor.Edit>)(dim,edit)->{
                            if(edit.block()!=null&&worldRef[0]!=null&&dim.equals(DIM)){
                                var p=calcite.world.BlockPos.unpack(edit.block().packedPosition());
                                edits.add(new Edit(new BlockPos(p.x(),p.y(),p.z()),edit.block().stateId(),worldRef[0].updateFlags()));
                            }
                        },(java.util.function.BooleanSupplier)()->true,true);
                try(var owner=factory.open(save)){
                    owner.bindEntityIds(new AtomicInteger()::incrementAndGet);owner.bindFunctionRunner(ignored->{});
                    owner.stockGameRules().set("random_tick_speed",0);owner.stockGameRules().set("spawn_mobs",0);
                    owner.stockGameRules().set("block_drops",1); // prove actual authored empty portal loot
                    var level=owner.level(DIM);loaded(level);owner.tick();
                    var live=owner.liveHooks(DIM).orElseThrow();var world=live.world();worldRef[0]=world;
                    var items=owner.liveItems(DIM).orElseThrow();int prior=items.views().size();
                    check(live.blocks().needsShape(X)&&live.blocks().needsShape(Z),"stock factory portal shape owner bound");
                    for(var p:keep.inside())eq(X,world.state(p).orElseThrow());
                    edits.clear();pubs.drain();
                    // Intact in-plane frame validation and off-plane real edit.
                    live.blocks().shape(X,keep.root(),Direction.DOWN,FRAME,2,511);eq(List.of(),edits);
                    var outside=keep.root().offset(0,0,-1);
                    check(world.replace(outside,STONE,3).isPresent(),"actual off-plane edit");
                    eq(List.of(new Edit(outside,STONE,3)),edits);cells.put(outside,STONE);
                    for(var p:keep.inside())eq(X,world.state(p).orElseThrow());
                    pubs.drain();edits.clear();
                    var unheld=new BlockPos(100_000,64,100_000);
                    eq(false,level.available(new ChunkPos(unheld.x()>>4,unheld.z()>>4)));
                    live.blocks().shape(X,unheld,Direction.DOWN,FRAME,2,511);
                    eq(false,level.available(new ChunkPos(unheld.x()>>4,unheld.z()>>4)));eq(List.of(),edits);
                    collapse(brokenX,world,pubs,edits,cells);collapse(brokenZ,world,pubs,edits,cells);
                    eq(prior,items.views().size());
                    for(var p:keep.inside())eq(X,world.state(p).orElseThrow());
                }
            }
            var chunks=new HashSet<ChunkPos>();
            for(var p:cells.keySet())chunks.add(new ChunkPos(p.x()>>4,p.z()>>4));
            int cold=0;
            for(var p:chunks)try(var f=AnvilRegionFile.openReadOnly(region,p.regionX(),p.regionZ())){
                var doc=ChunkNbtDocument.readFrom(f,p).orElseThrow();
                for(int section=3;section<=4;section++){
                    var palette=doc.section(section).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates()).orElseThrow();
                    for(int y=0;y<16;y++)for(int z=0;z<16;z++)for(int x=0;x<16;x++)
                        eq(cells.getOrDefault(new BlockPos(p.x()*16+x,section*16+y,p.z()*16+z),AIR),palette.get(x,y,z));
                    cold+=4096;
                }
            }
            System.out.println("actual stock portal: intact frame, off-plane publication, unheld refusal, two broken frames ("+
                    (brokenX.inside().size()+brokenZ.inside().size())+" flags3 collapse+committed feedback), cross-column, no item drops, "+cold+" exact cold Anvil cells");
        }finally{try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
