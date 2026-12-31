package calcite.world;

import calcite.game.BlockPos;
import calcite.wire.NbtCodec.StringTag;
import java.nio.file.*;
import java.lang.reflect.Field;
import java.util.*;
import java.util.zip.GZIPInputStream;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

public final class NativeStockNearestBiomeTest {
    private static final ChunkSectionNbt.Registry REG=VanillaWorldRegistries.v26_4_1().biomes();
    private static void check(boolean ok,String label){if(!ok)throw new AssertionError(label);}
    private static String name(int id){return ((StringTag)REG.encode(id)).value();}
    private static int id(String name){return REG.decode(new StringTag(name));}
    private static final Field SEARCH_OWNER,SOURCE,LAST,BOUNDS;
    static{
        try{
            SEARCH_OWNER=StockWorldGeneration.BiomeSearch.class.getDeclaredField("owner");SEARCH_OWNER.setAccessible(true);
            SOURCE=StockNearestBiome.class.getDeclaredField("source");SOURCE.setAccessible(true);
            LAST=ClimateBiomeSource.Resolver.class.getDeclaredField("last");LAST.setAccessible(true);
            BOUNDS=LAST.getType().getDeclaredField("lo");BOUNDS.setAccessible(true);
        }catch(ReflectiveOperationException e){throw new ExceptionInInitializerError(e);}
    }
    private static IdentityHashMap<long[],Integer> nativeLeafIds(String preset){
        var source=ClimateBiomeSource.read(preset.equals("end")?Map.of("type","minecraft:the_end"):
                Map.of("type","minecraft:multi_noise","preset",preset.equals("nether")?"minecraft:nether":"minecraft:overworld"));
        var ids=new IdentityHashMap<long[],Integer>();
        for(var point:source.points())ids.put(point.lo(),ids.size());
        return ids;
    }
    private static int leaf(StockWorldGeneration.BiomeSearch search,IdentityHashMap<long[],Integer> ids)throws Exception{
        Object node=LAST.get(SOURCE.get(SEARCH_OWNER.get(search)));
        return node==null?-1:ids.get((long[])BOUNDS.get(node));
    }
    private static StockWorldGeneration generator(Path assets,String preset,long seed)throws Exception{
        String dimension=switch(preset){case "nether"->"minecraft:the_nether";case "end"->"minecraft:the_end";default->"minecraft:overworld";};
        String settings=switch(preset){case "overworld","nether","end"->"minecraft:normal";default->"minecraft:"+preset;};
        return StockWorldGeneration.open(StockWorldInitializer.presetSettings(seed,settings,false,false,null),dimension,
                SurfaceAssets.open(assets.resolve("surface.json.gz")),CarverAssets.open(assets.resolve("carvers.json.gz")),
                assets.resolve("features.gz"),null);
    }
    public static void main(String[] args)throws Exception{
        String path=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(path==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        Path assets=Path.of(path);
        var all=new HashSet<String>();for(int i=0;i<REG.size();i++)all.add(name(i));
        String current="";StockWorldGeneration gen=null;StockWorldGeneration.BiomeSearch search=null;IdentityHashMap<long[],Integer> ids=null;
        int cases=0,found=0,absent=0,refined=0;
        StockWorldGeneration physicalGen=null;StockWorldGeneration.NearestBiome physicalResult=null;
        long began=System.nanoTime();
        boolean physicalOnly=args.length==2&&args[0].equals("--physical-only");
        String fixture=physicalOnly?args[1]:args.length==1?args[0]:null;
        try(var reader=new BufferedReader(new InputStreamReader(fixture!=null?Files.newInputStream(Path.of(fixture)):
                new GZIPInputStream(Objects.requireNonNull(NativeStockNearestBiomeTest.class.getResourceAsStream("native-stock-nearest-biome.tsv.gz"))),StandardCharsets.UTF_8))){
            check(reader.readLine().startsWith("preset\tseed\tturn"),"native search header");
            for(String line;(line=reader.readLine())!=null;){
                var p=line.split("\t");String label=p[0]+"/"+p[1]+"/"+p[2];var origin=new BlockPos(Integer.parseInt(p[3]),Integer.parseInt(p[4]),Integer.parseInt(p[5]));
                String group=p[0]+"/"+p[1];if(!group.equals(current)){
                    current=group;gen=generator(assets,p[0],Long.parseLong(p[1]));search=gen.nearestBiomeSearch().orElseThrow();ids=nativeLeafIds(p[0]);
                }
                int target=Integer.parseInt(p[6]);var wanted=target==-2?all:Set.of(name(target));
                var actual=search.find(wanted,origin).orElseThrow();
                check(actual.placed()==p[7].equals("1"),label+" possible gate");
                int x=Integer.parseInt(p[8]),y=Integer.parseInt(p[9]),z=Integer.parseInt(p[10]),biome=Integer.parseInt(p[11]);
                var expected=x==Integer.MIN_VALUE?Optional.<BlockPos>empty():Optional.of(new BlockPos(x,y,z));
                check(actual.at().equals(expected),label+" native nearest position "+actual.at()+" expected "+expected);
                check(actual.biome().equals(biome<0?Optional.empty():Optional.of(name(biome))),label+" native biome");
                check(actual.stoppedAt().orElse(-1)==Long.parseLong(p[12]),label+" native stop");
                check(leaf(search,ids)==Integer.parseInt(p[13]),label+" exact native last leaf");
                if(expected.isPresent()){
                    found++;if(!origin.equals(expected.get())&&origin.y()==y)refined++;
                    if(physicalGen==null&&p[0].equals("overworld")&&p[2].equals("0")){physicalGen=gen;physicalResult=actual;}
                }else absent++;
                cases++;
                if(physicalOnly&&physicalGen!=null)break;
            }
        }
        if(physicalOnly){
            check(cases==1&&found==1,"native selected physical receipt");
            physical(assets,Objects.requireNonNull(physicalGen),Objects.requireNonNull(physicalResult));return;
        }
        check(cases==80&&found>0&&absent>0&&refined>0,"native exact positive/refined/absent coverage");
        check(StockNearestBiome.heights(0,-63,320).equals(List.of(0,64,128,192,256,320)),"clamped vertical sample order");
        check(StockNearestBiome.heights(64,1,256).equals(List.of(64,128,192,256)),"upper-only vertical order");
        check(StockNearestBiome.heights(100,-63,320).equals(List.of(100,164,36,228,-28,292)),"above then below exact order");
        check(!search.find(Set.of(),new BlockPos(0,0,0)).orElseThrow().placed(),"empty possible selection");
        check(search.find(Set.of("minecraft:not_a_biome"),new BlockPos(0,0,0)).isEmpty(),"unknown biome unchanged");
        check(search.find(all,new BlockPos(Integer.MAX_VALUE,0,0)).isEmpty(),"outside stock coordinate domain");
        var flat=StockWorldGeneration.open(StockWorldInitializer.settings(0,true,false,false,null),"minecraft:overworld",
                SurfaceAssets.open(assets.resolve("surface.json.gz")),CarverAssets.open(assets.resolve("carvers.json.gz")),assets.resolve("features.gz"),null);
        check(flat.nearestBiomeSearch().isEmpty(),"unchanged flat scope");
        System.out.printf("native %d nearest-biome rows (%d found, %d absent, %d lateral refinement), ms %.3f%n",cases,found,absent,refined,(System.nanoTime()-began)/1e6);
        physical(assets,Objects.requireNonNull(physicalGen),Objects.requireNonNull(physicalResult));
    }
    private static void physical(Path assets,StockWorldGeneration searchGen,StockWorldGeneration.NearestBiome found)throws Exception{
        // The search needs no templates. The actual production FULL cohort
        // keeps its existing verified asset/BE owner and admission.
        var jar=assets.resolve("server-26.4.1.jar");
        var gen=StockWorldGeneration.open(searchGen.settings(),searchGen.dimension(),
                SurfaceAssets.open(assets.resolve("surface.json.gz")),CarverAssets.open(assets.resolve("carvers.json.gz")),
                assets.resolve("features.gz"),new StockWorldGeneration.Structures(StructureAssets.open(assets.resolve("structures.json.gz"),jar),
                        JigsawPools.openStock(jar),StockStructureTemplates.open(jar)));
        var at=found.at().orElseThrow();var chunk=new ChunkPos(at.x()>>4,at.z()>>4);
        var cohort=gen.begin(chunk);while(cohort.advance()){}
        var columns=cohort.take().orElseThrow();
        var terrain=columns.get(chunk).terrain();int expectedBiome=id(found.biome().orElseThrow());
        var quart=RuntimePalette.unpack(RuntimePalette.Kind.NOISE_BIOMES,REG.size(),
                terrain.noiseBiomes().get((at.y()-gen.level().minY())>>4));
        check(quart.get((at.x()&15)>>2,(at.y()&15)>>2,(at.z()&15)>>2)==expectedBiome,
                "native located biome in actual generated quart before FULL");
        var full=FreshStockLighting.finishStorage(chunk,columns,gen.sky(),SavedChunkTicks.WORLDGEN,0,GeneratedBlockRegistry.stock());
        Path root=Files.createTempDirectory("native-stock-nearest-biome-full");
        try{
            try(var file=AnvilRegionFile.open(root,chunk.regionX(),chunk.regionZ(),true)){full.document().writeTo(file,AnvilCompression.DEFLATE,1);}
            try(var file=AnvilRegionFile.openReadOnly(root,chunk.regionX(),chunk.regionZ())){
                var cold=ChunkNbtDocument.readFrom(file,chunk).orElseThrow();
                check(Arrays.equals(cold.bytes(),full.document().bytes())&&cold.status().orElseThrow().equals("minecraft:full"),"actual cold FULL");
                // Native current FULL writes block biomes, not transient noise_biomes.
                // This existing Java finishStorage owner retains a quart extension.
                // Compare that extension and separately every physical block
                // selected from the located quart by native biome zoom.
                var section=cold.section(at.y()>>4).orElseThrow();
                var retained=section.palette(RuntimePalette.Kind.NOISE_BIOMES,REG).orElseThrow();
                check(retained.get((at.x()&15)>>2,(at.y()&15)>>2,(at.z()&15)>>2)==expectedBiome,
                        "native located quart and the existing Java cold quart extension");
                var palette=section.palette(RuntimePalette.Kind.BIOMES,REG).orElseThrow();
                int cells=0;var zoom=BiomeZoom.forSeed(gen.seed());
                var selected=new BiomeZoom.Quart(at.x()>>2,at.y()>>2,at.z()>>2);
                for(int y=0;y<16;y++)for(int z=0;z<16;z++)for(int x=0;x<16;x++){
                    if(!zoom.corner((chunk.x()<<4)+x,((at.y()>>4)<<4)+y,(chunk.z()<<4)+z).equals(selected))continue;
                    check(palette.get(x,y,z)==expectedBiome,"native located quart's actual cold block biome");cells++;
                }
                check(cells>0,"native selected quart contributes physical FULL cells");
                System.out.println("actual cold FULL selected quart "+found.biome().orElseThrow()+" "+cells+" block biomes, "+cold.bytes().length+" bytes");
            }
        }finally{try(var walk=Files.walk(root)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
