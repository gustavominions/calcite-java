package calcite.world;

import calcite.data.JsonReader;
import calcite.test.StandaloneSkip;
import calcite.world.FeatureRegion.Pos;
import java.nio.file.Path;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import static calcite.world.WorldChunk.Heightmap.*;

public final class WideFeatureRegionTest {
    public static void main(String[] args) throws Exception {
        String path=System.getenv("CALCITE_TEST_FEATURE_FACTS");
        if(path==null) { StandaloneSkip.missing("CALCITE_TEST_FEATURE_FACTS"); return; }
        var facts=FeatureFacts.open(Path.of(path));
        var stock=ChunkProperties.vanilla26_4_1();
        var p=stock.withAppendedStates(Collections.nCopies(70001-stock.stateCount(),
                new ChunkProperties.CustomState(false,false,false,false,true)));
        var level=new NoiseTerrain.Level(0,16);
        var center=new ChunkPos(0,0);
        var n=new HashMap<ChunkPos,List<RuntimePalette>>();
        for(var at:FeatureDependencyPlan.window(center,1))
            n.put(at,List.of(new RuntimePalette(RuntimePalette.Kind.NOISE_BIOMES,p.biomeCount(),p.plainsBiome())));
        int stone=SurfaceAssets.state("minecraft:stone");
        var bounds=new CarverProviders.Bounds(0,16,0);
        var predicates=new FeaturePredicates(facts,bounds);
        var solid=predicates.read(Map.of("type","solid"));
        var blocks=predicates.read(Map.of("type","volume_match","min",List.of(0L,0L,0L),"max",List.of(0L,0L,0L),
                "match",Map.of("type","matching_blocks","blocks","minecraft:stone")));
        var replaceable=predicates.read(Map.of("type","volume_match","min",List.of(0L,0L,0L),"max",List.of(0L,0L,0L),
                "match",Map.of("type","replaceable")));
        var wp=new Pos(10,0,9); var at=new Pos(4,10,4); var empty=new Pos(5,5,5);
        var base=FlatTerrain.registeredColumn(level,new int[]{70000},p);
        var chunks=java.util.stream.IntStream.range(0,9).mapToObj(i->new FeatureRegion.Chunk(base)).toList();
        var region=new FeatureRegion(0,0,facts,chunks,0,null,null,0,16);
        if(!chunks.get(4).wide||region.state(wp)!=70000||region.set(wp,stone,2)||region.state(wp)!=70000)
            throw new AssertionError("wide source or unsafe stock side effects");
        if(!region.set(at,stone,2)||!solid.at(region,at)||!blocks.at(region,at)||blocks.at(region,empty)||!replaceable.at(region,empty))
            throw new AssertionError("wide predicate branch");
        for(var h:List.of(WORLD_SURFACE,OCEAN_FLOOR,MOTION_BLOCKING,MOTION_BLOCKING_NO_LEAVES)) {
            if(region.height(h,4,4)!=11||region.height(h,10,9)!=1)throw new AssertionError("wide height "+h);
        }
        var ground=new Pos(8,9,8);region.set(ground,stone,2);
        var patch=JsonReader.parseFrame("""
                {"placement":[],"feature":{"type":"minecraft:vegetation_patch","depth":3,"extra_bottom_block_chance":0,
                "extra_edge_column_chance":0,"ground_state":{"type":"minecraft:noise","noise":{"base_amplitude":1,
                "base_octave":0},"scale":0.1,"seed":1,"states":["minecraft:moss_block"]},"replaceable":["minecraft:stone"],
                "surface":"floor","vegetation_chance":0,"vegetation_feature":{"feature":{"type":"minecraft:no_op"},
                "placement":[]},"vertical_range":5,"xz_radius":{"type":"minecraft:constant","value":0}}}
                """);
        if(!new PlacedBlockFeature(patch,facts,bounds).place(region,WorldgenRandom.legacy(301),ground.move(0,1,0))
                ||region.state(ground)!=SurfaceAssets.state("minecraft:moss_block"))throw new AssertionError("wide vegetation");
        var finished=FeatureRegion.handoff(center,chunks.get(4),0,n).terrain().column();
        if(finished.block(10,0,9)!=70000||finished.block(4,10,4)!=stone||finished.height(WORLD_SURFACE,4,4)!=11)
            throw new AssertionError("wide decorated handoff");
        var promoted=new FeatureRegion.Chunk(FlatTerrain.registeredColumn(level,new int[0],p));
        if(promoted.wide)throw new AssertionError("wide before first high state");
        promoted.store(at,70000);promoted.update(at,70000);
        if(promoted.height(OCEAN_FLOOR,4,4)!=11 || promoted.state(at)!=70000)throw new AssertionError("promotion");
        promoted.store(at,0);promoted.update(at,0);
        if(!promoted.wide||promoted.height(OCEAN_FLOOR,4,4)!=0||promoted.state(at)!=0)throw new AssertionError("lost promotion");
        try { promoted.store(at,70001); throw new AssertionError("unregistered state accepted"); }
        catch(IllegalArgumentException expected) { if(promoted.state(at)!=0)throw new AssertionError("partial write"); }
        System.out.println("wide decoration: predicates, heights, vegetation, promotion and handoff");
    }
}
