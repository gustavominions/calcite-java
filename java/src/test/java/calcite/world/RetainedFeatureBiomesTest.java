package calcite.world;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class RetainedFeatureBiomesTest {
    public static void main(String[] args) {
        var level=new NoiseTerrain.Level(0,16);
        var center=new ChunkPos(0,0);
        long seed=0;
        String plains="minecraft:plains",dripstone="minecraft:dripstone_caves";
        var fixed=ClimateBiomeSource.read(Map.of("type","minecraft:fixed","biome",plains));
        var cohorts=new DetachedFeatureBiomes(fixed.resolver(new ClimateRouter("minecraft:overworld",seed)),level,seed);
        var columns=new HashMap<ChunkPos,List<String>>();
        for(int cz=-1;cz<=1;cz++)for(int cx=-1;cx<=1;cx++) {
            var cells=new ArrayList<String>();
            for(int qx=0;qx<4;qx++)for(int qy=0;qy<4;qy++)for(int qz=0;qz<4;qz++)
                cells.add(cx*4+qx<2?plains:dripstone);
            columns.put(new ChunkPos(cx,cz),List.copyOf(cells));
        }
        var first=new DetachedFeatureBiomes.View(Map.copyOf(columns),center,level);
        cohorts.retain(center,first);
        var next=cohorts.capture(center);
        var zoom=BiomeZoom.forSeed(seed);
        int changes=0;
        for(int x=0;x<16;x++)for(int y=0;y<16;y++)for(int z=0;z<16;z++) {
            var q=zoom.corner(x,y,z);
            String original=first.at(q.x(),q.y(),q.z());
            if(!original.equals(next.at(q.x(),q.y(),q.z())))changes++;
            if(!original.equals(cohorts.blockAt(x,y,z)))throw new AssertionError("retained chunk lost its original biomes");
            if((x%4|y%4|z%4)==0 && !original.equals(next.at(x>>2,y>>2,z>>2)))
                throw new AssertionError("new neighbors lost quart samples of the retained chunk");
        }
        if(changes==0)throw new AssertionError("fixture must distinguish a second zoom");
        cohorts.retain(center,next);
        var q=zoom.corner(7,8,7);
        if(!first.at(q.x(),q.y(),q.z()).equals(cohorts.blockAt(7,8,7)))
            throw new AssertionError("retaining again changed the original lookup");
        System.out.println("retained feature biomes preserve original blocks and expose sampled quarts");
    }
}
