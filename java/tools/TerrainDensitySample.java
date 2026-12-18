package calcite.world;

import calcite.data.JsonReader;
import java.io.DataOutputStream;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/** Project only the built-in terrain fields from a density rig input for local comparators. */
public final class TerrainDensitySample {
    public static void main(String[] args) throws Exception {
        var parsed=(Map<?,?>)JsonReader.parseFrame(Files.readString(Path.of(args[0])));
        var sampler=new TerrainDensity((String)parsed.get("settings"),Long.parseLong((String)parsed.get("seed")));
        var c=sampler.context();
        var points=ByteBuffer.wrap(Files.readAllBytes(Path.of(args[1])));
        var out=new DataOutputStream(System.out);
        var functions=(List<?>)parsed.get("functions");
        for(var each:(List<?>)parsed.get("ops")) {
            var op=(Map<?,?>)each;
            var field=((Map<?,?>)functions.get(n(op.get("fn")))).get("router");
            boolean finalDensity="final_density".equals(field);
            if (!finalDensity && !"chunk_surface_level".equals(field)) throw new IllegalArgumentException("not a terrain field");
            if (op.containsKey("points")) {
                for(int i=0;i<n(op.get("points"));i++) {
                    int x=points.getInt(), y=points.getInt(), z=points.getInt();
                    out.writeInt(Float.floatToRawIntBits(finalDensity?sampler.densityAt(c,x,y,z):sampler.preliminarySurface(c,x,z)));
                }
            } else {
                var v=(List<?>)op.get("volume");
                var volume=new TerrainNoise.Volume(n(v.get(0)),n(v.get(1)),n(v.get(2)),n(v.get(3)),n(v.get(4)),n(v.get(5)),
                        n(v.get(6)),n(v.get(7)),n(v.get(8)));
                for(float f:finalDensity?sampler.densityVolume(c,volume):sampler.preliminarySurfaceVolume(c,volume))
                    out.writeInt(Float.floatToRawIntBits(f));
            }
        }
        if (points.hasRemaining()) throw new IllegalArgumentException("unused point input");
        out.flush();
    }
    private static int n(Object x) { return Math.toIntExact((Long)x); }
}
