package calcite.world;

import calcite.config.OrderedProperties;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.CompoundTag;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Objects;

/** Source-configured stock preset decoding plus actual metadata and passive cold reads. */
public final class StockConfiguredPresetCaseTest {
    private static final Path SETTINGS=Path.of("data/minecraft/world_gen_settings.dat");
    private static final String RESOURCE="/calcite/runtime/stock-configured-preset-case-source.tsv";
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static byte[] encoded(CompoundTag settings)throws IOException{
        return NbtCodec.writeNamed(new NbtCodec.Named("",settings));
    }
    private static CompoundTag readSettings(Path root)throws IOException{
        return (CompoundTag)((CompoundTag)WorldTimeFiles.document(WorldTimeFiles.Image.capture(root.resolve(SETTINGS))).tag())
                .children().get("data");
    }
    private static OrderedProperties configured(String type){
        return OrderedProperties.parse("level-type="+type+"\nlevel-seed=99\ngenerate-structures=false\ngenerator-settings={}\n");
    }
    private static void refuseConfig(OrderedProperties p,Path assets,VerifiedVanillaBundle bundle)throws IOException{
        try {StockCreationProperties.decode(p,false,assets,bundle);}
        catch(IOException expected){return;}
        throw new AssertionError("foreign preset admitted");
    }

    private static void physical(Path root,Path assets,VerifiedVanillaBundle bundle,OrderedProperties props,
                                 boolean bonus,long seed,byte[] expected)throws Exception{
        StockWorldInitializer.createFromProperties(root,assets,props,bonus,bundle);
        Path settings=root.resolve(SETTINGS),level=root.resolve("level.dat");
        byte[] firstSettings=Files.readAllBytes(settings),firstLevel=Files.readAllBytes(level);
        FileTime settingsTime=Files.getLastModifiedTime(settings),levelTime=Files.getLastModifiedTime(level);
        check(readSettings(root).equals(NbtCodec.readNamed(expected,NbtCodec.DEFAULT_LIMITS).tag()),
                "metadata world settings");
        check(!LevelDatFile.readCurrent(root).initialized(),"metadata-only first phase");
        // Do not progress spawn or run a network listener: the ordinary
        // exclusive loader opens the existing authoritative settings only.
        for(int i=0;i<2;i++){
            try(var start=SavedWorldStart.openForStockStartup(root,null,null,0)){
                check(start.commandSeed()==seed,"cold authoritative seed");
                check(!start.metadata().initialized(),"cold first phase");
            }
        }
        try{
            StockWorldInitializer.createFromProperties(root,assets,configured("MINECRAFT:NORMAL"),false,bundle);
            throw new AssertionError("existing level was treated as new");
        }catch(IOException expectedFailure){}
        check(Arrays.equals(firstSettings,Files.readAllBytes(settings))&&settingsTime.equals(Files.getLastModifiedTime(settings)),
                "existing settings replaced");
        check(Arrays.equals(firstLevel,Files.readAllBytes(level))&&levelTime.equals(Files.getLastModifiedTime(level)),
                "existing level replaced");
    }
    public static void main(String[] args)throws Exception{
        Path assets=Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_PLAY_ASSETS")));
        var bundle=VerifiedVanillaBundle.open(assets.resolve("server-26.4.1.jar"));
        Path tmp=Files.createTempDirectory("stock-configured-case");
        var prior=Locale.getDefault();
        int rows=0,physical=0,nativeBytes=0,rawMatches=0;
        try{
            // A default-locale lower-case would also select the wrong
            // generator for the ASCII I in the authenticated built-in names.
            Locale.setDefault(Locale.forLanguageTag("tr-TR"));
            String text;
            try(var stream=Objects.requireNonNull(StockConfiguredPresetCaseTest.class.getResourceAsStream(RESOURCE))){
                text=new String(stream.readAllBytes(),StandardCharsets.UTF_8);
            }
            for(String line:text.lines().toList()){
                String[] f=line.split("\t",-1);
                check(f.length==7,"native row width");
                int preset=Integer.parseInt(f[0]),style=Integer.parseInt(f[1]);
                byte[] propertyBytes=HexFormat.of().parseHex(f[2]);
                var p=OrderedProperties.decode(propertyBytes).properties();
                long seed=Long.parseLong(f[4]);boolean bonus=f[5].equals("1");
                byte[] expected=HexFormat.of().parseHex(f[6]);
                var spec=StockCreationProperties.decode(p,bonus,assets,bundle);
                check(spec.seed()==seed,"configured seed "+preset+"/"+style);
                check(spec.settings().equals(NbtCodec.readNamed(expected,NbtCodec.DEFAULT_LIMITS).tag()),
                        "native exact typed settings "+preset+"/"+style+" "+f[3]);
                // The pre-existing derived preset builder has different
                // compound insertion order. The actual values must agree
                // for all seven; normal/default flat already emit native
                // raw tag order and must keep doing so.
                if(Arrays.equals(encoded(spec.settings()),expected))rawMatches++;
                else check(preset>=2,"raw native normal/flat order changed");
                rows++;nativeBytes+=expected.length;
                if(style==1){
                    physical(tmp.resolve("preset-"+preset),assets,bundle,p,bonus,seed,expected);
                    physical++;
                }
            }
            check(rows==28&&physical==7&&rawMatches>=8,"fixture coverage");
            // Existing unsupported policy names must not accidentally enter
            // the native stock case path. Unknown still takes normal; a
            // well-formed non-stock namespace is still refused.
            var unknown=StockCreationProperties.decode(configured("unknown_preset"),false,assets,bundle);
            var regular=StockCreationProperties.decode(configured("normal"),false,assets,bundle);
            check(unknown.settings().equals(regular.settings()),"unknown fallback changed");
            var invalid=StockCreationProperties.decode(configured("not a preset"),false,assets,bundle);
            check(invalid.settings().equals(regular.settings()),"invalid fallback changed");
            refuseConfig(configured("other:flat"),assets,bundle);
            System.out.println("configured preset native "+rows+" exact source rows, "+nativeBytes
                    +" native bytes decoded, "+rawMatches+" exact raw rows, "+physical+" real initial metadata pairs, "+(physical*2)
                    +" cold ordinary opens and unchanged existing-level/unknown/pack controls");
        }finally{
            Locale.setDefault(prior);
            try(var paths=Files.walk(tmp)){for(var f:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}
        }
    }
}
