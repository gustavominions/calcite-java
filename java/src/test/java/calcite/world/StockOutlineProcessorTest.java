package calcite.world;

import calcite.test.StandaloneSkip;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.StringTag;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

/** Exact stock outline fullness and actual detached lava-submerged template processor. */
public final class StockOutlineProcessorTest {
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static void word(ByteArrayOutputStream out,int v){
        out.write(v);out.write(v>>>8);out.write(v>>>16);out.write(v>>>24);
    }
    public static void main(String[] args)throws Exception{
        String path=System.getenv("CALCITE_TEST_FEATURE_FACTS");
        if(path==null)StandaloneSkip.missing("feature facts");
        var facts=FeatureFacts.open(Path.of(path));
        var level=new NoiseTerrain.Level(0,16);
        var base=new NoiseTerrain.Chunk(level,new int[4096],new int[256],new int[256],List.of(List.of()));
        var chunks=IntStream.range(0,9).mapToObj(i->new FeatureRegion.Chunk(base)).toList();
        var region=new FeatureRegion(0,0,facts,chunks,0L,null,null,0,16);
        var processor=new StockStructureProcessors(facts,region);
        var processorDef=Map.of("processor_type","minecraft:lava_submerged_block");
        var data=new CompoundTag(Map.of("kept",new StringTag("stock structure processor witness")));
        int lava=SurfaceAssets.state("minecraft:lava"),flow=FeatureFacts.property(lava,"level","7"),
                stone=SurfaceAssets.state("minecraft:stone");
        check(flow>=0&&flow!=lava,"distinct stock flowing lava state");
        int[] where={lava,flow,stone};
        for(int i=0;i<where.length;i++){
            var pos=new FeatureRegion.Pos(2+i,4,2);
            region.set(pos,where[i],2);check(region.state(pos)==where[i],"detached location state");
        }
        int states=VanillaWorldRegistries.v26_4_1().blockStates().size(),outlineFull=0,collisionFull=0;
        int flipFull=0,flipNotFull=0,replaced=0,retained=0;
        var out=new ByteArrayOutputStream();word(out,states);
        for(int state=0;state<states;state++){
            boolean collision=facts.collisionFull(state),outline=StockOutlineFacts.full(facts,state);
            out.write(collision?1:0);out.write(outline?1:0);
            collisionFull+=collision?1:0;outlineFull+=outline?1:0;
            if(collision!=outline){if(outline)flipFull++;else flipNotFull++;}
            for(int i=0;i<where.length;i++){
                var original=new StockStructureProcessors.Block(2+i,4,2,state,data);
                var result=processor.apply(processorDef,original,0,0,0,0);
                boolean shouldReplace=i<2&&!outline;
                check(result!=null&&result.x()==original.x()&&result.y()==original.y()&&result.z()==original.z()
                        &&result.data()==data&&result.state()==(shouldReplace?lava:state),"detached processor state "+state+" location "+i);
                check(region.state(new FeatureRegion.Pos(2+i,4,2))==where[i],"processor unexpectedly mutates region");
                word(out,result.state());if(shouldReplace)replaced++;else retained++;
            }
        }
        byte[] raw=out.toByteArray();
        if(args.length==1){
            byte[] expected=Files.readAllBytes(Path.of(args[0]));
            check(Arrays.equals(raw,expected),"native outline/processor transcript differs at "+Arrays.mismatch(raw,expected));
        }
        String hash=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(raw));
        check(states==37840&&collisionFull==3475&&outlineFull==3516&&flipFull==41&&flipNotFull==0
                &&replaced==68648&&retained==44872&&raw.length==529764
                &&hash.equals("b0c2fd250eb6837806664f0ce64a600cd35b0fd9082004370d2a9ac2b3ad5825"),
                "pinned native stock outline processor transcript changed");
        System.out.printf("native stock outline processor: %d states, %d collision-full / %d outline-full; %d outline-only / %d collision-only; %d replace branches, %d retain branches; %d bytes SHA %s%n",
                states,collisionFull,outlineFull,flipFull,flipNotFull,replaced,retained,raw.length,hash);
    }
}
