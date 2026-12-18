package calcite.world;

import calcite.data.JsonReader;
import java.io.DataOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public final class BaseTerrainSample {
    public static void main(String[] args) throws Exception {
        var parsed=(Map<?,?>)JsonReader.parseFrame(Files.readString(Path.of(args[0])));
        var generator=new NoiseTerrain((String)parsed.get("settings"),Long.parseLong((String)parsed.get("seed")));
        var bounds=(List<?>)parsed.get("level");
        var level=new NoiseTerrain.Level(n(bounds.get(0)),n(bounds.get(1)));
        var out=new DataOutputStream(System.out);
        for(var each:(List<?>)parsed.get("ops")) {
            var op=(List<?>)each;
            int x=n(op.get(1)),z=n(op.get(2));
            switch ((String)op.getFirst()) {
                case "fill" -> writeChunk(generator.chunk(x,z,level),out);
                case "column" -> writeColumn(generator.column(x,z,level),out);
                default -> throw new IllegalArgumentException("unexpected terrain operation");
            }
        }
        out.flush();
    }

    private static void writeChunk(NoiseTerrain.Chunk chunk,DataOutputStream out) throws Exception {
        var runs=new ArrayList<int[]>();
        var level=chunk.level();
        for(int y=level.minY();y<level.topExclusive();y++) for(int z=0;z<16;z++) for(int x=0;x<16;x++) {
            int id=chunk.state(x,y,z);
            if (!runs.isEmpty() && runs.getLast()[0]==id) ++runs.getLast()[1];
            else runs.add(new int[] {id,1});
        }
        out.writeInt(runs.size());
        for(var r:runs) { out.writeInt(r[0]); out.writeInt(r[1]); }
        for(int z=0;z<16;z++) for(int x=0;x<16;x++) out.writeInt(chunk.oceanFloor(x,z));
        for(int z=0;z<16;z++) for(int x=0;x<16;x++) out.writeInt(chunk.worldSurface(x,z));
        for(int i=0;i<level.height()/16;i++) out.writeInt(0);
    }

    private static void writeColumn(NoiseTerrain.Column column,DataOutputStream out) throws Exception {
        out.writeInt(column.height());
        out.writeInt(column.minY());
        for(int y=column.minY();y<column.minY()+column.height();y++) out.writeInt(column.state(y));
        for(int i=0;i<6;i++) out.writeInt(i<2?column.worldSurface():column.oceanFloor());
    }
    private static int n(Object x) { return Math.toIntExact((Long)x); }
}
