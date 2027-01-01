package calcite.world;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Pinned pre-surface fill and base-column oracle, not the live world generator. */
public final class TerrainOracle {
    private static final int MAX_VALUES=1<<22;
    // Measured direct stock layout for the raw terrain probe only.
    // Other output callers retain the scalar writer.
    private static final boolean DIRECT_RUNS=Boolean.parseBoolean(System.getProperty("calcite.referenceRawTerrainRunPairs","true"));
    private TerrainOracle() {}
    public record Result(Map<String,Object> output,List<byte[]> blobs) {}
    private record Op(boolean fill,int x,int z) {}

    public static Result run(Map<?,?> parsed,List<byte[]> blobs) throws IOException {
        if (!blobs.isEmpty()) throw new IllegalArgumentException("`terrain` takes no blobs");
        long seed;
        try { seed=Long.parseLong(string(parsed.get("seed"),"`seed`")); }
        catch(NumberFormatException bad) { throw new IllegalArgumentException("`seed` must be a decimal 64-bit integer"); }
        String setting=string(parsed.get("settings"),"`settings`");
        List<?> bounds=list(parsed.get("level"),"`level`");
        if(bounds.size()!=2) throw new IllegalArgumentException("`level` must be [min_y, height]");
        int low=integer(bounds.get(0),"`level`[0]"), height=integer(bounds.get(1),"`level`[1]");
        NoiseTerrain.Level level;
        try { level=new NoiseTerrain.Level(low,height); }
        catch(IllegalArgumentException bad) { throw new IllegalArgumentException("`level` must be whole sections within the world"); }
        var ops=new ArrayList<Op>();
        long values=0;
        for (var step:list(parsed.get("ops"),"`ops`")) {
            String what="`ops`["+ops.size()+"]";
            if (!(step instanceof List<?> op) || op.isEmpty())
                throw new IllegalArgumentException(what+" must be a non-empty array");
            String kind=string(op.getFirst(),what+"[0]");
            boolean fill=kind.equals("fill");
            if (!fill&&!kind.equals("column")) throw new IllegalArgumentException(what+": unknown op `"+kind+"`");
            if (op.size()!=3) throw new IllegalArgumentException(what+" must have 3 elements");
            ops.add(new Op(fill,integer(op.get(1),what+"[1]"),integer(op.get(2),what+"[2]")));
            values+=(fill?256L:1L)*level.height();
            if(values>MAX_VALUES) throw new IllegalArgumentException("the ops give more than "+MAX_VALUES+" values");
        }
        NoiseTerrain terrain=new NoiseTerrain(setting,seed);
        ByteArrayOutputStream sink=new ByteArrayOutputStream();
        try (DataOutputStream out=new DataOutputStream(sink)) {
            for (var op:ops) {
                if (op.fill) writeChunk(terrain.stoneChunk(op.x,op.z,level,null),out,DIRECT_RUNS);
                else writeColumn(terrain.stoneColumn(op.x,op.z,level),out);
            }
        } catch(TerrainAquifer.Limit error) {
            return new Result(Map.of("exception",error.kind,"error",error.getMessage()),List.of());
        }
        return new Result(Map.of(),List.of(sink.toByteArray()));
    }

    static void writeChunk(NoiseTerrain.Chunk chunk,DataOutputStream out) throws IOException {
        writeChunk(chunk,out,false);
    }

    static void writeChunk(NoiseTerrain.Chunk chunk,DataOutputStream out,boolean direct) throws IOException {
        if(direct){
            var pairs=chunk.terrainRunPairs();
            if(pairs!=null){pairs.writeFilled(chunk,out);return;}
        }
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
        for(int i=0;i<level.height()/16;i++) {
            var marks=chunk.fluidUpdates((level.minY()>>4)+i);
            out.writeInt(marks.size());
            for(int value:marks) out.writeInt(value);
        }
    }

    private static void writeColumn(NoiseTerrain.Column column,DataOutputStream out) throws IOException {
        out.writeInt(column.height());
        out.writeInt(column.minY());
        for(int y=column.minY();y<column.minY()+column.height();y++) out.writeInt(column.state(y));
        for(int i=0;i<6;i++) out.writeInt(i<2?column.worldSurface():column.oceanFloor());
    }

    private static int integer(Object value,String field) {
        if (!(value instanceof Long n) || n<Integer.MIN_VALUE || n>Integer.MAX_VALUE)
            throw new IllegalArgumentException(field+" must be an int");
        return n.intValue();
    }

    private static String string(Object value,String field) {
        if (!(value instanceof String s)) throw new IllegalArgumentException(field+" must be a string");
        return s;
    }

    private static List<?> list(Object value,String field) {
        if (!(value instanceof List<?> result)) throw new IllegalArgumentException(field+" must be an array");
        return result;
    }
}
