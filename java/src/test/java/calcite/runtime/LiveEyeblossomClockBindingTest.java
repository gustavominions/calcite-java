package calcite.runtime;

import calcite.game.BlockPos;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

public final class LiveEyeblossomClockBindingTest {
    private static final List<String> WORLDS=List.of("minecraft:overworld","minecraft:the_nether","minecraft:the_end");
    private static final ChunkPos COLUMN=new ChunkPos(80,90);
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final int CLOSED=state("potted_closed_eyeblossom"),OPEN=state("potted_open_eyeblossom");
    private static final class Four extends Random{
        int left;
        Four(int count){left=count;}
        @Override protected int next(int bits){throw new AssertionError("unexpected random draw");}
        @Override public double nextDouble(){check(left>0,"unexpected particle draw");left--;return .5;}
        void done(){check(left==0,"unconsumed clock-driven particle draws");}
    }
    private static int state(String name){return R.blockStates().decode(new StringTag("minecraft:"+name));}
    private static final BlockPos FLOWER=new BlockPos(COLUMN.x()*16+4,64,COLUMN.z()*16+4);
    private static void check(boolean ok,String msg){if(!ok)throw new AssertionError(msg);}
    private static void expected(LivePlayWorld world,int s){check(world.state(FLOWER).orElseThrow()==s,"flower state "+R.commandText(world.state(FLOWER).orElseThrow()));}
    private static Path terrain(Path root,String name){return root.resolve("dimensions/minecraft/"+name.substring(10)+"/region");}
    private static void fixture(Path root,String dim)throws Exception{
        var dir=Files.createDirectories(terrain(root,dim));var doc=ChunkNbtDocument.createFull(COLUMN,dim.equals(WORLDS.getFirst())?-4:0);
        var fields=new LinkedHashMap<>(doc.tag().children());fields.put("isLightOn",new ByteTag((byte)1));
        doc=doc.withTag(new CompoundTag(fields));
        var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
        palette.set(4,0,4,CLOSED);
        var section=ChunkSectionNbt.create(4).withPalette(palette.kind(),R.blockStates(),palette);
        doc=doc.withSection(section);
        try(var region=AnvilRegionFile.open(dir,COLUMN.regionX(),COLUMN.regionZ(),true)){
            doc.writeTo(region,AnvilCompression.DEFLATE,1);
        }
    }
    private static void tick(LiveSimulationHooks live,int draws){
        var r=new Four(draws);live.randomTick(FLOWER,r);r.done();
    }
    private static void clock(PreparedCohortService.TicketedWorld owner,int t)throws Exception{
        owner.changeClock("minecraft:overworld",false,t);
    }
    private static void checkClock(PreparedCohortService.TicketedWorld owner,String dim)throws Exception{
        var level=owner.level(dim);
        try(var hold=level.holdSpawn(COLUMN)){
            long stop=System.nanoTime()+30_000_000_000L;
            while(!level.available(COLUMN)){
                level.settleBetweenTicks();level.startWork(COLUMN,true);level.startWork(COLUMN,false);
                if(System.nanoTime()>stop)throw new AssertionError("held flower chunk did not arrive: "+dim);
                Thread.sleep(1);
            }
            var live=owner.liveHooks(dim).orElseThrow();var world=live.world();
            boolean overworld=dim.equals(WORLDS.getFirst());
            clock(owner,12599);tick(live,0);expected(world,CLOSED);
            clock(owner,12600);tick(live,overworld?4:0);expected(world,overworld?OPEN:CLOSED);
            clock(owner,23400);tick(live,0);expected(world,overworld?OPEN:CLOSED);
            clock(owner,23401);tick(live,overworld?4:0);expected(world,CLOSED);
            clock(owner,12600);tick(live,overworld?4:0);expected(world,overworld?OPEN:CLOSED);
        }
    }
    public static void main(String[] args)throws Exception{
        String config=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(config==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var assets=Path.of(config);
        var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var temp=Files.createTempDirectory("eyeblossom-clock-binding");
        try{
            var root=temp.resolve("world");StockWorldInitializer.createFlat(root,assets,42);
            for(String dim:WORLDS)fixture(root,dim);
            try(var save=SavedWorldStart.open(root)){
                var pubs=new LiveBlockPublications();
                var ctor=Class.forName("calcite.OnlineWorldFactory").getDeclaredConstructor(
                        Path.class,PinnedVanillaRegistrySnapshot.class,LiveBlockPublications.class,
                        java.util.function.BiConsumer.class,java.util.function.BooleanSupplier.class,boolean.class);
                ctor.setAccessible(true);
                var factory=(PreparedCohortService.TicketedWorldFactory)ctor.newInstance(assets,registry,pubs,
                        (java.util.function.BiConsumer<String,LiveChunkEditor.Edit>)(dim,edit)->{},
                        (java.util.function.BooleanSupplier)()->true,true);
                try(var owner=factory.open(save)){
                    owner.bindEntityIds(new AtomicInteger()::incrementAndGet);
                    for(String dim:WORLDS)checkClock(owner,dim);
                }
            }
            for(String dim:WORLDS){
                try(var reopened=AnvilRegionFile.openReadOnly(terrain(root,dim),COLUMN.regionX(),COLUMN.regionZ())){
                    var doc=ChunkNbtDocument.read(reopened.read(COLUMN).orElseThrow());
                    var palette=doc.section(4).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates()).orElseThrow();
                    check(palette.get(4,0,4)==(dim.equals(WORLDS.getFirst())?OPEN:CLOSED),"saved clock-driven flower "+dim);
                }
            }
            System.out.println("production factory realm clock binding: day boundaries switch potted Overworld, Nether/End default remain, physical Anvil reopen");
        }finally{try(var walk=Files.walk(temp)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
