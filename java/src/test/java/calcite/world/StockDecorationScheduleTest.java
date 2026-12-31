package calcite.world;

import calcite.test.StandaloneSkip;
import calcite.wire.NbtCodec.StringTag;
import java.io.*;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.GZIPInputStream;

/** Actual stock global ranks, native feature seed sentinels, physical FULL cuts. */
public final class StockDecorationScheduleTest {
    private static final ChunkSectionNbt.Registry REG=VanillaWorldRegistries.v26_4_1().biomes();
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static String hex(byte[] value){return HexFormat.of().formatHex(value);}
    private static byte[] sha(byte[] value)throws Exception{return MessageDigest.getInstance("SHA-256").digest(value);}
    private static ClimateBiomeSource source(String dimension){
        return ClimateBiomeSource.read(dimension.equals("end")?Map.of("type","minecraft:the_end"):
                Map.of("type","minecraft:multi_noise","preset","minecraft:"+dimension));
    }
    private static int biome(String name){return REG.decode(new StringTag(name));}
    private static String biome(int id){return ((StringTag)REG.encode(id)).value();}
    private static int foreign(List<String> possible){
        for(int b=0;b<REG.size();b++)if(!possible.contains(biome(b)))return b;
        return -1;
    }
    private static List<List<RuntimePalette>> controlled(List<String> possible,int scene){
        var out=new ArrayList<List<RuntimePalette>>();int absent=foreign(possible);
        for(int ci=0;ci<9;ci++){
            int first=biome(possible.get(scene<possible.size()?scene:(scene*13+ci*17)%possible.size()));
            // Retain a deliberately unused initial local slot on mixed rows;
            // the selector must inspect actual cells, not palette history.
            var section=new RuntimePalette(RuntimePalette.Kind.NOISE_BIOMES,REG.size(),scene<possible.size()?first:absent);
            for(int cell=0;cell<64;cell++){
                int index=scene<possible.size()?scene:(scene*13+ci*17+cell/(1+scene%8)*31)%possible.size();
                int value=biome(possible.get(index));
                if(scene==possible.size()+15&&ci==8&&cell==63&&absent>=0)value=absent;
                section.set(cell,value);
            }
            out.add(List.of(section));
        }
        return List.copyOf(out);
    }
    private static Set<String> present(List<List<RuntimePalette>> quarts){
        var ids=new HashSet<Integer>();
        for(var column:quarts)for(var section:column)for(int cell=0;cell<64;cell++)ids.add(section.get(cell));
        var names=new HashSet<String>();for(int id:ids)names.add(biome(id));return names;
    }
    private static List<FeatureSchedule.Entry> packed(FeatureSchedule schedule,StockDecorationSchedule compact,
                                                       List<List<RuntimePalette>> quarts,int height){
        var words=compact.select(quarts,height/16);check(words!=null,"stock compact source refused");
        var out=new ArrayList<FeatureSchedule.Entry>();
        for(int s=0;s<11;s++)for(int wi=compact.firstWord(s);wi<compact.endWord(s);wi++){
            long word=words[wi];while(word!=0){
                int i=((wi-compact.firstWord(s))<<6)+Long.numberOfTrailingZeros(word);word&=word-1;
                out.add(new FeatureSchedule.Entry(s,i,schedule.order().get(s).get(i)));
            }
        }
        return out;
    }
    private static void nativeFull(Path assets,Path folder,String[] f)throws Exception{
        String dimension=f[1];long seed=Long.parseLong(f[2]);var at=new ChunkPos(Integer.parseInt(f[3]),Integer.parseInt(f[4]));
        byte[] raw;if(folder!=null)raw=Files.readAllBytes(folder.resolve(dimension).resolve("raw.nbt"));
        else try(var z=new GZIPInputStream(Objects.requireNonNull(StockDecorationScheduleTest.class.getResourceAsStream("/calcite/world/stock-decoration-full-"+dimension+".nbt.gz")))){raw=z.readAllBytes();}
        check(raw.length==Integer.parseInt(f[5])&&hex(sha(raw)).equals(f[6]),"native FULL identity "+dimension);
        if(folder!=null)try(var file=AnvilRegionFile.openReadOnly(folder.resolve(dimension).resolve("region"),at.regionX(),at.regionZ())){
            check(Arrays.equals(raw,file.read(at).orElseThrow()),"native physical cold "+dimension);
        }
        Path jar=assets.resolve("server-26.4.1.jar");
        var gen=StockWorldGeneration.open(StockWorldInitializer.settings(seed,false,false,false,null),
                "minecraft:"+(dimension.equals("overworld")?dimension:dimension.equals("end")?"the_end":"the_nether"),
                SurfaceAssets.open(assets.resolve("surface.json.gz")),CarverAssets.open(assets.resolve("carvers.json.gz")),assets.resolve("features.gz"),
                new StockWorldGeneration.Structures(StructureAssets.open(assets.resolve("structures.json.gz"),jar),JigsawPools.openStock(jar),StockStructureTemplates.open(jar)));
        var cohort=gen.begin(at);while(cohort.advance()){}
        var full=FreshStockLighting.finishStorage(at,cohort.take().orElseThrow(),gen.sky(),SavedChunkTicks.WORLDGEN,0,GeneratedBlockRegistry.stock());
        Path disk=Files.createTempDirectory("stock-decoration-full-");
        try{
            try(var file=AnvilRegionFile.open(disk,at.regionX(),at.regionZ(),true)){full.document().writeTo(file,AnvilCompression.DEFLATE,1);}
            try(var file=AnvilRegionFile.openReadOnly(disk,at.regionX(),at.regionZ())){
                byte[] java=file.read(at).orElseThrow();check(Arrays.equals(java,full.document().bytes()),"Java cold FULL bytes "+dimension);
                if(folder!=null)Files.write(folder.resolve(dimension).resolve("java.nbt"),java);
                var nd=ChunkNbtDocument.read(raw);var jd=ChunkNbtDocument.read(java);var level=gen.level();
                check(nd.position().equals(jd.position())&&nd.status().orElseThrow().equals(jd.status().orElseThrow()),"native FULL status/coords");
                var nb=SavedTerrainColumns.blocks(nd,level);var jb=SavedTerrainColumns.blocks(jd,level);
                if(!Arrays.equals(nb,jb)){
                    int n=0,first=-1;for(int i=0;i<nb.length;i++)if(nb[i]!=jb[i]){n++;if(first<0)first=i;}
                    throw new AssertionError("native FULL "+dimension+" block mismatches "+n+" first "+first+" states "+nb[first]+"/"+jb[first]);
                }
                int cells=0;var mixed=new BitSet();
                for(int y=level.minY()>>4;y<level.topExclusive()>>4;y++){
                    var n=nd.section(y).orElseThrow().palette(RuntimePalette.Kind.BIOMES,REG).orElseThrow();
                    var j=jd.section(y).orElseThrow().palette(RuntimePalette.Kind.BIOMES,REG).orElseThrow();
                    for(int i=0;i<4096;i++){check(n.get(i)==j.get(i),"native FULL biome "+dimension+"/"+y+"/"+i);mixed.set(n.get(i));cells++;}
                }
                var positive=switch(dimension){
                    case "overworld" -> Set.of("minecraft:kelp","minecraft:kelp_plant","minecraft:seagrass","minecraft:tall_seagrass");
                    case "nether" -> Set.of("minecraft:crimson_roots","minecraft:crimson_stem","minecraft:nether_wart_block","minecraft:fire");
                    case "end" -> Set.of("minecraft:chorus_plant","minecraft:chorus_flower");
                    default -> throw new AssertionError(dimension);
                };
                int featureCells=0;for(int state:nb)if(positive.contains(FeatureFacts.block(state)))featureCells++;
                check(featureCells>0,"actual positive native stock feature cells "+dimension);
                for(String field:List.of("Heightmaps","PostProcessing","block_ticks","fluid_ticks","structures","block_entities","DataVersion","yPos","LastUpdate","InhabitedTime")){
                    var n=nd.tag().children().get(field);var j=jd.tag().children().get(field);
                    check(Objects.equals(n,j),"native FULL field "+dimension+"/"+field+" native="+n+" java="+j);
                }
                System.out.printf("native actual %s FULL %d block and %d biome cells, %d biome kinds, %d positive feature cells, exact heights/marks/queues/structures/block-entity metadata, native %d Java %d raw (own cold)%n",dimension,nb.length,cells,mixed.cardinality(),featureCells,raw.length,java.length);
            }
        }finally{try(var files=Files.walk(disk)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
    private static byte[] fixture(Path folder)throws IOException{
        if(folder!=null)return Files.readAllBytes(folder.resolveSibling("native.log"));
        try(var z=new GZIPInputStream(Objects.requireNonNull(StockDecorationScheduleTest.class.getResourceAsStream("/calcite/world/stock-decoration-schedule-native.tsv.gz")))){return z.readAllBytes();}
    }
    private static void verify(Path assets,Path folder,boolean full,boolean fullOnly,String only)throws Exception{
        var facts=FeatureFacts.open(assets.resolve("features.gz"));
        FeatureSchedule schedule=null;StockDecorationSchedule compact=null;List<String> possible=List.of();
        Iterator<FeatureSchedule.Entry> selected=null;WorldgenRandom rng=null;long decorationSeed=0;
        int sources=0,ranks=0,scenes=0,picks=0,physical=0;String dimension="";
        byte[] witness=fixture(folder);
        check(witness.length==402706&&hex(sha(witness)).equals("8661f33b52c35290b1227cfbaae138f33f5e05def0e833d3b2752f758d86e2bc"),"exact native schedule witness identity");
        for(String line:new String(witness,StandardCharsets.UTF_8).split("\n")){
            if(line.isBlank())continue;String[] f=line.split("\\|",-1);
            if(fullOnly){if(f[0].equals("full")&&(only==null||only.equals(f[1]))){nativeFull(assets,folder,f);physical++;}continue;}
            switch(f[0]){
                case "source" -> {
                    dimension=f[1];var source=source(dimension);possible=source.possibleBiomes();
                    check(possible.equals(List.of(f[2].split(","))),"native possible biome order "+dimension);
                    check(source.stockDecorationScheduleEligible(),"pinned named source refused");
                    schedule=FeatureSchedule.stock(facts,possible);compact=schedule.stockSchedule();check(compact!=null,"native stock steps not compact "+dimension);sources++;
                    // An eligible but unused old palette key must not add a
                    // different biome's feature ranks. Both singletons have
                    // their own actual native order in this fixture.
                    String target=possible.getFirst(),stale=null;
                    var targetRanks=schedule.forBiomes(Set.of(target));
                    for(String b:possible)if(!schedule.forBiomes(Set.of(b)).equals(targetRanks)){stale=b;break;}
                    check(stale!=null,"need a distinct stock rank mask");
                    var staleSection=new RuntimePalette(RuntimePalette.Kind.NOISE_BIOMES,REG.size(),biome(stale));
                    for(int i=0;i<64;i++)staleSection.set(i,biome(target));
                    check(staleSection.bits()>0&&packed(schedule,compact,Collections.nCopies(9,List.of(staleSection)),16).equals(schedule.forBiomes(Set.of(target))),"unused eligible biome slot changed selection");
                }
                case "rank" -> {check(Objects.requireNonNull(schedule).order().get(Integer.parseInt(f[1])).get(Integer.parseInt(f[2])).equals(f[3]),"native global rank "+dimension+"/"+line);ranks++;}
                case "case" -> {
                    int scene=Integer.parseInt(f[1]);var quarts=controlled(possible,scene);
                    var rows=packed(Objects.requireNonNull(schedule),Objects.requireNonNull(compact),quarts,16);
                    check(rows.equals(schedule.forBiomes(present(quarts))),"scalar selection differs "+dimension+"/"+scene);
                    selected=rows.iterator();rng=WorldgenRandom.xoroshiro(0L);
                    decorationSeed=rng.setDecorationSeed(Long.parseLong(f[4]),Integer.parseInt(f[2])<<4,Integer.parseInt(f[3])<<4);
                    check(decorationSeed==Long.parseLong(f[5]),"native decoration seed");scenes++;
                }
                case "picked" -> {
                    check(Objects.requireNonNull(selected).hasNext(),"missing native ordered feature");var row=selected.next();
                    check(row.step()==Integer.parseInt(f[1])&&row.index()==Integer.parseInt(f[2])&&row.key().equals(f[3]),"native selected rank "+dimension+" "+line+" got "+row);
                    rng.setFeatureSeed(decorationSeed,row.index(),row.step());check(rng.nextLong()==Long.parseLong(f[4]),"native feature RNG "+line);picks++;
                }
                case "end" -> {check(selected!=null&&!selected.hasNext(),"extra scheduled features");selected=null;}
                case "full" -> {if(full&&(only==null||only.equals(f[1]))){nativeFull(assets,folder,f);physical++;}}
                default -> throw new AssertionError("unexpected native line "+line);
            }
        }
        if(full||fullOnly)check(physical==(only==null?3:1),"incomplete native positive FULL set");
        if(!fullOnly){
            check(sources==3&&ranks==239&&scenes==115&&picks==6581,"incomplete native stock schedule");
            check(!ClimateBiomeSource.read(Map.of("type","minecraft:fixed","biome","minecraft:forest")).stockDecorationScheduleEligible(),"fixed source must keep scalar");
            check(new FeatureSchedule(Map.of("unknown",List.of(List.of("feature")))).stockSchedule()==null,"foreign source must keep scalar");
            var wrong=new RuntimePalette(RuntimePalette.Kind.BIOMES,REG.size(),0);
            check(Objects.requireNonNull(compact).select(Collections.nCopies(9,List.of(wrong)),1)==null,"foreign palette shape must keep scalar validation");
            var wrongRegistry=new RuntimePalette(RuntimePalette.Kind.NOISE_BIOMES,REG.size()+1,0);
            check(compact.select(Collections.nCopies(9,List.of(wrongRegistry)),1)==null,"foreign palette registry must keep scalar validation");
            System.out.printf("native %d source catalogs, %d global ranks, %d nine-column inventories, %d ordered seed sentinels; physical FULL %d%n",sources,ranks,scenes,picks,physical);
        }
    }
    private record Cut(FeatureSchedule schedule,StockDecorationSchedule compact,List<List<RuntimePalette>> quarts,int sections){}
    private static List<Cut> benchCuts(Path assets)throws IOException{
        var facts=FeatureFacts.open(assets.resolve("features.gz"));var cuts=new ArrayList<Cut>();
        for(String dimension:List.of("overworld","nether","end")){
            var source=source(dimension);var schedule=FeatureSchedule.stock(facts,source.possibleBiomes());var compact=schedule.stockSchedule();
            var resolver=source.resolver(new ClimateRouter("minecraft:"+dimension,42));int low=dimension.equals("overworld")?-64:0,height=dimension.equals("overworld")?384:256;
            var cache=new HashMap<ChunkPos,List<RuntimePalette>>();
            int[] xs=dimension.equals("end")?new int[]{83,140,-121}:new int[]{-46,12,-18};int[] zs={28,-11,71};
            for(int cut=0;cut<3;cut++)for(int side=0;side<2;side++){
                var columns=new ArrayList<List<RuntimePalette>>();
                for(int dz=-1;dz<=1;dz++)for(int dx=-1;dx<=1;dx++){
                    var pos=new ChunkPos(xs[cut]+dx+side,zs[cut]+dz);
                    columns.add(cache.computeIfAbsent(pos,p->resolver.quartPalettes(p,low,height)));
                }
                cuts.add(new Cut(schedule,Objects.requireNonNull(compact),List.copyOf(columns),height/16));
            }
        }
        return cuts;
    }
    private static long mix(long h,int step,int index,String key){return h*31+step*131L+index*7L+key.hashCode();}
    private static long sample(List<Cut> cuts,boolean candidate){
        long hash=0;
        for(int repeat=0;repeat<24;repeat++)for(var cut:cuts){
            if(candidate){
                var c=cut.compact;long[] active=c.select(cut.quarts,cut.sections);
                for(int s=0;s<11;s++)for(int w=c.firstWord(s);w<c.endWord(s);w++){
                    long word=active[w];while(word!=0){int i=((w-c.firstWord(s))<<6)+Long.numberOfTrailingZeros(word);word&=word-1;hash=mix(hash,s,i,cut.schedule.order().get(s).get(i));}
                }
            }else for(var row:cut.schedule.forBiomes(present(cut.quarts)))hash=mix(hash,row.step(),row.index(),row.key());
        }
        return hash;
    }
    private static long[] measure(List<Cut> cuts,boolean candidate){
        var bean=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();long a=bean.getCurrentThreadAllocatedBytes(),c=bean.getCurrentThreadCpuTime(),t=System.nanoTime();
        long hash=sample(cuts,candidate);return new long[]{System.nanoTime()-t,bean.getCurrentThreadCpuTime()-c,bean.getCurrentThreadAllocatedBytes()-a,hash};
    }
    private static void bench(Path assets)throws Exception{
        var cuts=benchCuts(assets);for(int i=0;i<6;i++){sample(cuts,false);sample(cuts,true);}
        for(int i=0;i<5;i++){
            long[] a,b;if(i%2==0){a=measure(cuts,false);b=measure(cuts,true);}else{b=measure(cuts,true);a=measure(cuts,false);}
            check(a[3]==b[3],"selection benchmark ordinal hash differs");
            System.out.printf(Locale.ROOT,"%.3f/%.3f\t%.3f/%.3f\t%d/%d\t%016x%n",a[0]/1e6,b[0]/1e6,a[1]/1e6,b[1]/1e6,a[2],b[2],a[3]);
        }
    }
    public static void main(String[] args)throws Exception{
        String path=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(path==null){StandaloneSkip.missing("pinned stock play assets");return;}
        Path assets=Path.of(path);if(args.length>0&&args[0].equals("bench")){bench(assets);return;}
        boolean full=Arrays.asList(args).contains("full")||Arrays.asList(args).contains("full-only");
        Path folder=args.length>0&&!args[0].equals("full")&&!args[0].equals("full-only")?Path.of(args[0]):null;
        boolean fullOnly=Arrays.asList(args).contains("full-only");
        String only=fullOnly&&args.length>2?args[2]:null;
        verify(assets,folder,full,fullOnly,only);
    }
}
