package calcite.world;

import java.security.MessageDigest;
import java.util.HexFormat;

/** Exact pre-change raw f32 transcript of the existing native-derived
 * stock interpolation over dense, signed, aligned-end and stepped cuts. */
public final class NativeDenseEdgesTest {
    private static void put(MessageDigest digest,int raw){
        digest.update((byte)(raw>>>24));digest.update((byte)(raw>>>16));
        digest.update((byte)(raw>>>8));digest.update((byte)raw);
    }
    public static void main(String[] args)throws Exception {
        var digest=MessageDigest.getInstance("SHA-256");
        var presets=new String[]{"overworld","amplified","large_biomes","nether","end","caves","floating_islands"};
        var volumes=new TerrainNoise.Volume[]{
            new TerrainNoise.Volume(16,192,16,-48,-64,80,1,1,1),
            new TerrainNoise.Volume(16,192,16,-48,128,80,1,1,1),
            new TerrainNoise.Volume(7,43,5,-17,-61,21,1,1,1),
            new TerrainNoise.Volume(5,17,5,-8,0,-8,1,1,1),
            new TerrainNoise.Volume(7,19,3,29999990,3,-30000000,1,1,1),
            new TerrainNoise.Volume(5,40,5,-19,-63,5,2,3,2),
            new TerrainNoise.Volume(1,64,4,-7,-32,-22,1,1,1)};
        long count=0;
        for(int i=0;i<presets.length;i++) {
            var model=new TerrainDensity(presets[i],Long.MIN_VALUE+i*43);
            var context=model.context();
            for(var volume:volumes) {
                float[] actual=model.densityVolume(context,volume);
                for(float value:actual) {
                    put(digest,Float.floatToRawIntBits(value));
                }
                count+=actual.length;
            }
        }
        String got=HexFormat.of().formatHex(digest.digest());
        System.out.println("native dense edge transcript: "+count+" raw f32 "+got);
        if(!got.equals("4a31a4117921f4e7fa1a243455b59b123f773f220e82d3331935fc0b5ef416cf")) throw new AssertionError(got);

        long blocks=0;int heights=0,marks=0;
        for(int i=0;i<presets.length;i++){
            var terrain=new NoiseTerrain(presets[i],42+i);
            var level=i==3||i==4?new NoiseTerrain.Level(0,256):new NoiseTerrain.Level(-64,384);
            var chunk=terrain.chunk(-3-i,5+i,level);
            for(int y=level.minY();y<level.topExclusive();y++)for(int z=0;z<16;z++)for(int x=0;x<16;x++){
                put(digest,chunk.state(x,y,z));blocks++;
            }
            for(int z=0;z<16;z++)for(int x=0;x<16;x++){
                put(digest,chunk.oceanFloor(x,z));put(digest,chunk.worldSurface(x,z));heights+=2;
            }
            for(int sy=level.minY()>>4;sy<level.topExclusive()>>4;sy++){
                var updates=chunk.fluidUpdates(sy);put(digest,updates.size());marks+=updates.size();
                for(int offset:updates)put(digest,offset);
            }
        }
        got=HexFormat.of().formatHex(digest.digest());
        System.out.printf("native dense physical transcript: %d blocks, %d heights, %d marks %s%n",blocks,heights,marks,got);
        if(!got.equals("14bc7c4af3a6f4cc1e844ab07dff73e07a67ad1a58de20913a00b4c01fa2f1d4"))throw new AssertionError(got);
    }
}
