package calcite;
import calcite.runtime.*;
import calcite.world.*;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import java.nio.file.*;
import java.util.*;

public final class OnlineStockPregenTaskTest {
    static void check(boolean value,String why){if(!value)throw new AssertionError(why);}
    static CompoundTag read(Path file)throws Exception{
        return (CompoundTag)((CompoundTag)NbtCodec.readNamed(AnvilCompression.GZIP.decompress(Files.readAllBytes(file)),NbtCodec.DEFAULT_LIMITS).tag()).children().get("data");
    }
    public static void main(String[] args)throws Exception {
        var configured=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(configured==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var assets=Path.of(configured);var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var tmp=Files.createTempDirectory("online-stock-pregen-task");
        try{
            var root=tmp.resolve("world");StockWorldInitializer.createFlat(root,assets,42);
            var file=Files.createDirectories(root.resolve("data/calcite")).resolve("pregen.dat");
            var row=new CompoundTag(Map.of("dimension",new StringTag("minecraft:overworld"),"shape",new StringTag("square"),"pattern",new StringTag("region"),
                "center_x",new DoubleTag(8),"center_z",new DoubleTag(8),"radius",new DoubleTag(0),"radius_z",new DoubleTag(0),
                "passed",new LongTag(0),"spent",new LongTag(0),"paused",new ByteTag((byte)0)));
            var payload=new CompoundTag(Map.of("tasks",new ListTag(10,List.of(row))));
            Files.write(file,AnvilCompression.GZIP.compress(NbtCodec.writeNamed(new Named("",new CompoundTag(Map.of(
                    "DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION),"data",payload))))));
            try(var save=SavedWorldStart.open(root)){
                var factory=new OnlineWorldFactory(assets,registry,new LiveBlockPublications(),(where,edit)->{},()->false,true,false,dim->501L);
                try(var owner=factory.open(save)){
                    owner.bindEntityIds(StockProductionConstructorFixture.allocator(),12345L);owner.bindFunctionRunner(ignored->{});
                    for(int turn=0;turn<300&&!((ListTag)read(file).children().get("tasks")).elements().isEmpty();turn++){
                        owner.settleBeforeGlobalPhase();owner.tick();Thread.sleep(5);
                    }
                    check(((ListTag)read(file).children().get("tasks")).elements().isEmpty(),"real online factory did not run persisted task");
                }
            }
            var region=root.resolve("dimensions/minecraft/overworld/region");
            try(var mca=AnvilRegionFile.open(region,0,0,false)){
                check(mca.hasChunk(new ChunkPos(0,0)),"task no cold physical FULL");
            }
            System.out.println("actual OnlineWorldFactory persisted PREGEN restored, ticked, removed descriptor after real FULL");
        }finally{try(var files=Files.walk(tmp)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}}
    }
}
