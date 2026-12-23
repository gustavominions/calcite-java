package calcite.runtime;
import calcite.game.BlockPos;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

public final class StockLeafDecayTest {
    private static final String WORLD="minecraft:overworld";
    private static final ChunkPos COLUMN=new ChunkPos(80,90);
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static int leaf(int distance,boolean persistent,boolean wet){
        return REG.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:oak_leaves"),
                "properties",new CompoundTag(Map.of("distance",new StringTag(Integer.toString(distance)),
                        "persistent",new StringTag(Boolean.toString(persistent)),
                        "waterlogged",new StringTag(Boolean.toString(wet)))))));
    }
    private static BlockPos at(int x,int z){return new BlockPos(COLUMN.x()*16+x,64,COLUMN.z()*16+z);}
    private static final class Zero extends Random{
        int words,doubles;
        @Override protected int next(int bits){words++;return 0;}
        @Override public double nextDouble(){doubles++;return super.nextDouble();}
    }
    public static void main(String[] args)throws Exception{
        String config=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(config==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var assets=Path.of(config);
        var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var temp=Files.createTempDirectory("stock-leaf-decay");
        try{
            Path root=temp.resolve("world");
            StockWorldInitializer.createFlat(root,assets,42);
            Path terrain=root.resolve("dimensions/minecraft/overworld/region");
            var doc=ChunkNbtDocument.createFull(COLUMN,-4);
            var fields=new LinkedHashMap<>(doc.tag().children());fields.put("isLightOn",new ByteTag((byte)1));
            doc=doc.withTag(new CompoundTag(fields));
            var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),0);
            int dry=leaf(7,false,false),wet=leaf(7,false,true),persistent=leaf(7,true,false),supported=leaf(6,false,false);
            palette.set(2,0,2,dry);palette.set(6,0,2,wet);palette.set(10,0,2,persistent);palette.set(14,0,2,supported);
            var suppressedLeaves=new ArrayList<BlockPos>();
            for(int z=6;z<=15;z+=3)for(int x=1;x<=13;x+=3){palette.set(x,0,z,dry);suppressedLeaves.add(at(x,z));}
            doc=doc.withSection(ChunkSectionNbt.create(4).withPalette(palette.kind(),REG.blockStates(),palette));
            try(var region=AnvilRegionFile.open(terrain,COLUMN.regionX(),COLUMN.regionZ(),true)){doc.writeTo(region,AnvilCompression.DEFLATE,1);}
            int water=REG.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:water"),"properties",new CompoundTag(Map.of("level",new StringTag("0"))))));
            try(var save=SavedWorldStart.open(root)){
                var events=new LiveBlockPublications();
                // Test-only bridge to the package-private production factory.
                var ctor=Class.forName("calcite.OnlineWorldFactory").getDeclaredConstructor(
                        Path.class,PinnedVanillaRegistrySnapshot.class,LiveBlockPublications.class,
                        java.util.function.BiConsumer.class,java.util.function.BooleanSupplier.class,boolean.class);
                ctor.setAccessible(true);
                var factory=(PreparedCohortService.TicketedWorldFactory)ctor.newInstance(assets,registry,events,
                        (java.util.function.BiConsumer<String,LiveChunkEditor.Edit>)(dim,edit)->{},
                        (java.util.function.BooleanSupplier)()->true,true);
                try(var owner=factory.open(save)){
                    owner.bindEntityIds(new AtomicInteger()::incrementAndGet);
                    var level=owner.level(WORLD);
                    try(var hold=level.holdSpawn(COLUMN)){
                        long stop=System.nanoTime()+30_000_000_000L;
                        while(!level.available(COLUMN)){
                            level.settleBetweenTicks();level.startWork(COLUMN,true);level.startWork(COLUMN,false);
                            if(System.nanoTime()>stop)throw new AssertionError("held leaf chunk did not arrive");
                            Thread.sleep(1);
                        }
                        var live=owner.liveHooks(WORLD).orElseThrow();
                        var world=live.world();var rng=new Zero();
                        live.randomTick(at(10,2),rng);live.randomTick(at(14,2),rng);
                        if(rng.words!=0||world.state(at(10,2)).orElseThrow()!=persistent||world.state(at(14,2)).orElseThrow()!=supported)
                            throw new AssertionError("non-decaying leaves changed");
                        live.randomTick(at(2,2),rng);live.randomTick(at(6,2),rng);
                        if(world.state(at(2,2)).orElseThrow()!=0||world.state(at(6,2)).orElseThrow()!=water)
                            throw new AssertionError("stock dry/wet leaf decay failed");
                        var items=owner.liveItems(WORLD).orElseThrow();
                        var count=items.views().size();
                        if(count<=0)throw new AssertionError("native ordinary leaf loot missing");
                        owner.stockGameRules().set("block_drops",0);
                        var suppressed=new Zero();
                        for(var pos:suppressedLeaves){
                            live.randomTick(pos,suppressed);
                            if(world.state(pos).orElseThrow()!=0)throw new AssertionError("suppressed leaf edit skipped");
                        }
                        if(items.views().size()!=count||suppressed.doubles==0||suppressed.doubles%3!=0)
                            throw new AssertionError("suppressed decay emitted items or invalid position draws: "+suppressed.doubles);
                    }
                }
            }
            try(var reopened=AnvilRegionFile.openReadOnly(terrain,COLUMN.regionX(),COLUMN.regionZ())){
                var saved=ChunkNbtDocument.read(reopened.read(COLUMN).orElseThrow());
                var p=saved.section(4).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates()).orElseThrow();
                if(p.get(2,0,2)!=0||p.get(6,0,2)!=water)throw new AssertionError("leaf state not durable");
                for(var pos:suppressedLeaves)if(p.get(pos.x()&15,0,pos.z()&15)!=0)throw new AssertionError("suppressed leaf not durable");
            }
            var items=new ItemEntityAnvil(root.resolve("dimensions/minecraft/overworld/entities")).read(COLUMN);
            if(items.entities().isEmpty())throw new AssertionError("leaf drops did not survive owner close");
            System.out.println("stock dry and waterlogged leaf decay, ordinary and suppressed drops, saved terrain and entities");
        }finally{try(var walk=Files.walk(temp)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
