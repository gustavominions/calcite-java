package calcite.world;

import java.nio.file.Path;
import java.util.Map;
import java.util.Set;

/** Verify the decision and accepted Y, not the irrelevant Y of a rejected location. */
public final class EndCityCutoffTest {
    public static void main(String[] args) throws Exception {
        String catalog=System.getenv("CALCITE_TEST_STRUCTURE_ASSETS"), material=System.getenv("CALCITE_TEST_SURFACE_ASSETS");
        if(catalog==null||material==null) {
            System.out.println("End City cutoff skipped: set CALCITE_TEST_STRUCTURE_ASSETS and CALCITE_TEST_SURFACE_ASSETS");
            return;
        }
        var assets=StructureAssets.open(Path.of(catalog));
        var surface=SurfaceAssets.open(Path.of(material));
        var source=ClimateBiomeSource.read(Map.of("type","minecraft:fixed","biome","minecraft:end_highlands"));
        Set<String> allowed=Set.of("minecraft:end_highlands");
        int checked=0,accepted=0,rejected=0,checkedRng=0;
        var worlds=new NoiseTerrain.Level[]{new NoiseTerrain.Level(0,256),new NoiseTerrain.Level(64,64),
                new NoiseTerrain.Level(128,16),new NoiseTerrain.Level(-64,64)};
        for(long seed:new long[]{0,42,-6093050540935248300L})for(var level:worlds) {
            var world=new StructureStarts(surface,assets,null,seed,"minecraft:end",level,source);
            for(int[] pos:new int[][]{{0,0},{-32,-16},{420,480},{-704,480},{2048,64},{1024,-2785},
                    {29_999_982,512},{-29_999_998,32}}) {
                for(int i=0;i<4;i++) {
                    int ox=(i==1||i==2)?-5:5,oz=(i==2||i==3)?-5:5;
                    for(int threshold:new int[]{59,60,61,128}) {
                        int expected=world.lowest(pos[0],pos[1],ox,oz);
                        int actual=world.lowestForEndCity(pos[0],pos[1],ox,oz,threshold);
                        if(expected>=threshold ? actual!=expected : actual>=threshold)
                            throw new AssertionError("different End City threshold decision at "+pos[0]+","+pos[1]+" Y "+threshold);
                        checked++;
                        if(expected>=threshold)accepted++; else rejected++;
                    }
                }
                // The fixed biome always passes the initial biome gate. A rejected site uses
                // the rotation draw, without consuming any layout random values.
                var expectedRng=WorldgenRandom.legacy(seed ^ 0xafe2dL);
                var actualRng=WorldgenRandom.legacy(seed ^ 0xafe2dL);
                int r=expectedRng.nextInt(4),ox=(r==1||r==2)?-5:5,oz=(r==2||r==3)?-5:5;
                if(world.lowest(pos[0]+7,pos[1]+7,ox,oz)<60) {
                    if(!EndCityStarts.generate(pos[0],pos[1],actualRng,world,allowed).isEmpty()
                            ||expectedRng.nextLong()!=actualRng.nextLong()) throw new AssertionError("rejected site advanced RNG");
                    checkedRng++;
                }
            }
        }
        if(accepted==0||rejected==0||checkedRng==0) throw new AssertionError("incomplete fixture");
        System.out.println("End City cutoff: "+checked+" decisions, "+accepted+" accepted heights, "+checkedRng+" exact rejection RNG traces");
    }
}
