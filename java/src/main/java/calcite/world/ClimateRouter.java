package calcite.world;

import calcite.data.JsonReader;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.zip.GZIPInputStream;

/** Pinned base-pack climate fields sampled at blocks or climate quarts. Not a terrain column generator. */
public final class ClimateRouter {
    public record Target(long temperature, long humidity, long continentalness, long erosion, long depth, long weirdness) {
        public long coordinate(int axis) {
            return switch (axis) {
                case 0 -> temperature;
                case 1 -> humidity;
                case 2 -> continentalness;
                case 3 -> erosion;
                case 4 -> depth;
                case 5 -> weirdness;
                case 6 -> 0L;
                default -> throw new IndexOutOfBoundsException(axis);
            };
        }
    }
    @FunctionalInterface private interface Sampler { float sample(Context c, int x, int y, int z); }

    /** A sampling thread owns its own context. Context values are never shared across routers. */
    public static final class Context {
        private final ClimateRouter router;
        private final int[] generation, x, y, z;
        private final float[] results;
        private int epoch;
        private Context(ClimateRouter router, int nodes) {
            this.router = router;
            generation = new int[nodes]; x = new int[nodes]; y = new int[nodes]; z = new int[nodes];
            results = new float[nodes];
        }
        private void begin() {
            if (++epoch == 0) {
                Arrays.fill(generation, 0);
                epoch = 1;
            }
        }
        float call(int node, int a, int b, int c) {
            if (generation[node] == epoch && x[node] == a && y[node] == b && z[node] == c) return results[node];
            float v = router.functions[node].sample(this, a, b, c);
            generation[node]=epoch; x[node]=a; y[node]=b; z[node]=c; results[node]=v;
            return v;
        }
    }

    private record Tables(Map<?,?> settings, List<?> nodes, List<?> noise, Map<?,?> tags) {}
    private static final class BuiltIn {
        static final Tables DATA = load();
        private static Tables load() {
            try (var resource = ClimateRouter.class.getResourceAsStream("climate-router-26.4.1.json.gz");
                 var zip = new GZIPInputStream(Objects.requireNonNull(resource,"26.4.1 climate data"))) {
                byte[] data = zip.readNBytes(4 * 1024 * 1024 + 1);
                if (data.length > 4 * 1024 * 1024) throw new IOException("climate table exceeds its byte budget");
                var root = list(JsonReader.parseFrame(new String(data, StandardCharsets.UTF_8)));
                if (root.size()!=4) throw new IOException("invalid climate table");
                return new Tables((Map<?,?>)root.get(0),list(root.get(1)),list(root.get(2)),(Map<?,?>)root.get(3));
            } catch (IOException e) {
                throw new IllegalStateException("reading pinned climate data",e);
            }
        }
    }

    private final Sampler[] functions;
    private final TerrainNoise[] noises;
    private final int[] fields;
    private final long seed;
    private final boolean legacy;
    private final WorldgenRandom.LegacyPositions previous;
    private final WorldgenRandom.XoroshiroPositions modern;
    private TerrainNoise endNoise;

    public ClimateRouter(String settings, long seed) {
        var data = BuiltIn.DATA;
        var raw = data.settings.get(qualified(settings));
        if (raw == null) throw new IllegalArgumentException("no climate settings "+settings);
        var roots = list(raw);
        this.seed = seed;
        legacy = Boolean.TRUE.equals(roots.getFirst());
        previous = legacy ? new WorldgenRandom.Legacy(seed).forkPositional() : null;
        modern = legacy ? null : new WorldgenRandom.Xoroshiro(seed).forkPositional();
        noises = new TerrainNoise[data.noise.size()];
        functions = new Sampler[data.nodes.size()];
        fields = new int[6];
        for (int i=0;i<fields.length;i++) fields[i]=integer(roots.get(i+1));
        // A topological table, so even a spline dependency can only reach an earlier node.
        for (int i=0;i<functions.length;i++) functions[i]=compile(list(data.nodes.get(i)));
    }

    public Context context() { return new Context(this,functions.length); }

    public Target atQuart(Context context, int quartX, int quartY, int quartZ) {
        return atBlock(context,quartX<<2,quartY<<2,quartZ<<2);
    }

    public Target atBlock(Context context,int x,int y,int z) {
        begin(context);
        return new Target(quantize(context.call(fields[0],x,y,z)),quantize(context.call(fields[1],x,y,z)),
                quantize(context.call(fields[2],x,y,z)),quantize(context.call(fields[3],x,y,z)),
                quantize(context.call(fields[4],x,y,z)),quantize(context.call(fields[5],x,y,z)));
    }

