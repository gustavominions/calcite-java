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

/** Native actual stock ore placements, narrow columns and exact ownership controls. */
public final class StockOreColumnsTest {
    private static final NoiseTerrain.Level LEVEL=new NoiseTerrain.Level(-32,128);
    private static final int AIR=FeatureRegion.AIR,CAVE=SurfaceAssets.state("minecraft:cave_air"),
            STONE=SurfaceAssets.state("minecraft:stone"),DEEP=SurfaceAssets.state("minecraft:deepslate"),
            NETHER=SurfaceAssets.state("minecraft:netherrack"),WATER=SurfaceAssets.state("minecraft:water");
    private static volatile long blackhole;

    private static int terrain(int rel,int x,int z,int kind) {
        int pattern=(x*7+z*3+rel)&15;
        if(kind==2||kind==1&&rel>=16&&rel<112)return pattern==0?CAVE:AIR;
        if(pattern==1)return NETHER;
        if(pattern==2)return DEEP;
        if(pattern==3)return WATER;
        return STONE;
    }
    private static NoiseTerrain.Chunk body(int kind){
        int[] states=new int[128*256],heights=new int[256];
        Arrays.fill(heights,96);
        for(int rel=0;rel<128;rel++)for(int z=0;z<16;z++)for(int x=0;x<16;x++)
            states[(rel<<8)|(z<<4)|x]=terrain(rel,x,z,kind);
        return new NoiseTerrain.Chunk(LEVEL,states,heights,heights,
                IntStream.range(0,8).mapToObj(i->List.<Integer>of()).toList());
    }
    private static FeatureRegion region(FeatureFacts f,NoiseTerrain.Chunk body){
        var chunks=IntStream.range(0,9).mapToObj(i->new FeatureRegion.Chunk(body)).toList();
        return new FeatureRegion(0,0,f,chunks,1L,null,null,63,128);
    }
    private static PlacedBlockFeature placed(FeatureFacts f,Object config){
        return new PlacedBlockFeature(Map.of("feature",config,"placement",List.of()),f,new CarverProviders.Bounds(-32,128,63));
    }
    private static Object simpleOre(int size,Map<String,?> target,String state){
        return Map.of("type","minecraft:ore","size",(long)size,"discard_chance_on_air_exposure",0.0,
                "targets",List.of(Map.of("target",target,"state",state)));
    }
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
        var features=List.of(placed(f,"minecraft:ore_andesite"),placed(f,"minecraft:ore_tuff"),
                placed(f,"minecraft:ore_blackstone"),placed(f,"minecraft:ore_diamond_buried"),
                placed(f,simpleOre(12,Map.of("predicate_type","minecraft:always_true"),"minecraft:air")),
                placed(f,simpleOre(16,Map.of("predicate_type","minecraft:blockstate_match",
                        "block_state","minecraft:cave_air"),"minecraft:stone")),
                placed(f,simpleOre(12,Map.of("predicate_type","minecraft:random_block_match",
                        "block","minecraft:stone","probability",0.5),"minecraft:gold_ore")));
        var out=new ByteArrayOutputStream();
        int edits=0,successes=0;
        for(int kind=0;kind<3;kind++)for(boolean legacy:new boolean[]{false,true}){
            var r=region(f,body(kind));
            for(int id=0;id<features.size();id++){
                for(int[] origin:new int[][]{{8,-20,8},{15,16,15},{0,45,0},{7,76,7},{-1,1,-1}}){
                    long seed=id*17L+origin[0]*3L+origin[1]*5L+origin[2]*7L;
                    var rng=legacy?WorldgenRandom.legacy(seed):WorldgenRandom.xoroshiro(seed);
                    boolean ok=features.get(id).place(r,rng,new FeatureRegion.Pos(origin[0],origin[1],origin[2]));
                    if(ok)successes++;
                    word(out,ok?1:0);word(out,rng.nextInt());
                }
            }
            for(int cz=-1;cz<=1;cz++)for(int cx=-1;cx<=1;cx++){
                var c=r.chunk(cx*16,cz*16);
                int[] counts=new int[8];
                for(int at=0;at<c.blocks.length;at++)if(!c.properties.air(c.blocks[at]))counts[at>>12]++;
                check(Arrays.equals(counts,c.nonAir),"section occupation drift");
                for(int n:c.nonAir)word(out,n);
            }
            for(int rel=0;rel<128;rel++)for(int z=-16;z<32;z++)for(int x=-16;x<32;x++){
                int state=r.section(new FeatureRegion.Pos(x,rel-32,z));
                if(state!=terrain(rel,x&15,z&15,kind)){
                    word(out,x);word(out,rel-32);word(out,z);word(out,state);edits++;
                }
            }
            word(out,Integer.MIN_VALUE);
        }
        // This owner restriction is deliberately OUTSIDE the admitted fast
        // column path. Its first matching target must still raise the gate.
        var shared=region(f,body(0)).withSharedReadOnly();
        int[] before=shared.chunk(0,0).blocks.clone();
        try{
            features.getFirst().place(shared,WorldgenRandom.xoroshiro(81),new FeatureRegion.Pos(8,16,8));
            throw new AssertionError("shared write unexpectedly admitted");
        }catch(FeatureRegion.SharedWriteRequired expected){}
        check(Arrays.equals(before,shared.chunk(0,0).blocks),"shared write was not atomic");

