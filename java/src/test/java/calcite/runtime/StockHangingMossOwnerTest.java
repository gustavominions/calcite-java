package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.game.PlayDiggingBinding;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Ordinary stock held moss column, exact tip and one-tick support cascade. */
public final class StockHangingMossOwnerTest {
    private static final String WORLD="minecraft:the_nether";
    private static final ChunkPos COLUMN=new ChunkPos(80,90);
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final int AIR=state("air"),STONE=state("stone"),KIND=state("pale_hanging_moss"),
            TIP=state("pale_hanging_moss","tip","true"),STEM=state("pale_hanging_moss","tip","false"),
            LEAVES=state("oak_leaves","persistent","true","distance","7","waterlogged","false"),
            TOP_SLAB=state("stone_slab","type","top","waterlogged","false"),HONEY=state("honey_block");
    private static final BlockPos A=at(2,2),B=at(6,2),C=at(10,2),D=at(2,10),E=at(6,10);
    private record Edit(BlockPos pos,int flags){}
    private static int state(String name,String... props){
        var p=new HashMap<String,Tag>();
        for(int i=0;i<props.length;i+=2)p.put(props[i],new StringTag(props[i+1]));
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+name),"properties",new CompoundTag(p))));
    }
    private static BlockPos at(int x,int z){return new BlockPos(COLUMN.x()*16+x,68,COLUMN.z()*16+z);}
    private static void check(boolean b,String why){if(!b)throw new AssertionError(why);}
    private static void put(LivePlayWorld world,BlockPos p,int s)throws Exception{
        if(world.state(p).orElseThrow()!=s)check(world.replace(p,s,3).isPresent(),"edit "+p);
    }
    private static void expected(LivePlayWorld world,BlockPos p,int s){
        int got=world.state(p).orElseThrow();check(got==s,"state "+p+": "+R.commandText(got)+" != "+R.commandText(s));
    }
    private static long events(List<LiveBlockPublications.Packet> packets,BlockPos pos,int old){
        byte[] wanted=PlayDiggingBinding.levelEvent(2001,pos,old,false);
        return packets.stream().filter(p->Arrays.equals(p.body(),wanted)).count();
    }
    private static void fixture(Path region,ChunkPos p)throws Exception{
        var doc=ChunkNbtDocument.createFull(p,0);var tags=new LinkedHashMap<>(doc.tag().children());
        tags.put("isLightOn",new ByteTag((byte)1));
        doc=doc.withTag(new CompoundTag(tags)).withSection(ChunkSectionNbt.create(4).withPalette(RuntimePalette.Kind.BLOCK_STATES,
                R.blockStates(),new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0)));
        try(var f=AnvilRegionFile.open(region,p.regionX(),p.regionZ(),true)){doc.writeTo(f,AnvilCompression.DEFLATE,1);}
    }
    private static void attach(LivePlayWorld w,BlockPos top,int support)throws Exception{
        put(w,top.offset(0,1,0),support);put(w,top,TIP);
    }
    public static void main(String[] args)throws Exception{
        String config=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(config==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var assets=Path.of(config);var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var facts=StockFluidFacts.open(assets.resolve("features.gz"));
        check(facts.sturdy(STONE,0)&&!facts.sturdy(LEAVES,0)&&facts.collisionFace(LEAVES,0)
                &&!facts.attachmentFace(TOP_SLAB,0)&&facts.sturdy(HONEY,0)&&!facts.collisionFace(HONEY,0),"native static attachment fixture");
        var temp=Files.createTempDirectory("stock-hanging-moss");
        try{
            var root=temp.resolve("world");StockWorldInitializer.createFlat(root,assets,42);
            var region=Files.createDirectories(root.resolve("dimensions/minecraft/the_nether/region"));
            for(int dx=-2;dx<=2;dx++)for(int dz=-2;dz<=2;dz++)fixture(region,new ChunkPos(COLUMN.x()+dx,COLUMN.z()+dz));
            try(var save=SavedWorldStart.open(root)){
                var pubs=new LiveBlockPublications();var published=new ArrayList<Edit>();var worldRef=new LivePlayWorld[1];
                var ctor=Class.forName("calcite.OnlineWorldFactory").getDeclaredConstructor(
                        Path.class,PinnedVanillaRegistrySnapshot.class,LiveBlockPublications.class,
                        java.util.function.BiConsumer.class,java.util.function.BooleanSupplier.class,boolean.class);
                ctor.setAccessible(true);
                var factory=(PreparedCohortService.TicketedWorldFactory)ctor.newInstance(assets,registry,pubs,
                        (java.util.function.BiConsumer<String,LiveChunkEditor.Edit>)(dim,edit)->{
                            if(edit.block()!=null&&worldRef[0]!=null){var p=calcite.world.BlockPos.unpack(edit.block().packedPosition());published.add(new Edit(new BlockPos(p.x(),p.y(),p.z()),worldRef[0].updateFlags()));}
                        },(java.util.function.BooleanSupplier)()->true,true);
                try(var owner=factory.open(save)){
                    owner.bindEntityIds(new AtomicInteger()::incrementAndGet);owner.bindFunctionRunner(ignored->{});
                    owner.stockGameRules().set("spawn_mobs",0);owner.stockGameRules().set("random_tick_speed",0);
                    var level=owner.level(WORLD);
                    level.restoreTickets(List.of(new TicketSavedData.Restored(COLUMN,new Ticket(Type.FORCED,31))));
                    level.settleBetweenTicks();
                    for(var p:level.fullDemand().stream().filter(p->Math.abs(p.x()-COLUMN.x())<=2&&Math.abs(p.z()-COLUMN.z())<=2).toList()){
                        long stop=System.nanoTime()+15_000_000_000L;
                        while(!level.available(p)){level.startWork(p,true);level.startWork(p,false);
                            if(System.nanoTime()>stop)throw new AssertionError("saved column load "+p);Thread.sleep(1);}
                    }
                    level.promoteWaitingBodies();level.settleBetweenTicks();owner.tick();
                    check(level.blocksTicking(COLUMN),"real held ticking body");
                    var world=owner.liveHooks(WORLD).orElseThrow().world();worldRef[0]=world;
                    var items=owner.liveItems(WORLD).orElseThrow();
                    var lower=A.offset(0,-1,0);
                    attach(world,A,STONE);published.clear();put(world,lower,TIP);
                    expected(world,A,STEM);expected(world,lower,TIP);
                    check(published.equals(List.of(new Edit(lower,3),new Edit(A,2))),"native ordered tip growth publication "+published);
                    published.clear();put(world,lower,AIR);expected(world,A,TIP);
                    check(published.equals(List.of(new Edit(lower,3),new Edit(A,2))),"native ordered tip restore publication "+published);
                    check(!world.hasBlockTick(KIND,A),"supported tip changes never schedule");
                    attach(world,B,STONE);put(world,B.offset(0,1,0),AIR);
                    check(world.hasBlockTick(KIND,B),"broken ceiling schedules one tick, not immediate removal");expected(world,B,TIP);
                    put(world,B.offset(0,1,0),HONEY);pubs.drain();owner.tick();
                    expected(world,B,TIP);
                    check(!world.hasBlockTick(KIND,B)&&events(pubs.drain(),B,TIP)==0,"sturdy-only honey ceiling rescues pending tick");
                    // Actual stock collision full but not sturdy full, so attachments survive.
                    attach(world,D,LEAVES);put(world,D.offset(1,0,0),STONE);expected(world,D,TIP);
                    check(!world.hasBlockTick(KIND,D),"collision-only leaves ceiling admits attachment");
                    // A top slab's bottom is neither sturdy nor a full collision face.
                    attach(world,E,TOP_SLAB);put(world,E.offset(1,0,0),STONE);
                    expected(world,E,TIP);check(world.hasBlockTick(KIND,E),"nonfull ceiling queued");
                    var mid=C.offset(0,-1,0);var bottom=C.offset(0,-2,0);
                    attach(world,C,STONE);put(world,mid,TIP);put(world,bottom,TIP);
                    expected(world,C,STEM);expected(world,mid,STEM);expected(world,bottom,TIP);
                    put(world,C.offset(0,1,0),AIR);
                    check(world.hasBlockTick(KIND,C)&&!world.hasBlockTick(KIND,mid)&&!world.hasBlockTick(KIND,bottom),"only unsupported top queues");
                    owner.stockGameRules().set("block_drops",1);pubs.drain();published.clear();owner.tick();
                    expected(world,C,AIR);expected(world,mid,STEM);expected(world,bottom,TIP);expected(world,E,AIR);
                    var effects=pubs.drain();
                    check(events(effects,C,STEM)==1&&events(effects,E,TIP)==1,"first physical break effects");
                    check(world.hasBlockTick(KIND,mid)&&!world.hasBlockTick(KIND,bottom),"second moss now queued");
                    check(published.contains(new Edit(C,3))&&published.contains(new Edit(E,3)),"physical flags3 natural break");
                    owner.tick();expected(world,mid,AIR);expected(world,bottom,TIP);
                    check(events(pubs.drain(),mid,STEM)==1&&world.hasBlockTick(KIND,bottom),"second tick cascade");
                    owner.stockGameRules().set("block_drops",0);
                    owner.tick();expected(world,bottom,AIR);
                    check(events(pubs.drain(),bottom,TIP)==1&&!world.hasBlockTick(KIND,bottom),"third tick cascade completes");
                    // Actual native loot table demands shears or silk touch, neither on a natural break.
                    check(items.views().isEmpty(),"natural pale hanging moss drops nothing");
                }
            }
            try(var f=AnvilRegionFile.openReadOnly(region,COLUMN.regionX(),COLUMN.regionZ())){
                var doc=ChunkNbtDocument.readFrom(f,COLUMN).orElseThrow();
                var palette=doc.section(4).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates()).orElseThrow();
                for(var p:List.of(A,B,D))check(palette.get(p.x()&15,p.y()&15,p.z()&15)==TIP,"cold held tip "+p);
                for(var p:List.of(C,C.offset(0,-1,0),C.offset(0,-2,0),E))check(palette.get(p.x()&15,p.y()&15,p.z()&15)==AIR,"cold natural removal "+p);
            }
            var entities=new ItemEntityAnvil(root.resolve("dimensions/minecraft/the_nether/entities")).read(COLUMN);
            check(entities.entities().isEmpty(),"physical native empty no-tool drops");
            System.out.println("stock hanging moss: two ordered tip updates, sturdy-only honey rescued pending tick, collision-only ceiling retained, four exact break events incl one-cell-per-tick cascade, physical Anvil and no-tool loot");
        }finally{try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
