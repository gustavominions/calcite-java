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
            var rowFields=new LinkedHashMap<String,Tag>();
            rowFields.put("paused",new ByteTag((byte)1));rowFields.put("spent",new LongTag(125));rowFields.put("passed",new LongTag(0));
            rowFields.put("radius_z",new DoubleTag(0));rowFields.put("radius",new DoubleTag(0));rowFields.put("center_z",new DoubleTag(8));
            rowFields.put("center_x",new DoubleTag(8));rowFields.put("pattern",new StringTag("region"));
            rowFields.put("shape",new StringTag("square"));rowFields.put("dimension",new StringTag("minecraft:overworld"));
            var row=new CompoundTag(rowFields);
            var payload=new CompoundTag(Map.of("tasks",new ListTag(10,List.of(row))));
            var envelope=new HashMap<String,Tag>();envelope.put("data",payload);envelope.put("DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION));
            Files.write(file,AnvilCompression.GZIP.compress(NbtCodec.writeNamed(new Named("",new CompoundTag(envelope)))));
            try(var save=SavedWorldStart.open(root)){
                var factory=new OnlineWorldFactory(assets,registry,new LiveBlockPublications(),(where,edit)->{},()->false,true,false,dim->501L);
                factory.ordinaryPregenCadence(true);
                try(var owner=factory.open(save)){
                    owner.bindEntityIds(StockProductionConstructorFixture.allocator(),12345L);owner.bindFunctionRunner(ignored->{});
                    byte[] original=Files.readAllBytes(file);
                    owner.bringAutosaveForward(1);check(owner.completedTick(6000),"actual autosave absent");
                    check(!Arrays.equals(original,Files.readAllBytes(file)),"real autosave did not persist touched paused task");
                    check(read(file).equals(payload),"actual autosave changed canonical paused source values");
                    var lines=owner.localStockPregen("pregen continue");
                    check(lines.getFirst().startsWith("Carrying on with pregen"),"existing local continue unavailable");
                    for(int turn=0;turn<300&&!((ListTag)read(file).children().get("tasks")).elements().isEmpty();turn++){
                        owner.settleBeforeGlobalPhase();owner.tick();Thread.sleep(5);
                    }
                    var terminal=(ListTag)read(file).children().get("tasks");
                    check(terminal.elements().isEmpty()&&terminal.elementType()==0,"real online factory did not publish native terminal task");
                }
            }
            var region=root.resolve("dimensions/minecraft/overworld/region");
            try(var mca=AnvilRegionFile.open(region,0,0,false)){
                check(mca.hasChunk(new ChunkPos(0,0)),"task no cold physical FULL");
            }
            System.out.println("actual OnlineWorldFactory persisted paused PREGEN: native autosave, existing continue, terminal descriptor after real FULL");
        }finally{try(var files=Files.walk(tmp)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}}
    }
}