        var imposter=region(f,body(0));
        var held=imposter.chunk(0,0);held.imposter=true;
        int[] saved=held.blocks.clone();
        try{
            features.getFirst().place(imposter,WorldgenRandom.xoroshiro(81),new FeatureRegion.Pos(8,16,8));
            throw new AssertionError("imposter write unexpectedly admitted");
        }catch(UnsupportedOperationException expected){
            check(expected.getMessage().contains("imposter"),"unexpected imposter rejection");
        }
        check(Arrays.equals(saved,held.blocks),"imposter write was not fenced");

        var below=region(f,body(0)).withBelowZeroWrites();
        int[] untouched=below.chunk(0,0).blocks.clone();
        check(!features.getFirst().place(below,WorldgenRandom.xoroshiro(81),new FeatureRegion.Pos(8,32,8)),
                "above-zero placement admitted");
        check(Arrays.equals(untouched,below.chunk(0,0).blocks),"above-zero write changed detached body");

        byte[] bytes=out.toByteArray();
        if(args.length==1){
            byte[] reference=Files.readAllBytes(Path.of(args[0]));
            check(Arrays.equals(bytes,reference),"native differs at byte "+Arrays.mismatch(reference,bytes));
        }
        String hash=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        check(successes==87&&edits==9312&&bytes.length==152424
                &&hash.equals("6d990b3c0f5a7fe0bfaef71c0ee6d6f875897a5e5000304125e9f8931cb40575"),
                "pinned Calx 0a957126 ore column transcript changed: "+hash);
        System.out.printf("210 placements, %d successful, %d raw block edits, %d bytes sha256 %s%n",successes,edits,bytes.length,hash);
    }

    /** Actual stock andesite feature, fresh held regions per batch. */
    private static void bench(FeatureFacts f,int kind,int count){
        var body=body(kind==3?1:kind);
        var feature=placed(f,"minecraft:ore_andesite");
        var pos=new FeatureRegion.Pos(8,kind==3?81:16,8);
        long[] times=new long[5];long hash=0;
        for(int batch=-3;batch<5;batch++){
            var r=region(f,body);
            long start=System.nanoTime(),val=0;
            for(int n=0;n<count;n++){
                var rng=WorldgenRandom.xoroshiro(17+n);
                boolean ok=feature.place(r,rng,pos);
                val+=rng.nextInt()+(ok?1:0);
            }
            long elapsed=System.nanoTime()-start;
            if(batch>=0){
                times[batch]=elapsed;
                hash+=val;
                for(int cz=-1;cz<=1;cz++)for(int cx=-1;cx<=1;cx++){
                    var c=r.chunk(cx*16,cz*16);
                    hash+=Arrays.hashCode(c.blocks);
                    hash+=Arrays.hashCode(c.nonAir);
                }
            }
        }
        blackhole=hash;Arrays.sort(times);
        System.out.printf("%d %d %.4f %d%n",kind,count,times[2]/1e6,hash);
    }
}
