package calcite.world;

import java.util.Arrays;
import java.util.List;
import static calcite.world.FlatWorldSettings.Layer;

/** A flat seed is read-only; each terrain/decoration job must still own independent mutable state. */
public final class FlatRegionCopyTest {
    public static void main(String[] args) {
        var bounds=new NoiseTerrain.Level(-64,64);
        verify(bounds,List.of());
        verify(bounds,List.of(new Layer(2,"minecraft:water"),new Layer(4,"minecraft:ice"),
                new Layer(10,"minecraft:air"),new Layer(3,"minecraft:stone"),new Layer(80,"minecraft:dirt")));
    }

    private static void verify(NoiseTerrain.Level bounds,List<Layer> layers) {
        var settings=new FlatWorldSettings(layers,"minecraft:plains",null,false,false);
        var seed=settings.column(bounds,true);
        var actual=new FeatureRegion.Chunk(bounds,seed);
        var neighbor=new FeatureRegion.Chunk(bounds,seed);
        var source=new FeatureRegion.Chunk(settings.terrain(bounds,true));
        if(!Arrays.equals(source.blocks,actual.blocks)||!Arrays.equals(source.nonAir,actual.nonAir)||
                !Arrays.equals(source.baseSurface,actual.baseSurface)||!Arrays.equals(source.baseFloor,actual.baseFloor)||
                !source.post.equals(actual.post))throw new AssertionError("flat terrain differs from generic initialization");
        int top=bounds.topExclusive()-1;
        var pos=new FeatureRegion.Pos(1,top,-7);
        int previous=neighbor.state(pos);
        actual.store(pos,previous==0?1:0);
        actual.post.getFirst().add(57);
        if(actual.state(pos)==previous||neighbor.state(pos)!=previous||!neighbor.post.getFirst().isEmpty())
            throw new AssertionError("flat columns share an overlay");
    }
}
