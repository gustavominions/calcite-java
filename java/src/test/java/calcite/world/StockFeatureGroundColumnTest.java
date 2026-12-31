package calcite.world;

import calcite.test.StandaloneSkip;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.GZIPInputStream;
import calcite.world.FeatureRegion.Pos;
import calcite.wire.NbtCodec.StringTag;

/** Real authored provider columns, actual native patch placement and cold FULL. */
public final class StockFeatureGroundColumnTest {
    private static final String[] NAMES={"minecraft:flower_flower_forest","minecraft:flower_meadow"};
    private static final String BIOME="minecraft:lush_caves";
    private static final NoiseTerrain.Level LEVEL=new NoiseTerrain.Level(0,32);
    private static final CarverProviders.Bounds BOUNDS=new CarverProviders.Bounds(0,32,0);
    private static final int STONE=SurfaceAssets.state("minecraft:stone"),HARD=SurfaceAssets.state("minecraft:bedrock");
    private static final int[] XS={-29999984,-16777217,-16777216,-1,0,1,16777215,16777217,29999983};
    private record NativeColumn(FeatureNoiseColumn fast,TerrainNoise fastPoint,float fastScale,
                                FeatureNoiseColumn slow,TerrainNoise slowPoint,float slowScale){}
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static NativeColumn source(FeatureFacts facts,String name){
        var m=SurfaceAssets.map(facts.definition("block_state_provider",name));long seed=((Number)m.get("seed")).longValue();
        var fast=FeatureProviders.normal(m.get("noise"),seed);
        float scale=(float)SurfaceAssets.number(m.get("scale"));
        var slow=m.containsKey("slow_noise")?FeatureProviders.normal(m.get("slow_noise"),seed):null;
        return new NativeColumn(new FeatureNoiseColumn(fast),fast,scale,slow==null?null:new FeatureNoiseColumn(slow),slow,
                m.containsKey("slow_scale")?(float)SurfaceAssets.number(m.get("slow_scale")):0F);
    }
    private static String next(BufferedReader in)throws IOException{return Objects.requireNonNull(in.readLine(),"native trace ended early");}
    private static FeatureRegion patchRegion(FeatureFacts facts,SurfaceAssets surface,int mode,List<FeatureRegion.Chunk> chunks){
        for(int i=0;i<9;i++)chunks.add(new FeatureRegion.Chunk(new NoiseTerrain.Chunk(LEVEL,new int[32*256],new int[256],new int[256],List.of(List.of(),List.of()))));
        var w=FeatureRegion.withRetainedBiomes(0,0,facts,chunks,0L,(x,y,z)->BIOME,surface,0,32).withSkyLight(false);
        for(int z=10;z<21;z++)for(int x=10;x<21;x++)for(int y=0;y<32;y++)
            if(mode%2==0&&y<=16||mode%2==1&&y>=15)w.set(new Pos(x,y,z),STONE,2);
        w.set(new Pos(14,mode%2==0?14:17,15),HARD,2);
        return w;
    }
    private static int baseline(int mode,int x,int y,int z){
        if(x==14&&z==15&&y==(mode%2==0?14:17))return HARD;
        return x>=10&&x<21&&z>=10&&z<21&&(mode%2==0&&y<=16||mode%2==1&&y>=15)?STONE:FeatureRegion.AIR;
    }
    private static PlacedBlockFeature patch(FeatureFacts facts,int k,int m){
        Object ground=k==2?Map.of("id","minecraft:moss_block"):NAMES[k];
        var f=new HashMap<String,Object>();
        f.put("type","minecraft:vegetation_patch");f.put("replaceable",List.of("minecraft:stone"));
        f.put("ground_state",ground);f.put("vegetation_feature",Map.of("feature",Map.of("type","minecraft:no_op"),"placement",List.of()));
        f.put("surface",m%2==0?"floor":"ceiling");f.put("depth",m==3?33:6+m);
        f.put("extra_bottom_block_chance",0.0);f.put("vertical_range",8);f.put("vegetation_chance",0.0);
        f.put("xz_radius",1);f.put("extra_edge_column_chance",0.0);
        return new PlacedBlockFeature(Map.of("feature",f,"placement",List.of()),facts,BOUNDS);
    }
    private static void cold(FeatureRegion w,List<FeatureRegion.Chunk> chunks,Path folder)throws Exception{
        var registry=VanillaWorldRegistries.v26_4_1().biomes();
        var quart=new RuntimePalette(RuntimePalette.Kind.NOISE_BIOMES,registry.size(),registry.decode(new StringTag(BIOME)));
        var quarts=Collections.nCopies(2,quart);var center=new ChunkPos(0,0);
        var columns=new HashMap<ChunkPos,FreshStockDecoration.Column>();
        for(var at:FeatureDependencyPlan.window(center,1)){
            var neighbors=new HashMap<ChunkPos,List<RuntimePalette>>();
            for(var near:FeatureDependencyPlan.window(at,1))neighbors.put(near,quarts);
            var c=w.chunk(at.x()<<4,at.z()<<4);var prep=FeatureRegion.handoffPrepared(at,c,0L,neighbors);
            columns.put(at,new FreshStockDecoration.Column(prep.terrain(),prep.ticks()));
        }
        var built=FreshStockLighting.finish(center,columns,false,SavedChunkTicks.stockOwner(),0).document();
        try(var file=AnvilRegionFile.open(folder,0,0,true)){built.writeTo(file,AnvilCompression.DEFLATE,42);file.force();}
        try(var file=AnvilRegionFile.openReadOnly(folder,0,0)){
            var bytes=file.read(center).orElseThrow();check(Arrays.equals(bytes,built.bytes()),"cold FULL raw bytes");
            check(Arrays.equals(SavedTerrainColumns.blocks(ChunkNbtDocument.read(bytes),LEVEL),w.chunk(0,0).blocks),"cold FULL state array");
        }
    }
    private static long[] cols(FeatureFacts facts,BufferedReader nativeIn)throws Exception{
        var providers=new FeatureProviders(facts,new FeaturePredicates(facts,BOUNDS));
        var values=new FeatureProviders.Provider[]{providers.read(NAMES[0]),providers.read(NAMES[1]),providers.read(Map.of("id","minecraft:stone"))};
        var source=new NativeColumn[]{source(facts,NAMES[0]),source(facts,NAMES[1])};
        var scratch=new FeatureProviders.GroundColumn();
        var r=WorldgenRandom.legacy(12345L);var control=WorldgenRandom.legacy(12345L);
        int rows=0,raw=0;
        for(int k=0;k<3;k++)for(int mode=0;mode<48;mode++){
            int x=XS[mode%9],z=XS[(mode*7+3)%9],y=mode%5==0?XS[(mode*3)%9]:mode*13-312;
            int dy=mode%2==0?1:-1,n=mode%4==0?32:1+mode%31;
            var at=new Pos(x,y,z);check(values[k].groundColumn(at,dy,n,scratch),"pure column unavailable");
            float[] fast=new float[32],slow=new float[32];
            if(k<2){
                var noise=source[k];noise.fast.read(x,y,dy,z,noise.fastScale,false,n,fast);
                if(noise.slow!=null)noise.slow.read(x,y,dy,z,noise.slowScale,true,n,slow);
            }
            if(nativeIn!=null)check(next(nativeIn).equals("column|"+k+"|"+x+"|"+y+"|"+dy+"|"+z+"|"+n),"native header");
            for(int i=0;i<n;i++){
                int scalar=values[k].state(null,r,at.move(0,i*dy,0));
                check(scalar==scratch.states[i],"scalar vs column "+k+" "+mode+" "+i);
                if(k<2){
                    var noise=source[k];int py=y+i*dy;
                    float fp=noise.fastPoint.sample(x*(double)noise.fastScale,py*(double)noise.fastScale,z*(double)noise.fastScale);
                    check(Float.floatToRawIntBits(fp)==Float.floatToRawIntBits(fast[i]),"fast raw scalar bits");
                    if(k==1){
                        float sp=noise.slowPoint.sample(x*noise.slowScale,py*noise.slowScale,z*noise.slowScale);
                        check(Float.floatToRawIntBits(sp)==Float.floatToRawIntBits(slow[i]),"slow f32 raw scalar bits");
                    }
                }
                if(nativeIn!=null){
                    String expected=scalar+"|"+Integer.toUnsignedString(Float.floatToRawIntBits(fast[i]))+"|"+Integer.toUnsignedString(Float.floatToRawIntBits(slow[i]));
                    check(next(nativeIn).equals(expected),"native column state/raw bits "+k+" "+mode+" "+i);
                }
                rows++;if(k==0)raw++;if(k==1)raw+=2;
            }
        }
        long tail=r.nextLong();check(tail==control.nextLong(),"pure provider consumed placement RNG");
        if(nativeIn!=null)check(next(nativeIn).equals("rng|"+tail),"native RNG tail");
        check(!values[0].groundColumn(new Pos(0,0,0),1,33,scratch),"overlong column accepted");
        System.out.println(rows+" exact column/scalar states; "+raw+" raw f32 slots; unchanged placement RNG");
        return new long[]{rows,raw};
    }
    private static long[] measure(FeatureProviders.Provider[] providers,boolean column,FeatureProviders.GroundColumn scratch,
                                 com.sun.management.ThreadMXBean bean){
        var r=WorldgenRandom.legacy(7);long hash=1;
        long a=bean.getCurrentThreadAllocatedBytes(),c=bean.getCurrentThreadCpuTime(),t=System.nanoTime();
        for(int i=0;i<8192;i++){
            var p=providers[i&1];var at=new Pos((i*61)%2048-1024,(i*31)%128-64,(i*23)%2048-1024);
            int dy=(i&2)==0?1:-1,n=2+i%31;
            if(column){
                if(!p.groundColumn(at,dy,n,scratch))throw new AssertionError("unsupported column");
                for(int j=0;j<n;j++)hash=31*hash+scratch.states[j];
            }else for(int j=0;j<n;j++)hash=31*hash+p.state(null,r,at.move(0,j*dy,0));
        }
        long wall=System.nanoTime()-t,cpu=bean.getCurrentThreadCpuTime()-c,allocated=bean.getCurrentThreadAllocatedBytes()-a;
        return new long[]{wall,cpu,allocated,hash,r.nextLong()};
    }
    private static void bench(FeatureFacts facts){
        var table=new FeatureProviders(facts,new FeaturePredicates(facts,BOUNDS));
        var providers=new FeatureProviders.Provider[]{table.read(NAMES[0]),table.read(NAMES[1])};
        var scratch=new FeatureProviders.GroundColumn();var bean=java.lang.management.ManagementFactory.getPlatformMXBean(com.sun.management.ThreadMXBean.class);
        for(int i=0;i<5;i++){measure(providers,false,scratch,bean);measure(providers,true,scratch,bean);}
        for(int i=0;i<5;i++){
            long[] a,b;if(i%2==0){a=measure(providers,false,scratch,bean);b=measure(providers,true,scratch,bean);}
            else{b=measure(providers,true,scratch,bean);a=measure(providers,false,scratch,bean);}
            check(a[3]==b[3]&&a[4]==b[4],"benchmark states or RNG differ");
            System.out.printf(Locale.ROOT,"8192 columns old/new wall=%.3f/%.3f CPU=%.3f/%.3f allocation=%d/%d checksum=%016x%n",
                    a[0]/1e6,b[0]/1e6,a[1]/1e6,b[1]/1e6,a[2],b[2],a[3]);
        }
    }
    public static void main(String[] args)throws Exception{
        String f=System.getenv("CALCITE_TEST_FEATURE_FACTS"),s=System.getenv("CALCITE_TEST_SURFACE_ASSETS");
        if(f==null||s==null){StandaloneSkip.missing("CALCITE_TEST_FEATURE_FACTS, CALCITE_TEST_SURFACE_ASSETS");return;}
        var facts=FeatureFacts.open(Path.of(f));var surface=SurfaceAssets.open(Path.of(s));
        if(args.length==1&&args[0].equals("scalar")){cols(facts,null);return;}
        if(args.length==1&&args[0].equals("bench")){bench(facts);return;}
        try(var nativeIn=new BufferedReader(new InputStreamReader(new GZIPInputStream(Objects.requireNonNull(
                StockFeatureGroundColumnTest.class.getResourceAsStream("/calcite/world/native-feature-ground-column.tsv.gz"))),StandardCharsets.US_ASCII))){
            cols(facts,nativeIn);
            var folder=Files.createTempDirectory("native-ground-col");
            int edits=0;
            try{
                for(int k=0;k<3;k++)for(int m=0;m<4;m++){
                    var chunks=new ArrayList<FeatureRegion.Chunk>();var w=patchRegion(facts,surface,m,chunks);
                    var r=WorldgenRandom.legacy(81251L+(long)m*7);
                    boolean made=patch(facts,k,m).place(w,r,new Pos(15,m%2==0?17:14,15));long tail=r.nextLong();
                    check(next(nativeIn).equals("patch|"+k+"|"+m+"|"+made+"|"+tail),"native configured feature result/RNG "+k+","+m);
                    var changed=new HashMap<Pos,Integer>();
                    for(String row;(row=next(nativeIn)).equals("end")==false;){
                        var a=row.split("\\|");check(a.length==4,"native patch row");
                        changed.put(new Pos(Integer.parseInt(a[0]),Integer.parseInt(a[1]),Integer.parseInt(a[2])),Integer.parseInt(a[3]));
                    }
                    for(int z=-16;z<32;z++)for(int x=-16;x<32;x++)for(int y=0;y<32;y++){
                        var at=new Pos(x,y,z);int expected=changed.getOrDefault(at,baseline(m,x,y,z));
                        check(w.state(at)==expected,"native patch cell "+k+","+m+" at "+at);
                    }
                    edits+=changed.size();
                    Path lane=Files.createDirectory(folder.resolve(k+"-"+m));cold(w,chunks,lane);
                }
                check(nativeIn.readLine()==null,"extra native rows");
            }finally{try(var paths=Files.walk(folder)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
            System.out.println("12 native real explicit vegetation feature placements: "+edits+" edited cells, all 884736 states and 12 physical cold FULL columns, RNG exact");
        }
    }
}
