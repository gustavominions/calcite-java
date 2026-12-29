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

/** Native detached region construction and actual stock feature placement. */
public final class StockRegionLoanTest {
    private static final int AIR=FeatureRegion.AIR,CAVE=SurfaceAssets.state("minecraft:cave_air"),
            VOID=FeatureRegion.VOID,STONE=SurfaceAssets.state("minecraft:stone"),
            WATER=SurfaceAssets.state("minecraft:water"),LEAVES=SurfaceAssets.state("minecraft:oak_leaves"),
            GRASS=SurfaceAssets.state("minecraft:grass_block");
    private static volatile long blackhole;

    private static int block(int rel,int height,int x,int z,int mode){
        if(mode!=3&&x==8&&z==8){
            if(rel==20)return GRASS;
            if(rel==21)return AIR;
        }
        if(mode==0)return rel<height-16?STONE:AIR;
        if(mode==1)return switch((x*7+z*3+rel)&7){
            case 0->AIR;case 1->CAVE;case 2->VOID;case 3->WATER;case 4->LEAVES;default->STONE;
        };
        if(mode==3)return AIR;
        return switch(rel>>4){
            case 0->STONE;case 1->WATER;case 2->CAVE;case 3->VOID;case 8->LEAVES;default->AIR;
        };
    }
    private static NoiseTerrain.Chunk body(NoiseTerrain.Level level,int mode){
        int h=level.height(),min=level.minY();
        int[] states=new int[h*256],floor=new int[256],surface=new int[256];
        for(int rel=0;rel<h;rel++)for(int z=0;z<16;z++)for(int x=0;x<16;x++)
            states[(rel<<8)|(z<<4)|x]=block(rel,h,x,z,mode);
        for(int i=0;i<256;i++){
            floor[i]=min+i*7%h;surface[i]=min+(i*11+h/2)%h;
        }
        var marked=IntStream.range(0,h/16).mapToObj(i->i%3==0?List.of(3,17,255):List.<Integer>of()).toList();
        return new NoiseTerrain.Chunk(level,states,floor,surface,marked);
    }
    private static FeatureRegion region(FeatureFacts f,NoiseTerrain.Chunk body){
        var chunks=IntStream.range(0,9).mapToObj(i->new FeatureRegion.Chunk(body)).toList();
        return new FeatureRegion(0,0,f,chunks,1L,null,null,63,body.level().height());
    }
    private static PlacedBlockFeature flower(FeatureFacts f,NoiseTerrain.Level l){
        return new PlacedBlockFeature(Map.of("feature","minecraft:flower_default","placement",List.of()),
                f,new CarverProviders.Bounds(l.minY(),l.height(),63));
    }
    private static void word(ByteArrayOutputStream out,int n){out.write(n);out.write(n>>>8);out.write(n>>>16);out.write(n>>>24);}
    private static void check(boolean ok,String label){if(!ok)throw new AssertionError(label);}
    private static void owned(FeatureRegion.Chunk c,ByteArrayOutputStream out){
        int[] counts=new int[c.nonAir.length];
        for(int i=0;i<c.blocks.length;i++)if(!c.properties.air(c.blocks[i]))counts[i>>12]++;
        check(Arrays.equals(counts,c.nonAir),"loan occupancy differs");
        for(int n:c.nonAir)word(out,n);
        for(int h:c.baseFloor)word(out,h);
        for(int h:c.baseSurface)word(out,h);
        for(var marks:c.post){
            word(out,marks.size());
            for(int m:marks)word(out,m);
        }
    }

    public static void main(String[] args)throws Exception{
        String ff=System.getenv("CALCITE_TEST_FEATURE_FACTS");
        if(ff==null)StandaloneSkip.missing("stock feature facts");
        var f=FeatureFacts.open(Path.of(ff));
        if(args.length>0&&args[0].equals("--bench")){
            bench(f,Integer.parseInt(args[1]),Integer.parseInt(args[2]));
            return;
        }
        var out=new ByteArrayOutputStream();
        int successes=0,raw=0;
        for(int[] p:new int[][]{{0,-64,384},{1,0,128},{2,-32,1056},{3,-64,384}}){
            int mode=p[0],min=p[1],height=p[2];
            var level=new NoiseTerrain.Level(min,height);
            var base=body(level,mode);
            var r=region(f,base);
            var center=r.chunk(0,0);
            owned(center,out);
            var rng=WorldgenRandom.xoroshiro(37);
            boolean ok=flower(f,level).place(r,rng,new FeatureRegion.Pos(8,min+21,8));
            if(ok)successes++;
            word(out,ok?1:0);word(out,rng.nextInt());
            owned(center,out);
            for(int rel=0;rel<height;rel++)for(int z=0;z<16;z++)for(int x=0;x<16;x++){
                word(out,r.section(new FeatureRegion.Pos(x,min+rel,z)));raw++;
                check(base.state(x,min+rel,z)==block(rel,height,x,z,mode),"borrowed base state changed");
            }
            int old=base.oceanFloor(0,0);
            center.baseFloor[0]++;
            center.post.getFirst().add(4095);
            check(base.oceanFloor(0,0)==old&&base.fluidUpdates(min>>4).equals(List.of(3,17,255)),
                    "generation height/marks aliased");
        }
        byte[] bytes=out.toByteArray();
        if(args.length==1){
            byte[] reference=Files.readAllBytes(Path.of(args[0]));
            check(Arrays.equals(bytes,reference),"native differs at byte "+Arrays.mismatch(bytes,reference));
        }
        String hash=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        check(successes==3&&raw==499712&&bytes.length==2018200
                &&hash.equals("b0cd1194a3f0a9ad1e991c95befe559f08c22045e1b11cf8509cb99aae3e2493"),
                "pinned Calx 0a957126 region loan transcript changed: "+hash);
        System.out.printf("%d actual stock flowers, %d raw loan states, %d bytes sha256 %s%n",successes,raw,bytes.length,hash);
    }

    /** Actual fresh held nine-column region construction and stock flower
     * placement. The immutable base already exists as in worldgen handoff. */
    private static void bench(FeatureFacts f,int mode,int count){
        var level=new NoiseTerrain.Level(-64,384);
        var base=body(level,mode);
        var feature=flower(f,level);
        var pos=new FeatureRegion.Pos(8,-43,8);
        long hash=0;
        long[] times=new long[5],cpu=new long[5];
        var thread=java.lang.management.ManagementFactory.getThreadMXBean();
        for(int i=-3;i<5;i++){
            long start=System.nanoTime(),startCpu=thread.getCurrentThreadCpuTime(),val=0;
            for(int n=0;n<count;n++){
                var r=region(f,base);var rng=WorldgenRandom.xoroshiro(n+17);
                boolean placed=feature.place(r,rng,pos);
                val+=rng.nextInt()+(placed?1:0)+r.state(pos);
                for(var c:List.of(r.chunk(0,0),r.chunk(-16,-16)))val+=Arrays.hashCode(c.nonAir);
            }
            long elapsed=System.nanoTime()-start,elapsedCpu=thread.getCurrentThreadCpuTime()-startCpu;
            if(i>=0){times[i]=elapsed;cpu[i]=elapsedCpu;hash+=val;}
        }
        blackhole=hash;Arrays.sort(times);Arrays.sort(cpu);
        System.out.printf("%d %d %.4f %.4f %d%n",mode,count,times[2]/1e6,cpu[2]/1e6,hash);
    }
}
