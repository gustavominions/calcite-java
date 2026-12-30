package calcite.world;

import calcite.test.StandaloneSkip;
import calcite.wire.NbtCodec.StringTag;
import calcite.world.FeatureRegion.Pos;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** Actual authored provider and feature source, with untouched RNG and physical cold owner. */
public final class StockMeadowDualNoiseTest {
    private static final String NAME="minecraft:flower_meadow";
    private static final NoiseTerrain.Level LEVEL=new NoiseTerrain.Level(64,16);
    private static final int GRASS=SurfaceAssets.state("minecraft:grass_block");
    private static void check(boolean ok,String reason){if(!ok)throw new AssertionError(reason);}
    public static void main(String[] args)throws Exception{
        String f=System.getenv("CALCITE_TEST_FEATURE_FACTS");
        if(f==null)StandaloneSkip.missing("authenticated feature facts");
        var facts=FeatureFacts.open(Path.of(f));
        var bounds=new CarverProviders.Bounds(64,16,63);
        var provider=new FeatureProviders(facts,new FeaturePredicates(facts,bounds)).read(NAME);
        if(args.length==1&&args[0].equals("--bench")){bench(provider);return;}
        var feature=new PlacedBlockFeature(Map.of("feature",NAME,"placement",List.of()),facts,bounds);
        var rng=WorldgenRandom.legacy(12345);
        int points=0,cells=0,cold=0,upper=0;
        var palette=new HashSet<Integer>();
        try(var in=new BufferedReader(new InputStreamReader(Objects.requireNonNull(
                StockMeadowDualNoiseTest.class.getResourceAsStream("/calcite/world/stock-meadow-dual-noise-native.tsv")),StandardCharsets.US_ASCII))){
            String row;Column column=null;
            while((row=in.readLine())!=null){
                String[] v=row.split("\t");
                switch(v[0]){
                    case "point" -> {
                        var p=new Pos(n(v,1),n(v,2),n(v,3));int state=provider.get(null,rng,p);
                        check(state==n(v,4),"native authored meadow provider "+p+" got "+state+" expected "+v[4]);palette.add(state);points++;
                    }
                    case "rng" -> check(rng.nextLong()==Long.parseLong(v[1]),"provider consumed RNG");
                    case "cell" -> {
                        int cx=n(v,1),cz=n(v,2),x=n(v,3),z=n(v,4);
                        if(column==null)column=new Column(facts,cx,cz);
                        check(column.center.equals(new ChunkPos(cx,cz)),"native column order");
                        Pos p=new Pos(cx*16+x,65,cz*16+z);
                        boolean made=feature.place(column.region,column.random,p);
                        int low=n(v,6),high=n(v,7);
                        check(made==Boolean.parseBoolean(v[5])&&column.region.state(p)==low
                                &&column.region.state(p.move(0,1,0))==high,"native meadow feature "+p);
                        column.expected[(1<<8)|(z<<4)|x]=low;
                        column.expected[(2<<8)|(z<<4)|x]=high;
                        if(high!=FeatureRegion.AIR)upper++;
                        cells++;
                    }
                    case "column" -> {
                        check(column!=null&&column.center.equals(new ChunkPos(n(v,1),n(v,2))),"column end order");
                        check(column.random.nextLong()==Long.parseLong(v[3]),"feature changed RNG");
                        column.cold();column=null;cold++;
                    }
                    default -> throw new AssertionError("unknown row "+row);
                }
            }
            check(column==null,"native cohort truncated");
        }
        check(points==2125&&cells==1536&&cold==6&&palette.size()==8&&upper>0,"native cohort coverage");
        System.out.printf("%d exact native authored provider samples, %d actual feature placements (%d tall upper halves), %d physical cold FULL columns, %d palette states, all RNG sentinels exact%n",points,cells,upper,cold,palette.size());
    }
    private static int n(String[] row,int i){return Integer.parseInt(row[i]);}
    private static final class Column{
        final ChunkPos center;
        final FeatureRegion region;
        final WorldgenRandom random;
        final int[] expected=new int[LEVEL.height()*256];
        final Map<ChunkPos,List<RuntimePalette>> quarts=new LinkedHashMap<>();
        Column(FeatureFacts facts,int cx,int cz){
            center=new ChunkPos(cx,cz);random=WorldgenRandom.legacy(8192L+cx);
            Arrays.fill(expected,FeatureRegion.AIR);Arrays.fill(expected,0,256,GRASS);
            var chunks=new ArrayList<FeatureRegion.Chunk>();
            var biomes=VanillaWorldRegistries.v26_4_1().biomes();
            int meadow=biomes.decode(new StringTag("minecraft:meadow"));
            for(int dz=-1;dz<=1;dz++)for(int dx=-1;dx<=1;dx++){
                var blocks=new int[LEVEL.height()*256];Arrays.fill(blocks,FeatureRegion.AIR);
                var heights=new int[256];Arrays.fill(heights,LEVEL.minY());
                chunks.add(new FeatureRegion.Chunk(new NoiseTerrain.Chunk(LEVEL,blocks,heights,heights,List.of(List.of()))));
                quarts.put(new ChunkPos(cx+dx,cz+dz),List.of(new RuntimePalette(RuntimePalette.Kind.NOISE_BIOMES,biomes.size(),meadow)));
            }
            region=new FeatureRegion(cx,cz,facts,chunks,0L,null,null,63,384);
            for(int z=0;z<16;z++)for(int x=0;x<16;x++)
                check(region.set(new Pos(cx*16+x,64,cz*16+z),GRASS,2),"prepared grass");
        }
        void cold()throws Exception{
            var columns=new LinkedHashMap<ChunkPos,FreshStockDecoration.Column>();
            for(var p:quarts.keySet()){
                var halo=new LinkedHashMap<ChunkPos,List<RuntimePalette>>();
                for(int dz=-1;dz<=1;dz++)for(int dx=-1;dx<=1;dx++)
                    halo.put(new ChunkPos(p.x()+dx,p.z()+dz),quarts.get(p));
                var d=region.handoff(p,halo);
                columns.put(p,new FreshStockDecoration.Column(d.terrain(),d.ticks()));
            }
            var doc=FreshStockLighting.finish(center,columns,false,SavedChunkTicks.stockOwner(),0).document();
            check(Arrays.equals(SavedTerrainColumns.blocks(doc,LEVEL),expected),"physical generated meadow before save");
            Path folder=Files.createTempDirectory("stock-meadow-cold");
            try{
                try(var f=AnvilRegionFile.open(folder,center.regionX(),center.regionZ(),true)){
                    doc.writeTo(f,AnvilCompression.DEFLATE,57);
                }
                try(var f=AnvilRegionFile.openReadOnly(folder,center.regionX(),center.regionZ())){
                    var cold=ChunkNbtDocument.read(f.read(center).orElseThrow());
                    check(Arrays.equals(cold.bytes(),doc.bytes())&&Arrays.equals(SavedTerrainColumns.blocks(cold,LEVEL),expected),"physical cold meadow");
                }
            }finally{try(var files=Files.walk(folder)){for(var file:files.sorted(Comparator.reverseOrder()).toList())Files.delete(file);}}
        }
    }
    // Scoped repeatable provider-only benchmark, same stock asset and immutable positions.
    private static void bench(FeatureProviders.Provider provider){
        var points=new Pos[1<<16];
        for(int i=0;i<points.length;i++)points[i]=new Pos((i*719)%65536-32768,(i*17)%384-64,(i*137)%65536-32768);
        var random=WorldgenRandom.legacy(1);
        long check=0;
        for(int warm=0;warm<8;warm++)check^=batch(provider,random,points);
        long[] durations=new long[9];
        for(int i=0;i<durations.length;i++){
            long start=System.nanoTime();long result=batch(provider,random,points);durations[i]=System.nanoTime()-start;
            check^=result;
        }
        Arrays.sort(durations);
        System.out.printf("p50 %.3fms / %d exact-state calls, hash %016x, rng %d%n",durations[4]/1e6,points.length,check,random.nextLong());
    }
    private static long batch(FeatureProviders.Provider provider,WorldgenRandom random,Pos[] points){
        long check=0xcbf29ce484222325L;
        for(Pos p:points)check=(check^provider.get(null,random,p))*0x100000001b3L;
        return check;
    }
}
