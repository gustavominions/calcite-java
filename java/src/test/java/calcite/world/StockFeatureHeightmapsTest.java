package calcite.world;

import calcite.test.StandaloneSkip;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

/** Actual detached forest rock, peak updates and all four final heightmaps. */
public final class StockFeatureHeightmapsTest {
    private static final int AIR=FeatureRegion.AIR,CAVE=SurfaceAssets.state("minecraft:cave_air"),
            BEDROCK=SurfaceAssets.state("minecraft:bedrock"),STONE=SurfaceAssets.state("minecraft:stone"),
            DIRT=SurfaceAssets.state("minecraft:dirt"),LEAVES=SurfaceAssets.state("minecraft:oak_leaves"),
            WATER=SurfaceAssets.state("minecraft:water"),LAVA=SurfaceAssets.state("minecraft:lava"),
            SLAB=SurfaceAssets.state("minecraft:oak_slab"),GRASS=SurfaceAssets.state("minecraft:short_grass");
    private static final WorldChunk.Heightmap[] KINDS={WorldChunk.Heightmap.WORLD_SURFACE,WorldChunk.Heightmap.OCEAN_FLOOR,
            WorldChunk.Heightmap.MOTION_BLOCKING,WorldChunk.Heightmap.MOTION_BLOCKING_NO_LEAVES};
    private static volatile long blackhole;

    private static int terrain(int rel,int height,int x,int z,int mode) {
        if(mode==1)return AIR;
        if(mode==2)return rel<height-5?STONE:rel==height-5?DIRT:AIR;
        int pattern=(x*13+z*7)&15;
        if(rel==0&&pattern!=0)return BEDROCK;
        if(rel==20&&(pattern!=0||x==8&&z==8))return DIRT;
        if(rel==19&&pattern!=0)return STONE;
        if(rel==height-10){
            if(pattern==1)return LEAVES;
            if(pattern==2)return WATER;
            if(pattern==3)return LAVA;
            if(pattern==4)return SLAB;
            if(pattern==5)return GRASS;
        }
        if(rel==height-5&&pattern==6)return CAVE;
        if(rel==height-20&&pattern==7)return STONE;
        return AIR;
    }
    private static NoiseTerrain.Chunk body(NoiseTerrain.Level level,int mode){
        int[] states=new int[level.height()*256],heights=new int[256];
        Arrays.fill(heights,level.minY());
        for(int rel=0;rel<level.height();rel++)for(int z=0;z<16;z++)for(int x=0;x<16;x++)
            states[(rel<<8)|(z<<4)|x]=terrain(rel,level.height(),x,z,mode);
        var post=IntStream.range(0,level.height()/16).mapToObj(i->List.<Integer>of()).toList();
        return new NoiseTerrain.Chunk(level,states,heights,heights,post);
    }
    private static FeatureRegion region(FeatureFacts f,NoiseTerrain.Chunk body){
        var chunks=IntStream.range(0,9).mapToObj(i->new FeatureRegion.Chunk(body)).toList();
        return new FeatureRegion(0,0,f,chunks,1L,null,null,63,body.level().height());
    }
    private static PlacedBlockFeature feature(FeatureFacts f,NoiseTerrain.Level level){
        return new PlacedBlockFeature(Map.of("feature","minecraft:forest_rock","placement",List.of()),
                f,new CarverProviders.Bounds(level.minY(),level.height(),63));
    }
    private static void word(ByteArrayOutputStream out,int n){out.write(n);out.write(n>>>8);out.write(n>>>16);out.write(n>>>24);}
    private static void check(boolean ok,String label){if(!ok)throw new AssertionError(label);}
    private static void maps(FeatureRegion r,ByteArrayOutputStream out){
        for(var kind:KINDS)for(int z=0;z<16;z++)for(int x=0;x<16;x++)word(out,r.height(kind,x,z));
    }

