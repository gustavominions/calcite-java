package calcite.world;

import calcite.test.StandaloneSkip;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.stream.IntStream;

/** Actual registered Nether count-on-every-layer placement, native output and optional A/B. */
public final class StockLayerPlacementTest {
    private static final String[] NAMES={"minecraft:nether_sprouts","minecraft:warped_forest_vegetation",
            "minecraft:crimson_forest_vegetation"};
    private static final int BEDROCK=SurfaceAssets.state("minecraft:bedrock"),
            NETHERRACK=SurfaceAssets.state("minecraft:netherrack"),
            WARPED=SurfaceAssets.state("minecraft:warped_nylium"),
            CRIMSON=SurfaceAssets.state("minecraft:crimson_nylium"),
            WATER=SurfaceAssets.state("minecraft:water"),LAVA=SurfaceAssets.state("minecraft:lava"),
            SLAB=SurfaceAssets.state("minecraft:oak_slab"),CAVE=SurfaceAssets.state("minecraft:cave_air");
    private static volatile long blackhole;

    private static int terrain(int rel,int height,int x,int z,int nylium,boolean soil){
        if(rel==0||rel==height-1&&(x+z&3)==0)return BEDROCK;
        int row=rel&63,seam=(x*3+z*5)&7;
        if(row>=1&&row<=4)return soil&&row==4&&seam!=0?nylium:NETHERRACK;
        if(row==5&&seam==2)return WATER;
        if(row==6&&seam==4)return LAVA;
        if(row==20&&seam==7)return SLAB;
        if(row==18&&seam==1)return CAVE;
        return FeatureRegion.AIR;
    }
    private static FeatureRegion region(FeatureFacts f,NoiseTerrain.Level level,int kind,boolean soil){
        int[] states=new int[level.height()*256],heights=new int[256];
        Arrays.fill(heights,level.minY());
        for(int rel=0;rel<level.height();rel++)for(int z=0;z<16;z++)for(int x=0;x<16;x++)
            states[(rel<<8)|(z<<4)|x]=terrain(rel,level.height(),x,z,kind==2?CRIMSON:WARPED,soil);
        var post=IntStream.range(0,level.height()/16).mapToObj(i->List.<Integer>of()).toList();
        var base=new NoiseTerrain.Chunk(level,states,heights,heights,post);
        var chunks=IntStream.range(0,9).mapToObj(i->new FeatureRegion.Chunk(base)).toList();
        return new FeatureRegion(0,0,f,chunks,1L,null,null,63,level.height())
                .withBlockBiomes((x,y,z)->biome(kind));
    }
    private static String biome(int kind){return kind==2?"minecraft:crimson_forest":"minecraft:warped_forest";}
    private static void word(ByteArrayOutputStream out,int n){out.write(n);out.write(n>>>8);out.write(n>>>16);out.write(n>>>24);}
    private static void check(boolean ok,String label){if(!ok)throw new AssertionError(label);}

    public static void main(String[] args)throws Exception{
        String ff=System.getenv("CALCITE_TEST_FEATURE_FACTS");
        if(ff==null)StandaloneSkip.missing("stock feature facts");
        var f=FeatureFacts.open(Path.of(ff));
        if(args.length>0&&args[0].equals("--bench")){
            bench(f,Integer.parseInt(args[1]),Integer.parseInt(args[2]));
            return;
        }
        boolean nativePlan=args.length==1&&args[0].equals("--native-plan");
        var out=new ByteArrayOutputStream();
        int edits=0;
        for(int[] profile:new int[][]{{0,128,1},{-64,384,1},{0,1056,1},{0,1056,0}}){
            var level=new NoiseTerrain.Level(profile[0],profile[1]);
            for(int kind=0;kind<3;kind++){
                boolean soil=profile[2]!=0;
                int nylium=kind==2?CRIMSON:WARPED;
                var region=region(f,level,kind,soil);
                if(nativePlan)region.withNativePlacementPlan();
                var schedule=FeatureSchedule.stock(f,List.of(biome(kind)));
                check(schedule.enabled(biome(kind),NAMES[kind]),"stock schedule missing "+NAMES[kind]);
                var placed=new PlacedBlockFeature(NAMES[kind],f,new CarverProviders.Bounds(level.minY(),level.height(),63));
                var rng=WorldgenRandom.xoroshiro(17+kind);
                boolean ok=placed.registered(region,rng,new FeatureRegion.Pos(0,level.minY(),0),schedule,NAMES[kind]);
                word(out,ok?1:0);word(out,rng.nextInt());
                for(int rel=0;rel<level.height();rel++)for(int z=-16;z<32;z++)for(int x=-16;x<32;x++){
                    int state=region.state(new FeatureRegion.Pos(x,level.minY()+rel,z));
                    int before=terrain(rel,level.height(),x&15,z&15,nylium,soil);
                    if(state!=before){word(out,x);word(out,level.minY()+rel);word(out,z);word(out,state);edits++;}
                }
                word(out,Integer.MIN_VALUE);
            }
        }
        byte[] bytes=out.toByteArray();
        if(args.length==1&&!nativePlan){
            byte[] reference=Files.readAllBytes(Path.of(args[0]));
            check(Arrays.equals(bytes,reference),"native differs at byte "+Arrays.mismatch(reference,bytes));
        }
        String hash=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        check(edits==3323&&bytes.length==53312
                &&hash.equals("d973c499489f4e7688de9c5754e68e5c870dc2b7c893e2eba8be970bc1dd8122"),
                "pinned Calx 0a957126 layer placement transcript changed: "+hash);
        System.out.printf("12 actual stock registered feature runs, %d block edits, %d bytes sha256 %s%n",edits,bytes.length,hash);
    }

    /** Repeated actual stock caller on non-nylium levels, so no mutation between trials. */
    private static void bench(FeatureFacts f,int height,int count){
        var level=new NoiseTerrain.Level(0,height);
        var region=region(f,level,1,false);
        var schedule=FeatureSchedule.stock(f,List.of(biome(1)));
        var feature=new PlacedBlockFeature(NAMES[1],f,new CarverProviders.Bounds(0,height,63));
        var pos=new FeatureRegion.Pos(0,0,0);
        long hash=0;
        for(int i=0;i<count;i++){
            var rng=WorldgenRandom.xoroshiro(i);
            check(!feature.registered(region,rng,pos,schedule,NAMES[1]),"negative stock vegetation changed terrain");
            hash+=rng.nextInt();
        }
        blackhole=hash;
        long start=System.nanoTime();
        hash=0;
        for(int i=0;i<count;i++){
            var rng=WorldgenRandom.xoroshiro(0x12345+i);
            check(!feature.registered(region,rng,pos,schedule,NAMES[1]),"negative stock vegetation changed terrain");
            hash+=rng.nextInt();
        }
        long elapsed=System.nanoTime()-start;blackhole=hash;
        System.out.printf("%d %d %.4f %d%n",height,count,elapsed/1e6,hash);
    }
}
