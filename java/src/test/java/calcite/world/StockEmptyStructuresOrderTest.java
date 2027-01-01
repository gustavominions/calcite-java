package calcite.world;

import calcite.test.StandaloneSkip;
import calcite.wire.NbtCodec.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;

/** Exact native empty structures order in both real fresh FULL factories.
 * Run A and B in independent fresh JVMs and compare the output files, not
 * semantic NBT equality (compound field iteration is observable on disk). */
public final class StockEmptyStructuresOrderTest {
    private static final ChunkPos AT=new ChunkPos(3,1);
    private static StockWorldGeneration generator(Path assets)throws Exception{
        var bundle=VerifiedVanillaBundle.open(assets.resolve("server-26.4.1.jar"));
        var structures=new StockWorldGeneration.Structures(StructureAssets.open(assets.resolve("structures.gz"),bundle),
                JigsawPools.openStock(bundle),StockStructureTemplates.open(bundle));
        String dim="minecraft:overworld";
        var source=new CompoundTag(Map.of("type",new StringTag("minecraft:multi_noise"),"preset",new StringTag(dim)));
        var gen=new CompoundTag(Map.of("type",new StringTag("minecraft:noise"),"settings",new StringTag(dim),"biome_source",source));
        var stem=new CompoundTag(Map.of("type",new StringTag(dim),"generator",gen));
        var settings=new CompoundTag(Map.of("seed",new LongTag(0),"generate_structures",new ByteTag((byte)0),
                "dimensions",new CompoundTag(Map.of(dim,stem))));
        return StockWorldGeneration.open(settings,dim,SurfaceAssets.open(assets.resolve("surface.json.gz")),
                CarverAssets.open(assets.resolve("carvers.json.gz")),assets.resolve("features.gz"),structures);
    }
    private static String sha(byte[] raw)throws Exception{
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(raw));
    }
    public static void main(String[] args)throws Exception{
        if(args.length<2||args.length>3||!Set.of("A","B").contains(args[0])
                ||args.length==3&&!Set.of("starts","References").contains(args[2]))
            throw new IllegalArgumentException("A|B output-directory [required-control-first]");
        var control=List.copyOf(Map.of("starts",1,"References",2).keySet());
        if(args.length==3&&!control.getFirst().equals(args[2])){
            // A fresh process did not obtain the requested immutable-map
            // order. No heavy generation was executed; the caller must not
            // count this as a successful witness.
            System.err.println("different Map.of control order "+control);System.exit(77);
        }
        String env=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(env==null){StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var src=generator(Path.of(env));var cohort=args[0].equals("A")?src.begin(AT):src.beginOrdinaryFresh(AT);
        int steps=0;while(cohort.advance())steps++;
        if(steps!=(args[0].equals("A")?319:344))throw new AssertionError("wrong real cohort steps");
        var cols=cohort.take().orElseThrow();
        if(!List.copyOf(cols.get(AT).structures().children().keySet()).equals(List.of("References","starts")))
            throw new AssertionError("non-native empty structures order");
        byte[] unlit=FreshStockLighting.parkManagedGeneratedFull(cols.get(AT),0).bytes();
        try(var in=Objects.requireNonNull(StockEmptyStructuresOrderTest.class.getResourceAsStream("native-managed-generated-full.nbt"))){
            if(!Arrays.equals(unlit,in.readAllBytes()))throw new AssertionError("native unlit FULL changed");
        }
        var full=FreshStockLighting.finish(AT,cols,true,SavedChunkTicks.stockOwner(),42L);
        byte[] raw=full.document().bytes(),packet=full.full().packet().encode();
        if(!sha(raw).equals("8f7c813486204ce407d7065ac4b5a6caf7dba818a5cd86c25df894932ef222e0")
                ||!sha(packet).equals("48233205dd9ce4bb17dfd3c50cc25b9995e17618b121ed051c7dbaaf709c9013"))
            throw new AssertionError("lit FULL or packet changed: "+sha(raw)+" / "+sha(packet));
        Path out=Path.of(args[1]);Files.createDirectories(out);
        Files.write(out.resolve("full.nbt"),raw);Files.write(out.resolve("packet.bin"),packet);
        try(var region=AnvilRegionFile.open(out,AT.regionX(),AT.regionZ(),true)){
            region.write(AT,raw,AnvilCompression.DEFLATE,42);
        }
        try(var region=AnvilRegionFile.openReadOnly(out,AT.regionX(),AT.regionZ())){
            if(!Arrays.equals(raw,region.read(AT).orElseThrow()))throw new AssertionError("cold lit FULL differs");
        }
        System.out.println(args[0]+" fresh JVM Map.of control "+control
                +"; native unlit "+unlit.length+" exact, lit "+raw.length+" "+sha(raw)+", packet "+packet.length+" "+sha(packet)+", cold exact");
    }
}
