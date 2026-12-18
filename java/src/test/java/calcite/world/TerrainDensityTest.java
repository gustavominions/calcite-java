package calcite.world;

import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.util.HexFormat;

public final class TerrainDensityTest {
    private static final String[] SETTINGS={"overworld","amplified","large_biomes","nether","end","caves","floating_islands"};
    private static final int[][] POINTS={{-16,-63,0},{-17,-9,-183},{0,0,0},{32,64,16},
            {1155,71,-12004},{23,-59,-227},{4,0,4}};
    private static final TerrainNoise.Volume DENSE=new TerrainNoise.Volume(4,5,5,-145,-12,-232,1,1,1);
    private static final TerrainNoise.Volume STEPPED=new TerrainNoise.Volume(3,4,5,9912,59,-8542,2,3,2);
    // SHA-256 of the compact fixture when pinned native and Mojang both produce the same raw floats.
    private static final String EXPECTED="c253574a7bf109ed0e17d8e929e0d2bd491424c70f894f654953125099bfa757";

    public static void main(String[] args) throws Exception {
        MessageDigest digest=MessageDigest.getInstance("SHA-256");
        ByteBuffer bytes=ByteBuffer.allocate(Integer.BYTES);
        for (String settings:SETTINGS) {
            TerrainDensity terrain=new TerrainDensity(settings,0L);
            ClimateRouter.Context context=terrain.context();
            for (int[] v:POINTS) append(digest,bytes,terrain.densityAt(context,v[0],v[1],v[2]));
            for (float v:terrain.densityVolume(context,DENSE)) append(digest,bytes,v);
            for (float v:terrain.densityVolume(context,STEPPED)) append(digest,bytes,v);
            for (int[] v:POINTS) append(digest,bytes,terrain.preliminarySurface(context,v[0],v[2]));
            for (float v:terrain.preliminarySurfaceVolume(context,DENSE)) append(digest,bytes,v);
            for (float v:terrain.preliminarySurfaceVolume(context,STEPPED)) append(digest,bytes,v);
        }
        String result=HexFormat.of().formatHex(digest.digest());
        if (!EXPECTED.equals(result)) throw new AssertionError("terrain float fixture: "+result);

        TerrainDensity terrain=new TerrainDensity("overworld",0L);
        var context=terrain.context();
        mustReject(()->terrain.densityAt(new TerrainDensity("overworld",1L).context(),0,0,0));
        mustReject(()->terrain.densityAt(context,Integer.MIN_VALUE,0,0));
        mustReject(()->terrain.densityVolume(context,new TerrainNoise.Volume(2,1,1,0,0,0,Integer.MAX_VALUE,1,1)));
        mustReject(()->new TerrainDensity("example:custom",0L));
    }

    private static void append(MessageDigest digest,ByteBuffer bytes,float value) {
        bytes.putInt(0,Float.floatToRawIntBits(value));
        digest.update(bytes.array());
    }

    private static void mustReject(Runnable call) {
        try { call.run(); }
        catch (IllegalArgumentException expected) { return; }
        throw new AssertionError("invalid terrain request was accepted");
    }
}
