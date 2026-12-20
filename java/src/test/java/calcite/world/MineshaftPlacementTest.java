package calcite.world;

import calcite.test.StandaloneSkip;
import calcite.wire.NbtCodec.IntTag;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

public final class MineshaftPlacementTest {
    public static void main(String[] args) throws Exception {
        String features=System.getenv("CALCITE_TEST_FEATURE_FACTS");
        if(features==null) StandaloneSkip.missing("CALCITE_TEST_FEATURE_FACTS");
        var facts=FeatureFacts.open(Path.of(features));
        for(int type=0;type<2;type++) verifyCorridor(facts,type);
    }

    private static void verifyCorridor(FeatureFacts facts,int type) {
        var level=new NoiseTerrain.Level(-64,64);
        var chunks=new ArrayList<FeatureRegion.Chunk>();
        var states=new int[64*256];
        Arrays.fill(states,SurfaceAssets.state("minecraft:stone"));
        for(int i=0;i<9;i++) {
            var terrain=new NoiseTerrain.Chunk(level,states,new int[256],new int[256],
                    List.of(List.of(),List.of(),List.of(),List.of()));
            chunks.add(new FeatureRegion.Chunk(terrain));
        }
        var region=FeatureRegion.withRetainedBiomes(0,0,facts,chunks,0L,(x,y,z)->"minecraft:plains",null,63,64);
        var piece=new StructureStarts.Piece("minecraft:mscorridor",new StructureStarts.Box(4,-40,2,6,-38,6),
                0,0,Map.of("MST",new IntTag(type),"Num",new IntTag(1)));
        new MineshaftPlacement(region,facts,0,0).place(piece,WorldgenRandom.xoroshiro(0L));
        List<Integer> marks=chunks.get(4).post.get(1);
        List<Integer> expected=List.of(packed(4,-40,4),packed(4,-39,4),packed(6,-40,4),packed(6,-39,4));
        if(marks.size()<4||!marks.subList(0,4).equals(expected))
            throw new AssertionError("mineshaft fence shape marks: "+marks);
        String fence=type==0?"minecraft:oak_fence":"minecraft:dark_oak_fence";
        if(!FeatureFacts.block(region.state(new FeatureRegion.Pos(4,-40,4))).equals(fence))
            throw new AssertionError("mineshaft fence state");
    }

    private static int packed(int x,int y,int z) { return (x&15)|((y&15)<<4)|((z&15)<<8); }
}
