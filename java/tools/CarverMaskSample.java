package calcite.world;

import calcite.data.JsonReader;
import java.io.DataOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/** Reads a local explicit carver list and emits only the bounded mask, not generated blocks. */
public final class CarverMaskSample {
    public static void main(String[] args) throws Exception {
        var input=(Map<?,?>)JsonReader.parseFrame(Files.readString(Path.of(args[0])));
        var level=(List<?>)input.get("level");
        var noise=(List<?>)input.get("noise");
        var gen=new CarverProviders.Bounds(n(noise.get(0)),n(noise.get(1)),n(noise.get(2)));
        var height=new NoiseTerrain.Level(n(level.get(0)),n(level.get(1)));
        var carvers=((List<?>)input.get("carvers")).stream().map(CarvingGeometry::parse).toList();
        long seed=Long.parseLong((String)input.get("seed"));
        var out=new DataOutputStream(System.out);
        for(var step:(List<?>)input.get("ops")) {
            var op=(List<?>)step;
            var mask=CarvingGeometry.generate(seed,n(op.get(1)),n(op.get(2)),height,gen,false,(sx,sz)->carvers);
            long[] raw=mask.words();
            out.writeInt(raw.length);
            for(long word:raw) out.writeLong(word);
        }
        out.flush();
    }
    private static int n(Object x) { return Math.toIntExact((Long)x); }
}