    public float erosionAtBlock(Context context,int x,int y,int z) {
        begin(context);
        return context.call(fields[3],x,y,z);
    }

    private void begin(Context context) {
        if (context.router!=this) throw new IllegalArgumentException("sampler context belongs to another router");
        context.begin();
    }

    public static long quantize(float coordinate) { return (long)(coordinate * 10000.0f); }

    static List<String> biomeTag(String key) {
        var tag = BuiltIn.DATA.tags.get(qualified(key));
        if (tag==null) throw new IllegalArgumentException("unknown biome tag");
        return list(tag).stream().map(String.class::cast).toList();
    }

    private Sampler compile(List<?> n) {
        String op=(String)n.getFirst();
        return switch(op) {
            case "v" -> { float value=floating(n,1); yield (c,x,y,z)->value; }
            case "n" -> {
                var noise=noise(integer(n.get(1)));
                double xz=decimal(n,2), ys=decimal(n,3);
                int sx=integer(n.get(4)), sy=integer(n.get(5)), sz=integer(n.get(6));
                yield (c,x,y,z)->noise.sample(x*xz+c.call(sx,x,y,z), y*ys+c.call(sy,x,y,z), z*xz+c.call(sz,x,y,z));
            }
            case "a","b" -> {
                var noise=noise(integer(n.get(1)));
                yield op.equals("a") ? (c,x,y,z)->noise.sample(x*.25,0,z*.25)*4.0f
                                     : (c,x,y,z)->noise.sample(z*.25,x*.25,0)*4.0f;
            }
            case "g" -> {
                int axis=integer(n.get(1)), from=integer(n.get(2)), to=integer(n.get(3)), mode=integer(n.get(6));
                float value=floating(n,4), factor=(floating(n,5)-value)/(float)(to-from);
                yield (c,x,y,z)->{
                    int coord=coordinate(axis,x,y,z);
                    int relative=coord-from, span=to-from;
                    int local=switch(mode) {
                        case 0 -> Math.clamp(coord,Math.min(from,to),Math.max(from,to))-from;
                        case 1 -> Math.floorMod(relative,span);
                        case 2 -> {
                            int tile=Math.floorDiv(relative,span), part=relative-tile*span;
                            yield (tile&1)==0?part:span-part;
                        }
                        default -> throw new IllegalStateException("invalid climate gradient");
                    };
                    return value+(float)local*factor;
                };
            }
            case "l" -> {
                int a=integer(n.get(1)), f=integer(n.get(2)), s=integer(n.get(3));
                yield (c,x,y,z)->{
                    float alpha=c.call(a,x,y,z);
                    if(alpha==0f) return c.call(f,x,y,z);
                    if(alpha==1f) return c.call(s,x,y,z);
                    float first=c.call(f,x,y,z);
                    return first+alpha*(c.call(s,x,y,z)-first);
                };
            }
            case "s" -> spline(n);
            case "add","sub","mul","max" -> {
                int a=integer(n.get(1)), b=integer(n.get(2));
                yield switch(op) {
                    case "add" -> (c,x,y,z)->c.call(a,x,y,z)+c.call(b,x,y,z);
                    case "sub" -> (c,x,y,z)->c.call(a,x,y,z)-c.call(b,x,y,z);
                    case "mul" -> (c,x,y,z)->{ float v=c.call(a,x,y,z); return v==0f?0f:v*c.call(b,x,y,z); };
                    default -> (c,x,y,z)->Math.max(c.call(a,x,y,z),c.call(b,x,y,z));
                };
            }
            case "abs" -> { int src=integer(n.get(1)); yield (c,x,y,z)->Math.abs(c.call(src,x,y,z)); }
            case "clamp" -> {
                int src=integer(n.get(1)); float low=floating(n,2), high=floating(n,3);
                yield (c,x,y,z)->Math.clamp(c.call(src,x,y,z),low,high);
            }
            case "slice" -> {
                int axis=integer(n.get(1)), at=integer(n.get(2)), src=integer(n.get(3));
                yield (c,x,y,z)->c.call(src,axis==0?at:x,axis==1?at:y,axis==2?at:z);
            }
            case "d" -> {
                int px=integer(n.get(1)), py=integer(n.get(2)), pz=integer(n.get(3)), metric=integer(n.get(4));
                yield (c,x,y,z)->distance(metric,px-x,py-y,pz-z);
            }
            case "end" -> {
                if(endNoise==null) {
                    var r=new WorldgenRandom.Legacy(seed);
                    r.consume(17292);
                    endNoise=TerrainNoise.simplex(r,true);
                }
                yield (c,x,y,z)->endIslands(endNoise,x/8,z/8);
            }
            default -> throw new IllegalArgumentException("unknown climate opcode "+op);
        };
    }

