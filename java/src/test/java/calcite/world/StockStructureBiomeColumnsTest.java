package calcite.world;

import calcite.wire.NbtCodec;
import calcite.test.StandaloneSkip;
import calcite.wire.NbtCodec.*;
import java.io.*;
import java.lang.reflect.Field;
import java.nio.file.*;
import java.util.*;
import java.util.zip.GZIPInputStream;
import java.security.MessageDigest;

/** Native structure column validation, exact retained leaf/early exit and physical starts. */
public final class StockStructureBiomeColumnsTest {
    private static final ChunkSectionNbt.Registry REG=VanillaWorldRegistries.v26_4_1().biomes();
    private static final NoiseTerrain.Level LEVEL=new NoiseTerrain.Level(-64,384);
    private static final Field LAST,BOUNDS;
    static{try{LAST=ClimateBiomeSource.Resolver.class.getDeclaredField("last");LAST.setAccessible(true);
        BOUNDS=LAST.getType().getDeclaredField("lo");BOUNDS.setAccessible(true);}catch(ReflectiveOperationException e){throw new ExceptionInInitializerError(e);}}
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static int id(String name){return REG.decode(new StringTag(name));}
    private static String name(int id){return ((StringTag)REG.encode(id)).value();}
    private static int leaf(ClimateBiomeSource.Resolver resolver,IdentityHashMap<long[],Integer> ids)throws Exception{
        Object last=LAST.get(resolver);return last==null?-1:ids.get((long[])BOUNDS.get(last));
    }
    private static IdentityHashMap<long[],Integer> ids(ClimateBiomeSource source){
        var ids=new IdentityHashMap<long[],Integer>();for(var p:source.points())ids.put(p.lo(),ids.size());return ids;
    }
    private static String sha(byte[] value)throws Exception{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value));}
    private static List<Set<String>> groups(){
        var groups=new ArrayList<Set<String>>();for(int group=0;group<6;group++){
            var allowed=new HashSet<String>();for(int n=0;n<REG.size();n++){
                boolean match=switch(group){case 0->false;case 1->true;case 2->n%3==0;case 3->n%3!=0;case 4->n%5==0;default->n%5!=0;};
                if(match)allowed.add(name(n));
            }groups.add(Set.copyOf(allowed));
        }return List.copyOf(groups);
    }
    private static boolean scalar(ClimateBiomeSource.Resolver owner,int x,int low,int high,int z,Set<String> allowed,boolean any){
        for(int y=low;y<=high;y++)if(allowed.contains(owner.biomeAtQuart(x,y,z))==any)return any;
        return !any;
    }
    private static boolean eligible(ClimateBiomeSource.Resolver owner,int x,int low,int high,int z,Set<String> allowed,boolean any){
        return any?owner.anyInColumn(x,low,high,z,allowed):owner.allInColumn(x,low,high,z,allowed);
    }
    private static ClimateBiomeSource source(String preset){return ClimateBiomeSource.read(Map.of("type","multi_noise","preset",preset.equals("nether")?"nether":"overworld"));}
    private static void guards()throws Exception{
        var fixed=ClimateBiomeSource.read(Map.of("type","fixed","biome","minecraft:plains"));
        var owner=fixed.resolver(new ClimateRouter("overworld",42));
        check(owner.anyInColumn(0,-17,79,0,Set.of("minecraft:plains"))&&!owner.allInColumn(0,-17,79,0,Set.of("minecraft:desert")),"fixed scalar fallback");
        var wrap=new ChunkSectionNbt.Registry(){public int size(){return REG.size();}public Tag encode(int i){return REG.encode(i);}public int decode(Tag t){return REG.decode(t);}};
        var alien=ClimateBiomeSource.read(Map.of("type","multi_noise","preset","overworld"),wrap,ClimateRouter::biomeTag);
        var a=alien.resolver(new ClimateRouter("overworld",42));var b=alien.resolver(new ClimateRouter("overworld",42));var group=groups().get(3);var ids=ids(alien);
        for(int i=0;i<4;i++){
            check(eligible(a,i,-17,79,-i,group,i%2==0)==scalar(b,i,-17,79,-i,group,i%2==0)&&leaf(a,ids)==leaf(b,ids),"alien registry scalar owner");
        }
        var stock=source("overworld");var x=stock.resolver(new ClimateRouter("overworld",42));var y=stock.resolver(new ClimateRouter("overworld",42));
        check(eligible(x,7500000,-18,80,-7500001,group,false)==scalar(y,7500000,-18,80,-7500001,group,false)&&leaf(x,ids(stock))==leaf(y,ids(stock)),"far/clipped scalar owner");
    }
    private record Assets(Path root,SurfaceAssets surface,StructureAssets structures,Path jar){}
    private static Assets assets()throws IOException{
        String root=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(root==null)throw new IOException("set CALCITE_TEST_PLAY_ASSETS to pinned stock asset folder");
        var folder=Path.of(root);var jar=folder.resolve("server-26.4.1.jar");
        return new Assets(folder,SurfaceAssets.open(folder.resolve("surface.json.gz")),StructureAssets.open(folder.resolve("structures.json.gz"),jar),jar);
    }
    private static Map<String,Tag> starts(ChunkNbtDocument doc){return ((CompoundTag)((CompoundTag)doc.tag().children().get("structures")).children().get("starts")).children();}
    private static void physical(Assets assets,Path fixture,byte[] raw)throws Exception{
        var at=new ChunkPos(-46,28);var actualNative=ChunkNbtDocument.read(raw);check(actualNative.position().equals(at)&&actualNative.status().orElseThrow().equals("minecraft:full"),"native ordinary full identity");
        check(starts(actualNative).containsKey("minecraft:shipwreck"),"native actual positive shipwreck");
        if(fixture!=null&&Files.isDirectory(fixture.resolve("native-region")))try(var nativeRegion=AnvilRegionFile.openReadOnly(fixture.resolve("native-region"),at.regionX(),at.regionZ())){
            check(Arrays.equals(raw,nativeRegion.read(at).orElseThrow()),"actual native cold region bytes");
        }
        var gen=StockWorldGeneration.open(StockWorldInitializer.settings(42,false,false),"minecraft:overworld",assets.surface,
                CarverAssets.open(assets.root.resolve("carvers.json.gz")),assets.root.resolve("features.gz"),new StockWorldGeneration.Structures(
                        assets.structures,JigsawPools.openStock(assets.jar),StockStructureTemplates.open(assets.jar)));
        var cohort=gen.begin(at);while(cohort.advance()){}
        var full=FreshStockLighting.finishStorage(at,cohort.take().orElseThrow(),gen.sky(),SavedChunkTicks.WORLDGEN,0,GeneratedBlockRegistry.stock());
        Path disk=Files.createTempDirectory("stock-structure-biome-full");
        try{
            try(var file=AnvilRegionFile.open(disk,at.regionX(),at.regionZ(),true)){full.document().writeTo(file,AnvilCompression.DEFLATE,1);}
            try(var file=AnvilRegionFile.openReadOnly(disk,at.regionX(),at.regionZ())){
                byte[] java=file.read(at).orElseThrow();var doc=ChunkNbtDocument.read(java);
                check(Arrays.equals(java,full.document().bytes())&&doc.status().orElseThrow().equals("minecraft:full"),"actual Java cold full");
                check(doc.tag().children().get("structures").equals(actualNative.tag().children().get("structures")),
                        "native full start/reference metadata differs " + starts(doc).keySet()+"/"+starts(actualNative).keySet());
                var nativeBlocks=SavedTerrainColumns.blocks(actualNative,LEVEL);var actual=SavedTerrainColumns.blocks(doc,LEVEL);
                int differences=0,biomeDifferences=0;
                for(int i=0;i<actual.length;i++)if(actual[i]!=nativeBlocks[i])differences++;
                for(int sy=-4;sy<20;sy++){
                    var n=actualNative.section(sy).orElseThrow().palette(RuntimePalette.Kind.BIOMES,REG).orElseThrow();
                    var j=doc.section(sy).orElseThrow().palette(RuntimePalette.Kind.BIOMES,REG).orElseThrow();
                    for(int i=0;i<4096;i++)if(n.get(i)!=j.get(i))biomeDifferences++;
                }
                check(differences==0&&biomeDifferences==0,"native full block/biome body");
                if(fixture!=null)Files.write(fixture.resolve("java-full.nbt"),java);
                System.out.printf("FULL physical native/Java exact starts/references and %d biome cells; %d/%d block differences; native %d bytes Java %d bytes, light stages distinct%n",98304,differences,actual.length,raw.length,java.length);
            }
        }finally{try(var files=Files.walk(disk)){for(var path:files.sorted(Comparator.reverseOrder()).toList())Files.delete(path);}}
    }
    private static void verify(BufferedReader stream,Path folder,boolean full)throws Exception{
        var group=groups();ClimateBiomeSource.Resolver fast=null,scalar=null;IdentityHashMap<long[],Integer> leaves=null;
        int rows=0,yes=0,no=0,startsYes=0,startsNo=0,actualStarts=0;Assets assets=null;
        var perSet=new HashMap<String,StructureStarts>();
        for(String line;(line=stream.readLine())!=null;){
            String[] f=line.split("\\|",-1);
            if(f[0].equals("begin")){
                String preset=f[1];long seed=Long.parseLong(f[2]);var source=source(preset);leaves=ids(source);
                fast=source.resolver(new ClimateRouter(preset,seed));scalar=source.resolver(new ClimateRouter(preset,seed));
                check(id(fast.biomeAtQuart(17,-3,-20))==Integer.parseInt(f[3])&&leaf(fast,leaves)==Integer.parseInt(f[4]),"initial native leaf "+line);
                scalar.biomeAtQuart(17,-3,-20);continue;
            }
            if(f[0].equals("column")){
                int x=Integer.parseInt(f[1]),low=Integer.parseInt(f[2]),high=Integer.parseInt(f[3]),z=Integer.parseInt(f[4]);boolean any=f[5].equals("1"),want=f[7].equals("1");
                var allowed=group.get(Integer.parseInt(f[6]));
                check(eligible(fast,x,low,high,z,allowed,any)==want&&scalar(scalar,x,low,high,z,allowed,any)==want,"column result "+line);
                check(leaf(fast,leaves)==Integer.parseInt(f[8])&&leaf(scalar,leaves)==Integer.parseInt(f[8]),"exact early last leaf "+line);
                int next=id(fast.biomeAtQuart(x+1,low,z-1));
                check(next==Integer.parseInt(f[9])&&id(scalar.biomeAtQuart(x+1,low,z-1))==next&&leaf(fast,leaves)==Integer.parseInt(f[10])&&leaf(scalar,leaves)==Integer.parseInt(f[10]),"post-column leaf "+line);
                rows++;if(want)yes++;else no++;continue;
            }
            if(f[0].equals("start")){
                if(assets==null)assets=assets();String set=f[1];int x=Integer.parseInt(f[2]),z=Integer.parseInt(f[3]),count=Integer.parseInt(f[4]);
                var owner=perSet.get(set);
                if(owner==null){var source=source("overworld");owner=new StructureStarts(assets.surface,assets.structures,
                        new StructurePlacements(assets.structures,"overworld",42,source,new ChunkPos(0,0),Set.of(set)),42,"overworld",LEVEL,source);perSet.put(set,owner);}
                var actual=owner.startsAt(x,z);byte[] raw=HexFormat.of().parseHex(f[5]);var nativeRoot=NbtCodec.readNamed(raw,NbtCodec.DEFAULT_LIMITS).tag();
                check(actual.size()==count&&StructureStarts.keyedTags(actual).equals(nativeRoot),"actual native selected start "+set+" "+x+" "+z+" got "+actual.stream().map(StructureStarts.Start::id).toList());
                if(count==0)startsNo++;else startsYes++;actualStarts+=count;continue;
            }
            if(f[0].equals("full")){
                if(full){byte[] raw;if(folder!=null)raw=Files.readAllBytes(folder.resolve("native-full.nbt"));else try(var zip=new GZIPInputStream(Objects.requireNonNull(StockStructureBiomeColumnsTest.class.getResourceAsStream("/calcite/world/stock-structure-biome-full-native.nbt.gz")))){raw=zip.readAllBytes();}
                    check(raw.length==Integer.parseInt(f[3])&&sha(raw).equals(f[4]),"native full fixture hash");physical(assets,folder,raw);}
                continue;
            }
            throw new IOException("unknown native row "+line);
        }
        guards();check(rows==1024&&yes==392&&no==632&&startsYes==4&&startsNo==43&&actualStarts==4,"native coverage");
        System.out.printf("%d native stock columns: %d true/%d false, %d exact continuation leaves; %d positive/%d negative actual structure candidates, %d native starts%n",rows,yes,no,rows,startsYes,startsNo,actualStarts);
    }
    private static long[] measure(boolean batch,ClimateBiomeSource source,ClimateRouter graph,int n)throws Exception{
        var owner=source.resolver(graph);var leafIds=ids(source);var groups=groups();
        var bean=(com.sun.management.ThreadMXBean)java.lang.management.ManagementFactory.getThreadMXBean();
        long alloc=bean.getCurrentThreadAllocatedBytes(),cpu=bean.getCurrentThreadCpuTime(),t=System.nanoTime(),h=0;
        for(int i=0;i<n;i++){
            int x=(i*193+31)%501-250,z=(i*277+17)%487-243;boolean any=i%2==0;
            var allowed=groups.get((i/2)%6);int lo=any?-17:8,hi=any?79:23;
            boolean value=batch?eligible(owner,x,lo,hi,z,allowed,any):scalar(owner,x,lo,hi,z,allowed,any);
            h=31*h+(value?1:0);h=31*h+leaf(owner,leafIds);
        }
        return new long[]{System.nanoTime()-t,bean.getCurrentThreadCpuTime()-cpu,bean.getCurrentThreadAllocatedBytes()-alloc,h};
    }
    private static void bench()throws Exception{
        var source=source("overworld");var graph=new ClimateRouter("overworld",42);
        for(int i=0;i<4;i++){measure(false,source,graph,1024);measure(true,source,graph,1024);}
        for(int i=0;i<5;i++){
            long[] a,b;if(i%2==0){a=measure(false,source,graph,1024);b=measure(true,source,graph,1024);}else{b=measure(true,source,graph,1024);a=measure(false,source,graph,1024);}
            check(a[3]==b[3],"benchmark leaf/results exact");
            System.out.printf(Locale.ROOT,"%.3f/%.3f\t%.3f/%.3f\t%d/%d\t%016x%n",a[0]/1e6,b[0]/1e6,a[1]/1e6,b[1]/1e6,a[2],b[2],a[3]);
        }
    }
    public static void main(String[] args)throws Exception{
        if(args.length==1&&args[0].equals("bench")){bench();return;}
        if(System.getenv("CALCITE_TEST_PLAY_ASSETS")==null){StandaloneSkip.missing("pinned stock play assets");return;}
        Path folder=args.length>0&&!args[0].equals("full")?Path.of(args[0]):null;
        byte[] witness;
        if(folder!=null)witness=Files.readAllBytes(folder.resolveSibling("native.log"));
        else try(var raw=Objects.requireNonNull(StockStructureBiomeColumnsTest.class.getResourceAsStream("/calcite/world/stock-structure-biome-columns-native.tsv.gz"));
                 var zip=new GZIPInputStream(raw)){witness=zip.readAllBytes();}
        check(witness.length==44000&&sha(witness).equals("a7263c57cb06004580cc42a87f97c93e4ad031f8dcfc15a70f8bd4deeb15f785"),"native exact column/start fixture identity");
        try(var in=new BufferedReader(new InputStreamReader(new ByteArrayInputStream(witness),java.nio.charset.StandardCharsets.US_ASCII))){
            verify(in,folder,args.length>0&&args[args.length-1].equals("full"));
        }
    }
}
