package calcite.world;

import java.util.List;
import java.util.Map;

/** Stock End erosion is independent of Y; non-End routers must still use each point. */
public final class BiomeUniformEndTest {
    private static final List<String> BIOMES = List.of("minecraft:the_end", "minecraft:end_highlands",
            "minecraft:end_midlands", "minecraft:small_end_islands", "minecraft:end_barrens");

    public static void main(String[] args) {
        var source = ClimateBiomeSource.read(Map.of("type", "minecraft:the_end"));
        for (String setting : List.of("minecraft:end", "minecraft:overworld")) {
            var router = new ClimateRouter(setting, 42);
            var context = router.context();
            var biome = source.resolver(router);
            for (var position : List.of(new ChunkPos(0,0), new ChunkPos(64,1), new ChunkPos(-81,89),
                    new ChunkPos(1200001,-983231), new ChunkPos(Integer.MIN_VALUE,Integer.MAX_VALUE))) {
                var names = biome.chunk(position, -64, 64);
                var palettes = biome.quartPalettes(position, -64, 64);
                int i=0, x0=(position.x()*16)>>2, z0=(position.z()*16)>>2;
                for (int s=0;s<4;s++) for (int x=0;x<4;x++) for (int y=0;y<4;y++) for (int z=0;z<4;z++) {
                    int qy=-16+s*4+y, cx=((x0+x)<<2)>>4, cz=((z0+z)<<2)>>4;
                    float e = (long)cx*cx+(long)cz*cz<=4096 ? Float.NaN
                            : router.erosionAtBlock(context,(cx*2+1)*8,qy<<2,(cz*2+1)*8);
                    int result=(long)cx*cx+(long)cz*cz<=4096 ? 0 : e>.25f?1:e>=-.0625f?2:e<-.21875f?3:4;
                    var wanted=BIOMES.get(result);
                    if (!wanted.equals(names.get(i++)) || !wanted.equals(biome.biomeAtQuart(x0+x,qy,z0+z)))
                        throw new AssertionError("End biome differs at "+position+"/"+qy+" using "+setting);
                    int id=palettes.get(s).get(x,y,z);
                    if (!((calcite.wire.NbtCodec.StringTag)source.biomeRegistry().encode(id)).value().equals(wanted))
                        throw new AssertionError("End palette differs");
                }
                int untouched=palettes.get(1).get(0,0,0);
                palettes.getFirst().set(0,0,0,(untouched+1)%source.biomeRegistry().size());
                if(palettes.get(1).get(0,0,0)!=untouched) throw new AssertionError("section palettes were aliased");
            }
        }
        System.out.println("End biome/palette carry and fallback: 2,560 point checks");
    }
}