    private Sampler spline(List<?> n) {
        int src=integer(n.get(1));
        var elements=list(n.get(2));
        int length=elements.size();
        float[] p=new float[length], d=new float[length];
        int[] child=new int[length];
        for(int i=0;i<length;i++) {
            var point=list(elements.get(i));
            p[i]=floating(point,0); d[i]=floating(point,1); child[i]=integer(point.get(2));
        }
        int last=length-1;
        return (c,x,y,z)->{
            float v=c.call(src,x,y,z);
            if (Float.isNaN(v)) return Float.NaN;
            if (v<=p[0] || v>=p[last]) {
                int k=v<=p[0]?0:last;
                float held=c.call(child[k],x,y,z);
                return d[k]==0f?held:held+d[k]*(v-p[k]);
            }
            int right=1;
            while (right<last && v>=p[right]) right++;
            int left=right-1;
            float a=c.call(child[left],x,y,z), b=c.call(child[right],x,y,z);
            float span=p[right]-p[left], delta=b-a, t=(v-p[left])/span;
            float curveA=d[left]*span-delta, curveB=-d[right]*span+delta;
            return (a+t*delta)+t*(1f-t)*(curveA+t*(curveB-curveA));
        };
    }

    private TerrainNoise noise(int index) {
        if (noises[index]!=null) return noises[index];
        var raw=list(BuiltIn.DATA.noise.get(index));
        String key=(String)raw.getFirst();
        boolean nether=key.equals("minecraft:nether/temperature") || key.equals("minecraft:nether/vegetation");
        WorldgenRandomBits random=nether?new WorldgenRandom.Legacy(seed+(key.endsWith("vegetation")?1:0))
                :legacy?previous.fromHashOf(key):modern.fromHashOf(key);
        List<Double> modifiers=new ArrayList<>();
        for (var d:list(raw.get(5))) modifiers.add(((Number)d).doubleValue());
        var p=new TerrainNoise.NormalParameters(decimal(raw,1),integer(raw.get(2)),integer(raw.get(3)),
                TerrainNoise.Normalization.values()[integer(raw.get(4))],modifiers);
        return noises[index]=TerrainNoise.normal(random,p,nether);
    }

    private static int coordinate(int axis,int x,int y,int z) { return axis==0?x:axis==1?y:z; }

    private static float distance(int metric,float x,float y,float z) {
        return switch(metric) {
            case 0 -> (float)Math.sqrt(x*x+y*y+z*z);
            case 1 -> x*x+y*y+z*z;
            case 2 -> Math.abs(x)+Math.abs(y)+Math.abs(z);
            case 3 -> Math.max(Math.abs(x),Math.max(Math.abs(y),Math.abs(z)));
            default -> throw new IllegalStateException("invalid metric");
        };
    }

    private static float endIslands(TerrainNoise noise,int x,int z) {
        int cx=x/2,cz=z/2,sx=x%2,sz=z%2;
        float height=-100f;
        for(int dx=-12;dx<=12;dx++) for(int dz=-12;dz<=12;dz++) {
            long ix=cx+dx,iz=cz+dz;
            if (ix*ix+iz*iz<=4096 || !(noise.sample((double)ix,(double)iz)<-.9f)) continue;
            float size=(Math.abs((float)ix)*3439f+Math.abs((float)iz)*147f)%13f+9f;
            float a=sx-dx*2,b=sz-dz*2, density=Math.clamp(100f-(float)Math.sqrt(a*a+b*b)*size,-100f,80f);
            height=Math.max(height,density);
        }
        return (height-8f)/128f;
    }

    static List<?> list(Object value) {
        if (value instanceof List<?> list) return list;
        throw new IllegalArgumentException("expected array");
    }
    static int integer(Object value) {
        if (value instanceof Long n) return Math.toIntExact(n);
        throw new IllegalArgumentException("expected int");
    }
    private static float floating(List<?> n,int i) { return ((Number)n.get(i)).floatValue(); }
    private static double decimal(List<?> n,int i) { return ((Number)n.get(i)).doubleValue(); }
    static String qualified(String string) {
        int p=string.indexOf(':');
        String namespace=p<=0?"minecraft":string.substring(0,p);
        String value=p<0?string:string.substring(p+1);
        if (namespace.equals("..") || !namespace.matches("[a-z0-9_.-]*") || !value.matches("[a-z0-9/._-]*"))
            throw new IllegalArgumentException("invalid resource location "+string);
        return namespace+":"+value;
    }
}