    public static void main(String[] args)throws Exception{
        String ff=System.getenv("CALCITE_TEST_FEATURE_FACTS");
        if(ff==null)StandaloneSkip.missing("stock feature facts");
        var f=FeatureFacts.open(Path.of(ff));
        if(args.length>0&&args[0].equals("--bench")){
            bench(f,Integer.parseInt(args[1]),Integer.parseInt(args[2]),args.length==4);
            return;
        }
        var out=new ByteArrayOutputStream();
        int changed=0;
        for(int[] profile:new int[][]{{0,128,0,0},{-64,384,0,1},{0,1056,0,1},{0,384,1,0},{0,128,2,0}}){
            var level=new NoiseTerrain.Level(profile[0],profile[1]);
            int bottom=level.minY(),height=level.height();
            int mode=profile[2];
            boolean partial=profile[3]!=0;
            var r=region(f,body(level,mode));
            word(out,r.peekHeight(WorldChunk.Heightmap.MOTION_BLOCKING,1,2));
            if(partial)word(out,r.height(WorldChunk.Heightmap.MOTION_BLOCKING,1,2));
            var rng=WorldgenRandom.xoroshiro(37);
            boolean ok=feature(f,level).place(r,rng,new FeatureRegion.Pos(8,mode==2?bottom+height-4:bottom+24,8));
            word(out,ok?1:0);word(out,rng.nextInt());
            maps(r,out);
            for(int[] edit:new int[][]{{3,bottom+height-1,4,LEAVES},{3,bottom+height-1,4,WATER},
                    {3,bottom+height-1,4,STONE},{3,bottom+height-1,4,AIR},{0,bottom+height-2,0,STONE},
                    {0,bottom+height-2,0,AIR},{1,bottom+height-10,0,AIR}}){
                check(r.set(new FeatureRegion.Pos(edit[0],edit[1],edit[2]),edit[3],2),"stock edit refused");
                maps(r,out);
            }
            for(int rel=0;rel<height;rel++)for(int z=0;z<16;z++)for(int x=0;x<16;x++){
                int state=r.state(new FeatureRegion.Pos(x,bottom+rel,z));
                if(state!=terrain(rel,height,x,z,mode)){word(out,x);word(out,bottom+rel);word(out,z);word(out,state);changed++;}
            }
            word(out,Integer.MIN_VALUE);
        }
        byte[] bytes=out.toByteArray();
        if(args.length==1){
            byte[] reference=Files.readAllBytes(Path.of(args[0]));
            check(Arrays.equals(bytes,reference),"native differs at byte "+Arrays.mismatch(reference,bytes));
        }
        String hash=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        check(changed==33&&bytes.length==164456
                &&hash.equals("57629990d9e987bff71e22240337ab3244e288f3369b3437b4301b45c3a85cec"),
                "pinned Calx 0a957126 feature heightmap transcript changed: "+hash);
        System.out.printf("5 forest rock profiles, %d physical changes, 40960 final height entries, %d bytes sha256 %s%n",
                changed,bytes.length,hash);
    }

    /** Only the actual caller is timed. Each center is fresh (no cached final maps).
     * The central forest rock cannot reach shared, unchanged neighbor columns. */
    private static void bench(FeatureFacts f,int height,int batches,boolean dense){
        var level=new NoiseTerrain.Level(-64,height);
        var body=body(level,dense?2:0);
        var outer=new FeatureRegion.Chunk(body);
        var feature=feature(f,level);
        var pos=new FeatureRegion.Pos(8,dense?level.topExclusive()-4:level.minY()+24,8);
        int batch=24;
        long[] times=new long[batches];
        long hash=0;
        for(int n=-batches;n<batches;n++){
            var regions=new FeatureRegion[batch];
            var rng=new WorldgenRandom[batch];
            for(int j=0;j<batch;j++){
                var center=new FeatureRegion.Chunk(body);
                regions[j]=new FeatureRegion(0,0,f,List.of(outer,outer,outer,outer,center,outer,outer,outer,outer),
                        1L,null,null,63,height);
                rng[j]=WorldgenRandom.xoroshiro(17+Math.abs(n)*batch+j);
            }
            long start=System.nanoTime();
            for(int j=0;j<batch;j++)check(feature.place(regions[j],rng[j],pos),"forest rock refused");
            long elapsed=System.nanoTime()-start;
            if(n>=0){
                times[n]=elapsed;
                for(int j=0;j<batch;j++){
                    hash+=rng[j].nextInt();
                    for(var kind:KINDS)hash+=regions[j].height(kind,8,8);
                }
            }
        }
        blackhole=hash;
        Arrays.sort(times);
        double median=batches%2==0?(times[batches/2-1]+times[batches/2])/2e6:times[batches/2]/1e6;
        System.out.printf("%d %d %.4f %d%n",height,batch,median,hash);
    }
}
