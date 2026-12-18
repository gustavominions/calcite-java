package calcite.world;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static calcite.world.ClimateRouter.integer;
import static calcite.world.ClimateRouter.list;

/** Framed v1 biome source, climate point, nearest parameter and biome chunk fixture adapter. */
public final class BiomesOracle {
    private static final long MAX_VALUES=1<<20;
    private BiomesOracle() {}
    public record Result(Map<String,Object> output,List<byte[]> blobs) {}

    public static Result run(Map<String,Object> input,List<byte[]> blobs) throws IOException {
        if (!(input.get("seed") instanceof String s) || !(input.get("settings") instanceof String settings)
                || !(input.get("cached") instanceof Boolean))
            throw new IllegalArgumentException("biomes requires seed, settings and cached fields");
        long seed=Long.parseLong(s);
        var ops=new ArrayList<List<?>>();
        long read=0, values=0;
        boolean multi=false;
        for(var raw:list(input.get("ops"))) {
            var op=list(raw);
            String name=opName(op);
            switch(name) {
                case "list" -> { arity(op,1); multi=true; }
                case "points","search","climate" -> {
                    arity(op,2);
                    int count=integer(op.get(1));
                    if(count<0) throw new IllegalArgumentException("negative climate count");
                    read+=(name.equals("search")?24L:12L)*count;
                    values+=count;
                    multi|=name.equals("search");
                }
                case "chunk" -> {
                    arity(op,5);
                    int y=integer(op.get(3)), h=integer(op.get(4));
                    if((y&15)!=0 || (h&15)!=0 || y< -2032 || h<16 || (long)y+h>2032) throw new IllegalArgumentException("invalid biome chunk bounds");
                    integer(op.get(1));integer(op.get(2));
                    values+=h*4L;
                }
                default -> throw new IllegalArgumentException("unknown climate operation "+name);
            }
            if(values>MAX_VALUES) throw new IllegalArgumentException("climate value budget exceeded");
            ops.add(op);
        }
        if(blobs.size()!=1 || blobs.getFirst().length!=read) throw new IllegalArgumentException("wrong biome input blob size");
        ClimateBiomeSource source;
        try { source=ClimateBiomeSource.read(input.get("source")); }
        catch(IllegalArgumentException invalid) { return new Result(Map.of("invalid",true),List.of()); }
        if(multi && !source.multiNoise()) throw new IllegalArgumentException("list/search needs a multi_noise biome source");
        var resolver=source.resolver(new ClimateRouter(settings,seed));
        var data=ByteBuffer.wrap(blobs.getFirst());
        var bytes=new ByteArrayOutputStream();
        var out=new DataOutputStream(bytes);
        var names=new LinkedHashMap<String,Integer>();
        try {
            for(var op:ops) {
                switch(opName(op)) {
                    case "list" -> {
                        out.writeInt(source.points().size());
                        for(var p:source.points()) {
                            for(int i=0;i<6;i++) { out.writeLong(p.lo()[i]);out.writeLong(p.hi()[i]); }
                            out.writeLong(p.lo()[6]);out.writeInt(index(names,p.biome()));
                        }
                    }
                    case "climate" -> {
                        for(int i=0,n=integer(op.get(1));i<n;i++) {
                            var t=resolver.climateAtQuart(data.getInt(),data.getInt(),data.getInt());
                            for(int k=0;k<6;k++) out.writeLong(t.coordinate(k));
                        }
                    }
                    case "points" -> {
                        for(int i=0,n=integer(op.get(1));i<n;i++)
                            out.writeInt(index(names,resolver.biomeAtQuart(data.getInt(),data.getInt(),data.getInt())));
                    }
                    case "search" -> {
                        for(int i=0,n=integer(op.get(1));i<n;i++) {
                            var t=new ClimateRouter.Target(data.getInt(),data.getInt(),data.getInt(),data.getInt(),data.getInt(),data.getInt());
                            out.writeInt(index(names,resolver.find(t)));
                        }
                    }
                    case "chunk" -> {
                        var pos=new ChunkPos(integer(op.get(1)),integer(op.get(2)));
                        for(var name:resolver.chunk(pos,integer(op.get(3)),integer(op.get(4)))) out.writeInt(index(names,name));
                    }
                    default -> throw new IllegalStateException();
                }
            }
        } catch (ArithmeticException | NullPointerException expected) {
            return new Result(Map.of("exception",expected.getClass().getSimpleName(),"error",expected.getMessage()),List.of());
        }
        return new Result(Map.of("possible",source.possibleBiomes(),"biomes",List.copyOf(names.keySet())),List.of(bytes.toByteArray()));
    }

    private static String opName(List<?> op) {
        if(!op.isEmpty() && op.getFirst() instanceof String text) return text;
        throw new IllegalArgumentException("expected named biome operation");
    }
    private static void arity(List<?> op,int length) {
        if(op.size()!=length) throw new IllegalArgumentException("wrong number of biome operation arguments");
    }
    private static int index(Map<String,Integer> names,String name) {
        return names.computeIfAbsent(name,ignored->names.size());
    }
}
