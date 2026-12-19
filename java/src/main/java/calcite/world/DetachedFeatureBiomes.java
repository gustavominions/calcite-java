package calcite.world;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class DetachedFeatureBiomes {
    private final ClimateBiomeSource.Resolver source;
    private final NoiseTerrain.Level level;
    private final BiomeZoom zoom;
    private final Map<ChunkPos,List<String>> fresh=new HashMap<>(),kept=new HashMap<>();

    DetachedFeatureBiomes(ClimateBiomeSource.Resolver source,NoiseTerrain.Level level,long seed) {
        this.source=source;this.level=level;zoom=BiomeZoom.forSeed(seed);
    }

    View capture(ChunkPos center) {
        var around=new HashMap<ChunkPos,List<String>>();
        for(int dz=-2;dz<=2;dz++)for(int dx=-2;dx<=2;dx++) {
            var pos=new ChunkPos(center.x()+dx,center.z()+dz);
            var retained=kept.get(pos);
            around.put(pos,retained==null?fresh.computeIfAbsent(pos,
                    p->source.chunk(p,level.minY(),level.height())):retained);
        }
        return new View(around,center,level);
    }

    void retain(ChunkPos pos,View snapshot) {
        if(kept.containsKey(pos))return;
        // Retained chunks expose block biomes sampled at quart origins, not their old noise biomes.
        var quarts=new ArrayList<String>(level.height()*4);
        int x0=pos.x()<<4,z0=pos.z()<<4;
        for(int y0=level.minY();y0<level.topExclusive();y0+=16)
            for(int x=0;x<16;x+=4)for(int y=0;y<16;y+=4)for(int z=0;z<16;z+=4) {
                var quart=zoom.corner(x0+x,y0+y,z0+z);
                quarts.add(snapshot.at(quart.x(),quart.y(),quart.z()));
            }
        kept.put(pos,List.copyOf(quarts));
    }

    record View(Map<ChunkPos,List<String>> around,ChunkPos center,NoiseTerrain.Level level) {
        String at(int x,int y,int z) {
            int qy=Math.clamp(y,level.minY()>>2,(level.topExclusive()>>2)-1);
            var column=around.get(new ChunkPos(x>>2,z>>2));
            if(column==null)throw new FeatureRegion.OutOfRegion();
            return column.get((((qy>>2)-(level.minY()>>4))<<6)|((x&3)<<4)|((qy&3)<<2)|(z&3));
        }

        Set<String> present() {
            var result=new HashSet<String>();
            for(int dz=-1;dz<=1;dz++)for(int dx=-1;dx<=1;dx++)
                result.addAll(around.get(new ChunkPos(center.x()+dx,center.z()+dz)));
            return result;
        }
    }
}
