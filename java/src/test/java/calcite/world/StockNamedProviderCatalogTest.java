package calcite.world;

import calcite.test.StandaloneSkip;
import calcite.wire.NbtCodec.*;
import calcite.world.FeatureRegion.Pos;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;

/** Original named provider identities and actual stock configured, nested,
 * decoration and feature-pool owners; no global or selected-graph sharing. */
public final class StockNamedProviderCatalogTest {
    private static final NoiseTerrain.Level SMALL=new NoiseTerrain.Level(0,32),LEVEL=new NoiseTerrain.Level(0,96);
    private static final CarverProviders.Bounds BOUNDS=new CarverProviders.Bounds(0,32,0);
    private static final String[] BLOCKS={"air","dirt","grass_block","stone","bedrock","podzol","moss_block","water","oak_log","mud"};
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static String next(BufferedReader in)throws IOException{return Objects.requireNonNull(in.readLine(),"native provider trace ended early");}
    private static boolean permits(FeatureProviders providers,Object raw){
        try{providers.read(raw);return true;}catch(IllegalArgumentException refusal){return false;}
    }
    private static FeatureRegion region(FeatureFacts facts,SurfaceAssets surface,String biome,NoiseTerrain.Level level,int ground,long seed){
        var flat=new FlatWorldSettings(List.of(new FlatWorldSettings.Layer(1,"minecraft:bedrock"),
                new FlatWorldSettings.Layer(ground-1,"minecraft:dirt"),new FlatWorldSettings.Layer(1,"minecraft:grass_block")),biome,List.of(),true,false);
        var chunks=new ArrayList<FeatureRegion.Chunk>();
        for(int i=0;i<9;i++)chunks.add(new FeatureRegion.Chunk(flat.terrain(level,true)));
        return FeatureRegion.withRetainedBiomes(0,0,facts,chunks,seed,(x,y,z)->biome,surface,0,level.height());
    }
    private static FeatureRegion context(FeatureFacts facts,SurfaceAssets surface){
        var w=region(facts,surface,"minecraft:plains",SMALL,2,0L);
        for(int i=0;i<64;i++)w.set(new Pos(2+i%8,10,2+i/8),SurfaceAssets.state("minecraft:"+BLOCKS[i%10]),2);
        return w;
    }
    private static void nativeCatalog(FeatureFacts facts,SurfaceAssets surface)throws Exception{
        var stock=new StockFeatureCatalog(facts,BOUNDS);var named=stock.providers();
        var ids=new HashMap<String,Integer>();var objects=new HashMap<String,FeatureProviders.Provider>();
        var different=Collections.newSetFromMap(new IdentityHashMap<FeatureProviders.Provider,Boolean>());
        var w=context(facts,surface);int features=0,refs=0,samples=0;
        try(var in=new BufferedReader(new InputStreamReader(Objects.requireNonNull(
                StockNamedProviderCatalogTest.class.getResourceAsStream("/calcite/world/native-stock-named-provider-catalog.tsv")),StandardCharsets.US_ASCII))){
            for(String line;(line=in.readLine())!=null;){
                var row=line.split("\\|");
                switch(row[0]){
                    case "feature" -> {
                        PlacedBlockFeature.withStockCatalog(Map.of("feature","minecraft:"+row[1],"placement",List.of()),stock);
                        features++;
                    }
                    case "ref" ->{
                        String key=row[1];int nativeId=Integer.parseInt(row[2]);
                        check(named.hasNamed(key),"configured feature did not populate actual stock table: "+key);
                        var prior=ids.putIfAbsent(key,nativeId);check(prior==null||prior==nativeId,"native reference changed identity");
                        int count=named.namedCount();
                        var value=named.read(key);
                        check(value==named.read("minecraft:"+key)&&named.namedCount()==count,"stock name alias or repeat recompiled");
                        var earlier=objects.putIfAbsent(key,value);
                        check(earlier==null?different.add(value):earlier==value,"stock named identity mismatch");
                        refs++;
                    }
                    case "direct-distinct" -> {
                        var fixed=Map.of("id","minecraft:stone");
                        int count=named.namedCount();
                        check(named.read(fixed)!=named.read(fixed)&&named.namedCount()==count,"direct provider was interned");
                    }
                    case "provider" ->{
                        String key=row[1];check(ids.get(key)==Integer.parseInt(row[2]),"native provider index");
                        var provider=named.read(key);var r=WorldgenRandom.legacy(4821);
                        for(int i=0;i<64;i++){
                            int x=2+i%8,z=2+i/8,y=10;
                            int state=provider.get(w,r,new Pos(x,y,z));String expected=x+"|"+y+"|"+z+"|"+state;
                            check(next(in).equals(expected),"native stock provider context "+key+" "+expected);samples++;
                        }
                        check(next(in).equals("rng|"+r.nextLong()),"native provider RNG tail "+key);
                    }
                    default -> throw new AssertionError("unrecognized native row "+line);
                }
            }
        }
        check(features==11&&objects.size()==8&&named.namedCount()==8&&samples==512,"named provider coverage");
        var other=new StockFeatureCatalog(facts,BOUNDS);
        for(var e:objects.entrySet())check(other.providers().read(e.getKey())!=e.getValue(),"provider crossed owner scope");
        var isolated=new FeatureProviders(facts,new FeaturePredicates(facts,BOUNDS));
        check(isolated.read("soil_beneath_tree")!=isolated.read("soil_beneath_tree")&&isolated.namedCount()==0,"noncatalog owner behavior changed");
        Object chain="minecraft:soil_beneath_tree";
        for(int i=0;i<=50;i++){
            check(permits(named,chain)==permits(isolated,chain),"cached name bypassed provider depth limit at "+i);
            chain=Map.of("type","minecraft:copy_properties","source",chain);
        }
        int count=named.namedCount();
        check(!permits(named,"missing_provider")&&named.namedCount()==count,"failed reference entered table");
        System.out.printf(Locale.ROOT,"%d native configured source features, %d native repeated references, eight independent stock named providers, %d exact states + RNG tails%n",features,refs,samples);
    }
    private static StructureStarts.Piece flowerPiece(){
        var fields=new HashMap<String,Tag>();
        fields.put("PosX",new IntTag(8));fields.put("PosY",new IntTag(40));fields.put("PosZ",new IntTag(8));
        fields.put("rotation",new StringTag("NONE"));fields.put("pool_element",new CompoundTag(Map.of(
                "element_type",new StringTag("minecraft:feature_pool_element"),"feature",new StringTag("minecraft:flower_plain"))));
        return new StructureStarts.Piece("minecraft:jigsaw",new StructureStarts.Box(8,40,8,8,40,8),-1,0,fields);
    }
    private static byte[] physical(FeatureFacts facts,SurfaceAssets surface,String biome,Path folder,long seed,boolean verifyCatalog,boolean nativePlan)throws Exception{
        var w=region(facts,surface,biome,LEVEL,39,seed);
        if(nativePlan)w.withNativePlacementPlan();
        var source=ClimateBiomeSource.read(Map.of("type","minecraft:fixed","biome",biome));
        var bounds=new CarverProviders.Bounds(0,96,0);
        var decorator=new StockDecorator(facts,source,new ClimateRouter("minecraft:overworld",seed),bounds);
        decorator.place(w,0,0,seed,Set.of(biome),step->{});
        // The same ordinary feature-pool path shares the matching stock
        // catalog without extending structure or placed-feature admission.
        if(verifyCatalog){
            var table=decorator.catalog().providers();check(table.namedCount()>0,"stock decorator never used its catalog");
            var once=table.read("minecraft:flower_plain");int count=table.namedCount();
            var flower=PlacedBlockFeature.withStockCatalog("minecraft:flower_plain",decorator.catalog());
            int placedBefore=decorator.catalog().placedCount(),configuredBefore=decorator.catalog().featureCount();
            new StructureTemplatePlacement(null,facts,w,0,0,decorator.catalog()).place(flowerPiece(),WorldgenRandom.legacy(932),new Pos(8,40,8));
            check(table.read("flower_plain")==once&&table.namedCount()==count,"structure owner duplicated the catalog provider");
            check(PlacedBlockFeature.withStockCatalog("flower_plain",decorator.catalog())==flower
                    &&decorator.catalog().placedCount()==placedBefore&&decorator.catalog().featureCount()==configuredBefore,
                    "structure owner duplicated named placed/configured plans");
            var alien=new StockFeatureCatalog(facts,new CarverProviders.Bounds(0,64,0));
            new StructureTemplatePlacement(null,facts,w,0,0,alien).place(flowerPiece(),WorldgenRandom.legacy(932),new Pos(8,40,8));
            check(alien.providers().namedCount()==0,"mismatched context received a named provider");
        }else{
            new StructureTemplatePlacement(null,facts,w,0,0).place(flowerPiece(),WorldgenRandom.legacy(932),new Pos(8,40,8));
            new StructureTemplatePlacement(null,facts,w,0,0).place(flowerPiece(),WorldgenRandom.legacy(932),new Pos(8,40,8));
        }
        var center=new ChunkPos(0,0);
        var registry=REG.biomes();
        var quart=new RuntimePalette(RuntimePalette.Kind.NOISE_BIOMES,registry.size(),registry.decode(new StringTag(biome)));
        var quarts=Collections.nCopies(6,quart);var columns=new HashMap<ChunkPos,FreshStockDecoration.Column>();
        for(var at:FeatureDependencyPlan.window(center,1)){
            var near=new HashMap<ChunkPos,List<RuntimePalette>>();
            for(var p:FeatureDependencyPlan.window(at,1))near.put(p,quarts);
            var c=w.chunk(at.x()<<4,at.z()<<4);
            var prepared=FeatureRegion.handoffPrepared(at,c,seed,near);
            var noStructures=new CompoundTag(Map.of("starts",new CompoundTag(Map.of()),"References",new CompoundTag(Map.of())));
            columns.put(at,new FreshStockDecoration.Column(prepared.terrain(),prepared.ticks(),noStructures,
                    FeatureRegion.blockEntityTags(c),FeatureRegion.entityTags(at,c),c.savedPois()));
        }
        var body=FreshStockLighting.finish(center,columns,true,SavedChunkTicks.stockOwner(),0);
        var bytes=body.document().bytes();
        try(var file=AnvilRegionFile.open(folder,0,0,true)){body.document().writeTo(file,AnvilCompression.DEFLATE,19);file.force();}
        try(var file=AnvilRegionFile.openReadOnly(folder,0,0)){
            var actual=file.read(center).orElseThrow();check(Arrays.equals(actual,bytes),"cold stock catalog FULL");
            check(Arrays.equals(SavedTerrainColumns.blocks(ChunkNbtDocument.read(actual),LEVEL),w.chunk(0,0).blocks),"cold actual stock feature states");
        }
        // Entire nine held columns, ordered ticks, maps and normalized entities.
        // FULL contains no nondeterministic generated entity UUID in these chosen stock biomes.
        var digest=MessageDigest.getInstance("SHA-256");
        try(var out=new DataOutputStream(new java.security.DigestOutputStream(OutputStream.nullOutputStream(),digest))){
            for(var at:FeatureDependencyPlan.window(center,1))w.chunk(at.x()<<4,at.z()<<4).emit(out,true);
        }
        String raw=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        System.out.println("stock "+biome+" seed "+seed+": FULL "+bytes.length+" SHA "+raw+
                "; actual nine-column feature SHA "+HexFormat.of().formatHex(digest.digest()));
        return bytes;
    }
    // Every stock configured tree that refers to soil_beneath_tree (44),
    // plus the other five authored features using the same provider table.
    private static final String[] AUTHORED={
        "acacia","birch","birch_bees_0002","birch_bees_0002_leaf_litter","birch_bees_002",
        "birch_bees_005","birch_leaf_litter","cherry","cherry_bees_005","dark_oak",
        "dark_oak_leaf_litter","fancy_oak","fancy_oak_bees","fancy_oak_bees_0002_leaf_litter","fancy_oak_bees_002",
        "fancy_oak_bees_005","fancy_oak_leaf_litter","jungle_bush","jungle_tree","jungle_tree_no_vine",
        "mangrove","mega_jungle_tree","mega_pine","mega_spruce","oak",
        "oak_bees_0002_leaf_litter","oak_bees_002","oak_bees_005","oak_leaf_litter","orange_poplar",
        "orange_poplar_leaf_litter","pale_oak","pale_oak_bonemeal","pale_oak_creaking","pine",
        "red_poplar","red_poplar_leaf_litter","spruce","super_birch_bees","super_birch_bees_0002",
        "swamp_oak","tall_mangrove","yellow_poplar","yellow_poplar_leaf_litter","cave_vine",
        "cave_vine_in_moss","flower_plain","flower_flower_forest","flower_meadow",
    };
    private static volatile Object sink;
    private static long[] prepare(FeatureFacts facts,boolean shared,com.sun.management.ThreadMXBean bean){
        long a=bean.getCurrentThreadAllocatedBytes(),c=bean.getCurrentThreadCpuTime(),t=System.nanoTime();
        for(int batch=0;batch<24;batch++){
            var catalog=shared?new StockFeatureCatalog(facts,BOUNDS):null;
            var owners=new PlacedBlockFeature[AUTHORED.length];
            for(int i=0;i<owners.length;i++){
                var raw=Map.of("feature","minecraft:"+AUTHORED[i],"placement",List.of());
                owners[i]=shared?PlacedBlockFeature.withStockCatalog(raw,catalog):new PlacedBlockFeature(raw,facts,BOUNDS);
            }
            if(shared&&catalog.providers().namedCount()!=8)throw new AssertionError("incomplete authored table");
            sink=owners;
        }
        long wall=System.nanoTime()-t,cpu=bean.getCurrentThreadCpuTime()-c,allocated=bean.getCurrentThreadAllocatedBytes()-a;
        return new long[]{wall,cpu,allocated};
    }
    private static void bench(FeatureFacts facts,boolean shared){
        var bean=java.lang.management.ManagementFactory.getPlatformMXBean(com.sun.management.ThreadMXBean.class);
        for(int i=0;i<4;i++)prepare(facts,shared,bean);
        var result=prepare(facts,shared,bean);
        System.out.printf(Locale.ROOT,"24 stock catalogs / %d authored feature builds wall_ms=%.3f CPU_ms=%.3f allocation=%d%n",
                24*AUTHORED.length,result[0]/1e6,result[1]/1e6,result[2]);
    }
    public static void main(String[] args)throws Exception{
        String f=System.getenv("CALCITE_TEST_FEATURE_FACTS"),s=System.getenv("CALCITE_TEST_SURFACE_ASSETS");
        if(f==null||s==null){StandaloneSkip.missing("CALCITE_TEST_FEATURE_FACTS, CALCITE_TEST_SURFACE_ASSETS");return;}
        var facts=FeatureFacts.open(Path.of(f));var surface=SurfaceAssets.open(Path.of(s));
        if(args.length==2&&args[0].equals("bench")){bench(facts,args[1].equals("shared"));return;}
        boolean verify=args.length==0;
        if(verify)nativeCatalog(facts,surface);
        var root=Files.createTempDirectory("native-stock-provider-catalog");
        try{
            boolean compare=args.length==1&&args[0].equals("native-plan");
            byte[] pine=physical(facts,surface,"minecraft:old_growth_pine_taiga",Files.createDirectory(root.resolve("pine")),5,verify||compare,false);
            byte[] flowers=physical(facts,surface,"minecraft:flower_forest",Files.createDirectory(root.resolve("flowers")),12,verify||compare,false);
            if(compare){
                var p=physical(facts,surface,"minecraft:old_growth_pine_taiga",Files.createDirectory(root.resolve("pine-plan")),5,true,true);
                var f2=physical(facts,surface,"minecraft:flower_forest",Files.createDirectory(root.resolve("flowers-plan")),12,true,true);
                check(Arrays.equals(p,pine)&&Arrays.equals(f2,flowers),"explicit native placement lane differed in cold FULL bytes");
            }
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
