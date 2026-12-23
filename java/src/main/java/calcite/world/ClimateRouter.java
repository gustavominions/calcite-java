package calcite.world;

import calcite.data.JsonReader;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.BitSet;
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

    /** Optional legacy terrain blending at block coordinates. */
    public interface BlendAccess {
        float alpha(int blockX, int blockZ);
        float offset(int blockX, int blockZ);
        float density(int blockX, int blockY, int blockZ, float input);
    }

    /** A sampling thread owns its own context. Context values are never shared across routers. */
    public static final class Context {
        private final ClimateRouter router;
        private final int[] generation, x, y, z;
        private final float[] results;
        private final StockFindTop.Source findTopNodes=this::call;
        private float[] findTopScratch;
        private static final int VOLUME = 1, BULK = 2;
        private int mode;
        private TerrainNoise.Volume bulk;
        private BlendAccess blendAccess;
        private int epoch;
        private StockCorners stockCorners;
        private DensePlanes stockPlanes;
        private ColumnValues columnValues;
        private ColumnValues materialColumns;

        // One chunk's two vertical halves share purely horizontal corner
        // values. The caller opens/closes this scope, never a world cache.
        void beginMaterialColumns(int x,int z) {
            if(materialColumns!=null)throw new IllegalStateException("nested material column scope");
            materialColumns=new ColumnValues(new TerrainNoise.Volume(1,1,1,x,0,z,1,1,1));
        }
        void endMaterialColumns(){materialColumns=null;}

        private StockCaveDensity.Scratch caveScratch;

        private StockCaveDensity.Scratch caveScratch(StockCaveDensity owner) {
            if(caveScratch==null)caveScratch=owner.scratch();
            return caveScratch;
        }
        private void clearCaveScratch(){if(caveScratch!=null)caveScratch.clear();}
        private EndIslandHeights.Memo endHeights;
        private XzBiomeTargets xzBiomeTargets;
        private boolean reuseCorners;
        private Context(ClimateRouter router, int nodes) {
            this.router = router;
            generation = new int[nodes]; x = new int[nodes]; y = new int[nodes]; z = new int[nodes];
            results = new float[nodes];
        }
        private void begin() {
            epoch += 4;
            if (epoch == 0) {
                Arrays.fill(generation, 0);
                epoch = 4;
            }
        }
        private boolean isVolume() { return (mode & VOLUME) != 0; }

        private void bulk(TerrainNoise.Volume value) {
            bulk = value;
            mode = value == null ? mode & ~BULK : mode | BULK;
        }

        /** Install the blending data for subsequent samples, or null for stock defaults. */
        public void blendAccess(BlendAccess access) {
            blendAccess=access;
            // A caller may change the access between samples in the same epoch.
            begin();
        }
        void beginBulkCorners(TerrainNoise.Volume volume) {
            if (blendAccess != null) return;
            if (stockCorners == null) stockCorners = new StockCorners();
            stockCorners.begin();
            if (dense(volume)) {
                if (stockPlanes == null) stockPlanes = new DensePlanes();
                stockPlanes.begin();
            }
            reuseCorners = true;
        }

        void endBulkCorners() {
            reuseCorners = false;
        }

        float bulkCorner(int node, int x, int y, int z) {
            return reuseCorners ? stockCorners.get(this, node, x, y, z) : asVolume(node, x, y, z);
        }

        private float endHeight(int x,int z) {
            if(endHeights==null) endHeights=new EndIslandHeights.Memo(router.endNoise);
            return endHeights.sample(x,z);
        }

        float call(int node, int a, int b, int c) {
            // Each epoch keeps two low bits free for the current sampler mode.
            // The mode can change temporarily for nested grid/corner calls.
            int stamp = epoch | mode;
            if (generation[node] == stamp && x[node] == a && y[node] == b && z[node] == c)
                return results[node];
            float v = router.functions[node].sample(this, a, b, c);
            generation[node]=epoch | mode; x[node]=a; y[node]=b; z[node]=c; results[node]=v;
            return v;
        }
        float asVolume(int node,int x,int y,int z) {
            int before=mode & VOLUME;
            mode |= VOLUME;
            try { return call(node,x,y,z); }
            finally { mode=(mode & ~VOLUME) | before; }
        }
    }

    /** Bounded owner-thread memo of deterministic stock corners, scoped to one volume. */
    private static final class StockCorners {
        private static final int SIZE = 4096;
        private final int[] epochs = new int[SIZE], nodes = new int[SIZE];
        private final int[] xs = new int[SIZE], ys = new int[SIZE], zs = new int[SIZE];
        private final float[] samples = new float[SIZE];
        private int epoch;

        void begin() {
            if (++epoch == 0) {
                Arrays.fill(epochs, 0);
                epoch = 1;
            }
        }

        float get(Context c, int node, int x, int y, int z) {
            int hash = node * 0x9e3779b9 ^ x * 0x85ebca6b ^ y * 0xc2b2ae35 ^ z * 0x27d4eb2f;
            int slot = (hash ^ (hash >>> 16)) & (SIZE - 1);
            if (epochs[slot] == epoch && nodes[slot] == node && xs[slot] == x && ys[slot] == y && zs[slot] == z)
                return samples[slot];
            // bulkGrid temporarily clears bulk. These are ordinary volume samples,
            // including interpolation nested below this corner.
            float value = c.asVolume(node, x, y, z);
            epochs[slot] = epoch;
            nodes[slot] = node;
            xs[slot] = x;
            ys[slot] = y;
            zs[slot] = z;
            samples[slot] = value;
            return value;
        }
    }

    /** The two height planes after X/Z interpolation are unchanged within a dense Y cell. */
    private static final class DensePlanes {
        private static final int SIZE = 512;
        private final int[] epochs = new int[SIZE], nodes = new int[SIZE];
        private final int[] xs = new int[SIZE], ys = new int[SIZE], zs = new int[SIZE];
        private final int[] widths = new int[SIZE], heights = new int[SIZE], depths = new int[SIZE];
        private final float[] lows = new float[SIZE], highs = new float[SIZE];
        private int epoch;

        void begin() {
            if (++epoch == 0) {
                Arrays.fill(epochs, 0);
                epoch = 1;
            }
        }

        float sample(Context c, int src, int sx, int sy, int sz, int x, int y, int z, TerrainNoise.Volume box) {
            int dy = Math.floorMod(y, sy), y0 = y - dy;
            int hash = src * 0x9e3779b9 ^ x * 0x85ebca6b ^ y0 * 0xc2b2ae35 ^ z * 0x27d4eb2f;
            int slot = (hash ^ (hash >>> 16)) & (SIZE - 1);
            float w0, w1;
            if (epochs[slot] == epoch && nodes[slot] == src && xs[slot] == x && ys[slot] == y0 && zs[slot] == z
                    && widths[slot] == sx && heights[slot] == sy && depths[slot] == sz) {
                w0 = lows[slot];
                w1 = highs[slot];
            } else {
                int dx = Math.floorMod(x, sx), dz = Math.floorMod(z, sz);
                int x0 = x - dx, z0 = z - dz;
                int x1 = Math.min(x0 + sx, maxCorner(box.x(), 1, box.width(), sx));
                int y1 = Math.min(y0 + sy, maxCorner(box.y(), 1, box.height(), sy));
                int z1 = Math.min(z0 + sz, maxCorner(box.z(), 1, box.depth(), sz));
                float u = (float)dx / sx, w = (float)dz / sz;
                float c00 = blendX(c, src, x0, x1, y0, z0, u, false);
                float c01 = blendX(c, src, x0, x1, y0, z1, u, false);
                float c10 = blendX(c, src, x0, x1, y1, z0, u, false);
                float c11 = blendX(c, src, x0, x1, y1, z1, u, false);
                w0 = (1f - w) * c00 + w * c01;
                w1 = (1f - w) * c10 + w * c11;
                epochs[slot] = epoch;
                nodes[slot] = src;
                xs[slot] = x;
                ys[slot] = y0;
                zs[slot] = z;
                widths[slot] = sx;
                heights[slot] = sy;
                depths[slot] = sz;
                lows[slot] = w0;
                highs[slot] = w1;
            }
            return w0 + (w1 - w0) * (1f / sy) * dy;
        }
    }

    private record Tables(Map<?,?> settings,List<?> nodes,List<?> noise,Map<?,?> tags,boolean provenEndCeiling) {}
    private static final class BuiltIn {
        static final Tables DATA = load("climate-router-26.4.1.json.gz");
        static final int[] END_PLAN = endPlan(DATA);
        static final XzBiomePlan OVERWORLD_BIOMES=xzBiomePlan(DATA,"minecraft:overworld");
        static final XzBiomePlan AMPLIFIED_BIOMES=xzBiomePlan(DATA,"minecraft:amplified");
        private static Tables load(String filename) {
            try (var resource = ClimateRouter.class.getResourceAsStream(filename);
                 var zip = new GZIPInputStream(Objects.requireNonNull(resource,"26.4.1 climate data"))) {
                byte[] data = zip.readNBytes(4 * 1024 * 1024 + 1);
                if (data.length > 4 * 1024 * 1024) throw new IOException("climate table exceeds its byte budget");
                var root = list(JsonReader.parseFrame(new String(data, StandardCharsets.UTF_8)));
                if (root.size()!=4) throw new IOException("invalid climate table");
                boolean provenEndCeiling=filename.equals("terrain-blending-26.4.1.json.gz")&&matchesEndCeilingGraph(data);
                return new Tables((Map<?,?>)root.get(0),list(root.get(1)),list(root.get(2)),(Map<?,?>)root.get(3),provenEndCeiling);
            } catch (IOException e) {
                throw new IllegalStateException("reading pinned climate data",e);
            }
        }
    }

    /** The material cap is only proved for this exact decoded stock table. */
    private static boolean matchesEndCeilingGraph(byte[] data) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data))
                    .equals("96acdd410dfa94246e799bd152e4f94fcda8f79e6ac6433e5d4ee04196e62935");
        } catch(NoSuchAlgorithmException unavailable) {
            return false;
        }
    }

    private static final class TerrainTables {
        static final Tables DATA = BuiltIn.load("terrain-blending-26.4.1.json.gz");
        static final int[] END_PLAN = endPlan(DATA);
        static final int[] COLUMNS = columnNodes(DATA);
        static final OverworldDenseGrid.Plan OVERWORLD_GRID=grid("minecraft:overworld");
        static final OverworldDenseGrid.Plan AMPLIFIED_GRID=grid("minecraft:amplified");
        private static OverworldDenseGrid.Plan grid(String key) {
            return OverworldDenseGrid.plan(DATA.nodes,integer(list(DATA.settings.get(key)).get(7)));
        }
    }

    /** Traverse only the End's pinned roots, retaining original node IDs and compile order.
     * A table with an unknown dependency layout leaves the ordinary eager path in place. */
    private static int[] endPlan(Tables table) {
        try {
            var roots=list(table.settings.get("minecraft:end"));
            var reachable=new BitSet(table.nodes.size());
            for(int i=1;i<roots.size();i++) mark(reachable,roots.get(i),table.nodes.size());
            for(int node=reachable.length()-1;node>=0;node=reachable.previousSetBit(node-1)) {
                var row=list(table.nodes.get(node));
                switch((String)row.getFirst()) {
                    case "v","n0","a","b","g","d","end","old","ba","bo" -> {}
                    case "n" -> mark(reachable,row,node,4,5,6);
                    case "l" -> mark(reachable,row,node,1,2,3);
                    case "add","sub","mul","div","min","max","top" -> mark(reachable,row,node,1,2);
                    case "abs","squeeze","cube","square","half_negative","quarter_negative","clamp","grid","bd" ->
                            mark(reachable,row,node,1);
                    case "slice" -> mark(reachable,row,node,3);
                    case "range" -> mark(reachable,row,node,1,4,5);
                    case "s" -> {
                        mark(reachable,row,node,1);
                        for(var knot:list(row.get(2))) mark(reachable,list(knot).get(2),node);
                    }
                    case "select" -> {
                        mark(reachable,row,node,1);
                        for(var choice:list(row.get(3))) mark(reachable,choice,node);
                    }
                    default -> { return null; }
                }
            }
            return reachable.stream().toArray();
        } catch(IllegalArgumentException|IndexOutOfBoundsException|ClassCastException invalid) {
            return null;
        }
    }

    private static void mark(BitSet reachable,Object value,int parent) {
        int dependency=integer(value);
        if(dependency<0||dependency>=parent) throw new IllegalArgumentException("not a topological dependency");
        reachable.set(dependency);
    }

    private static void mark(BitSet reachable,List<?> row,int parent,int... indexes) {
        for(int index:indexes) mark(reachable,row.get(index),parent);
    }

    private record XzBiomePlan(int gradient,int offset) {}

    // Validate each pinned scalar router independently.
    // Unknown or vertically dependent nodes never qualify for this cache.
    private static XzBiomePlan xzBiomePlan(Tables table,String key) {
        var roots=list(table.settings.get(key));
        int d=integer(roots.get(5));
        var add=list(table.nodes.get(d));
        if(!"add".equals(add.getFirst()))return null;
        int gradient=integer(add.get(1)),offset=integer(add.get(2));
        var y=list(table.nodes.get(gradient));
        if(!"g".equals(y.getFirst())||integer(y.get(1))!=1)return null;
        boolean[] pure=horizontalNodes(table,false);
        if(!pure[offset])return null;
        for(int i=1;i<=6;i++) if(i!=5&&!pure[integer(roots.get(i))])return null;
        return new XzBiomePlan(gradient,offset);
    }

    private static boolean[] horizontalNodes(Tables table,boolean unblended) {
        boolean[] pure=new boolean[table.nodes.size()];
        for(int i=0;i<pure.length;i++) {
            var n=list(table.nodes.get(i));
            pure[i]=switch((String)n.getFirst()) {
                case "v","a","b" -> true;
                case "ba","bo" -> unblended;
                case "n" -> Double.doubleToRawLongBits(decimal(n,3))==0L
                        &&positiveZero(table,integer(n.get(5)))&&pure[integer(n.get(4))]&&pure[integer(n.get(6))];
                case "abs" -> pure[integer(n.get(1))];
                case "add","sub","mul","min","max" -> pure[integer(n.get(1))]&&pure[integer(n.get(2))];
                case "l" -> pure[integer(n.get(1))]&&pure[integer(n.get(2))]&&pure[integer(n.get(3))];
                case "s" -> {
                    boolean ok=pure[integer(n.get(1))];
                    for(var knot:list(n.get(2)))ok &= pure[integer(list(knot).get(2))];
                    yield ok;
                }
                default -> false;
            };
        }
        return pure;
    }

    // Only the X/Z splines behind a blend-alpha lerp in the pinned terrain graph.
    private static int[] columnNodes(Tables table) {
        var pure=horizontalNodes(table,true);
        var selected=new BitSet();
        for(int i=0;i<pure.length;i++) {
            var n=list(table.nodes.get(i));
            if(pure[i]&&"l".equals(n.getFirst())&&"ba".equals(list(table.nodes.get(integer(n.get(1)))).getFirst()))
                selected.set(i);
        }
        return selected.stream().toArray();
    }

    /** One 5x5 plane per horizontal spline. This workspace is only enabled during
     * unblended dense-grid evaluation. All other calls retain their original modes. */
    private static final class ColumnValues {
        final float[] values=new float[25*TerrainTables.COLUMNS.length];
        final boolean[] loaded=new boolean[values.length];
        final int x0,z0;
        ColumnValues(TerrainNoise.Volume v) {
            x0=v.x();z0=v.z();
        }
    }

    private static Sampler horizontal(int slot,Sampler original) {
        return (c,x,y,z)->{
            var plane=c.columnValues;
            if(plane==null)return original.sample(c,x,y,z);
            int dx=x-plane.x0,dz=z-plane.z0;
            if((dx|dz)<0||dx>16||dz>16||((dx|dz)&3)!=0||c.mode!=Context.VOLUME)
                return original.sample(c,x,y,z);
            int index=slot*25+(dx>>2)*5+(dz>>2);
            if(!plane.loaded[index]) {
                plane.values[index]=original.sample(c,x,y,z);
                plane.loaded[index]=true;
            }
            return plane.values[index];
        };
    }

    private static boolean positiveZero(Tables table,int id) {
        var n=list(table.nodes.get(id));
        return "v".equals(n.getFirst())&&Float.floatToRawIntBits(floating(n,1))==0;
    }

    /** Bounded owner-context reuse: cache scalar numeric X/Z inputs, never a tree leaf. */
    private static final class XzBiomeTargets {
        private static final int SIDE=16,SLOTS=SIDE*SIDE,FIELDS=5;
        private final long[] keys=new long[SLOTS], quantized=new long[SLOTS*FIELDS];
        private final float[] offsets=new float[SLOTS];
        private final boolean[] present=new boolean[SLOTS];
    }

    private final Tables data;
    private final Sampler[] functions;
    private final TerrainNoise[] noises;
    private final int[] fields;
    private final int stockEndCorner;
    private final int surfaceCorner;
    private final XzBiomePlan stockXzBiomes;
    private final long seed;
    private final boolean legacy, stockEndErosion;
    private final WorldgenRandom.LegacyPositions previous;
    private final WorldgenRandom.XoroshiroPositions modern;
    private TerrainNoise endNoise;
    private StockCaveDensity stockCaves;

    public ClimateRouter(String settings, long seed) { this(settings,seed,false); }

    ClimateRouter(String settings,long seed,boolean terrain) { this(settings,seed,terrain,null); }

    ClimateRouter(String settings,long seed,boolean terrain,Boolean legacyOverride) {
        data = terrain ? TerrainTables.DATA : BuiltIn.DATA;
        String key=qualified(settings);
        var raw = data.settings.get(key);
        if (raw == null) throw new IllegalArgumentException("no climate settings "+settings);
        var roots = list(raw);
        this.seed = seed;
        // Both pinned End tables use max(slice at y=0, end islands).
        stockEndErosion=key.equals("minecraft:end");
        legacy = legacyOverride!=null?legacyOverride:Boolean.TRUE.equals(roots.getFirst());
        previous = legacy ? new WorldgenRandom.Legacy(seed).forkPositional() : null;
        modern = legacy ? null : new WorldgenRandom.Xoroshiro(seed).forkPositional();
        noises = new TerrainNoise[data.noise.size()];
        functions = new Sampler[data.nodes.size()];
        fields = new int[roots.size()-1];
        for (int i=0;i<fields.length;i++) fields[i]=integer(roots.get(i+1));
        stockEndCorner=terrain&&stockEndErosion&&fields.length>6?stockEndCorner(data,fields[6]):-1;
        surfaceCorner=terrain&&legacyOverride==null&&fields.length>7?surfaceCorner(data,fields[7]):-1;
        stockXzBiomes=terrain||legacyOverride!=null?null:switch(key) {
            case "minecraft:overworld" -> BuiltIn.OVERWORLD_BIOMES;
            case "minecraft:amplified" -> BuiltIn.AMPLIFIED_BIOMES;
            default -> null;
        };
        // The End uses no other dimensions' normal-noise lattices.
        int[] plan=stockEndErosion?(terrain?TerrainTables.END_PLAN:BuiltIn.END_PLAN):null;
        if(plan==null) {
            for(int i=0;i<functions.length;i++) functions[i]=compile(list(data.nodes.get(i)));
            if(terrain&&legacyOverride==null) {
                int[] columns=TerrainTables.COLUMNS;
                for(int i=0;i<columns.length;i++)functions[columns[i]]=horizontal(i,functions[columns[i]]);
            }
        } else {
            for(int i:plan) functions[i]=compile(list(data.nodes.get(i)));
        }
    }

    public Context context() { return new Context(this,functions.length); }

    /** Named stock Overworld nodes, as raw single points before climate quantization. */
    public static final class OverworldDensityPoints {
        private final ClimateRouter graph;

        public OverworldDensityPoints(long seed) {
            graph = new ClimateRouter("minecraft:overworld", seed);
        }

        public float at(String name, int x, int y, int z) {
            int field = switch (name) {
                case "minecraft:overworld/continents" -> 2;
                case "minecraft:overworld/erosion" -> 3;
                case "minecraft:overworld/ridges" -> 5;
                default -> throw new UnsupportedOperationException("density point is outside the stock loan");
            };
            return graph.terrainValue(graph.context(), field, x, y, z, false);
        }
    }

    public Target atQuart(Context context, int quartX, int quartY, int quartZ) {
        return atBlock(context,quartX<<2,quartY<<2,quartZ<<2);
    }

    public Target atBlock(Context context,int x,int y,int z) {
        begin(context);
        return new Target(quantize(context.call(fields[0],x,y,z)),quantize(context.call(fields[1],x,y,z)),
                quantize(context.call(fields[2],x,y,z)),quantize(context.call(fields[3],x,y,z)),
                quantize(context.call(fields[4],x,y,z)),quantize(context.call(fields[5],x,y,z)));
    }

    Target stockBiomeTargetAtQuart(Context c,int qx,int qy,int qz) {
        long[] out=new long[6];
        stockBiomeTargetAtQuart(c,qx,qy,qz,out);
        return new Target(out[0],out[1],out[2],out[3],out[4],out[5]);
    }

    // The biome resolver owns this buffer and reuses it across quart samples.
    void stockBiomeTargetAtQuart(Context c,int qx,int qy,int qz,long[] out) {
        if(out.length<6) throw new IllegalArgumentException("six climate coordinates required");
        var plan=stockXzBiomes;
        // Keep single-height carver probes and all blended or bulk contexts unchanged.
        if(plan==null||qy==0||c.blendAccess!=null||c.mode!=0) {
            begin(c);
            int x=qx<<2,y=qy<<2,z=qz<<2;
            for(int i=0;i<6;i++) out[i]=quantize(c.call(fields[i],x,y,z));
            return;
        }
        begin(c);
        int x=qx<<2,y=qy<<2,z=qz<<2;
        var memo=c.xzBiomeTargets;
        if(memo==null)c.xzBiomeTargets=memo=new XzBiomeTargets();
        int at=(qx&15)+((qz&15)<<4), index=at*XzBiomeTargets.FIELDS;
        long key=((long)x<<32)|Integer.toUnsignedLong(z);
        if(!memo.present[at]||memo.keys[at]!=key) {
            memo.quantized[index]=quantize(c.call(fields[0],x,y,z));
            memo.quantized[index+1]=quantize(c.call(fields[1],x,y,z));
            memo.quantized[index+2]=quantize(c.call(fields[2],x,y,z));
            memo.quantized[index+3]=quantize(c.call(fields[3],x,y,z));
            memo.quantized[index+4]=quantize(c.call(fields[5],x,y,z));
            memo.offsets[at]=c.call(plan.offset(),x,y,z);
            memo.keys[at]=key;
            memo.present[at]=true;
        }
        // Preserve the graph's left-to-right float add and one final quantization.
        long depth=quantize(c.call(plan.gradient(),x,y,z)+memo.offsets[at]);
        out[0]=memo.quantized[index]; out[1]=memo.quantized[index+1]; out[2]=memo.quantized[index+2];
        out[3]=memo.quantized[index+3]; out[4]=depth; out[5]=memo.quantized[index+4];
    }

    private static int surfaceCorner(Tables table,int root) {
        var grid=list(table.nodes.get(root));
        if(grid.size()!=5||!"grid".equals(grid.getFirst())||integer(grid.get(2))!=16
                ||integer(grid.get(3))!=1||integer(grid.get(4))!=16)return -1;
        int src=integer(grid.get(1));
        return "top".equals(list(table.nodes.get(src)).getFirst())?src:-1;
    }

    /** The first request in an unblended, aligned surface tile reads all four corners.
     * The bulk interpolator uses a weighted X blend and a step along Z. */
    final class SurfaceTile {
        private final Context context;
        private final TerrainNoise.Volume volume;
        private final boolean aligned;
        private boolean ready;
        private float nw,ne,sw,se;

        SurfaceTile(Context context,int x,int z) {
            this.context=context;
            volume=new TerrainNoise.Volume(16,1,16,x,0,z,1,1,1);
            aligned=surfaceCorner>=0&&context.blendAccess==null&&((x|z)&15)==0
                    &&x>=-30_000_000&&x<=29_999_984&&z>=-30_000_000&&z<=29_999_984;
        }

        float at(int x,int z) {
            int dx=x-volume.x(),dz=z-volume.z();
            if(!aligned||(dx|dz)<0||dx>=16||dz>=16||context.blendAccess!=null)
                return terrainBulkValue(context,7,x,0,z,volume);
            if(!ready) {
                int x0=volume.x(),z0=volume.z();
                begin(context);
                nw=context.asVolume(surfaceCorner,x0,0,z0);
                ne=context.asVolume(surfaceCorner,x0+16,0,z0);
                sw=context.asVolume(surfaceCorner,x0,0,z0+16);
                se=context.asVolume(surfaceCorner,x0+16,0,z0+16);
                ready=true;
            }
            float u=dx*(1f/16);
            float north=(1f-u)*nw+u*ne;
            float south=(1f-u)*sw+u*se;
            return north+(south-north)*(1f/16)*dz;
        }
    }

    // Do not route a different or custom density graph through the exact End kernel.
    private static int stockEndCorner(Tables data,int root) {
        var add=list(data.nodes.get(root));
        if (!"add".equals(add.getFirst())) return -1;
        var zero=list(data.nodes.get(integer(add.get(2))));
        if (!"v".equals(zero.getFirst()) || Float.floatToRawIntBits(floating(zero,1))!=0) return -1;
        var squeeze=list(data.nodes.get(integer(add.get(1))));
        if (!"squeeze".equals(squeeze.getFirst())) return -1;
        var grid=list(data.nodes.get(integer(squeeze.get(1))));
        return "grid".equals(grid.getFirst())&&integer(grid.get(2))==8&&integer(grid.get(3))==4
                &&integer(grid.get(4))==8?integer(grid.get(1)):-1;
    }

    boolean provenEndMaterialCeiling() { return stockEndCorner>=0&&data.provenEndCeiling; }

    /** Stock End's 3×Y×3 corner grid for one exact, unblended dense chunk. */
    float[] stockEndChunkCorners(Context c,TerrainNoise.Volume v) {
        if(stockEndCorner<0||c.blendAccess!=null||v.width()!=16||v.depth()!=16
                ||v.stepX()!=1||v.stepY()!=1||v.stepZ()!=1||v.height()<16||v.height()>128
                ||(v.x()&15)!=0||(v.z()&15)!=0||(v.y()&15)!=0||(v.height()&15)!=0
                ||v.x()< -30_000_000||v.z()< -30_000_000||v.x()>29_999_984||v.z()>29_999_984
                ||v.y()<0||v.y()+v.height()>128) return null;
        int planes=(v.height()>>2)+1;
        float[] grid=new float[9*planes];
        for(int x=0;x<3;x++) for(int z=0;z<3;z++) for(int y=0;y<planes;y++) {
            begin(c);
            grid[(x*3+z)*planes+y]=c.asVolume(stockEndCorner,v.x()+(x<<3),v.y()+(y<<2),v.z()+(z<<3));
        }
        return grid;
    }

    /** Unit-step End density export, with raw floats rather than block classifications. */
    float[] stockEndChunkDensity(Context c,TerrainNoise.Volume v) {
        float[] grid=stockEndChunkCorners(c,v);
        if(grid==null)return null;
        int planes=(v.height()>>2)+1;
        float[] out=new float[v.size()];
        int at=0;
        for(int x=0;x<16;x++) for(int z=0;z<16;z++) {
            int p00=((x>>3)*3+(z>>3))*planes,p01=p00+planes,p10=p00+3*planes,p11=p10+planes;
            float fx=(x&7)*0.125f, fz=(z&7)*0.125f, ix=1f-fx, iz=1f-fz;
            float low=iz*(ix*grid[p00]+fx*grid[p10])+fz*(ix*grid[p01]+fx*grid[p11]);
            for(int y=1;y<planes;y++) {
                float high=iz*(ix*grid[p00+y]+fx*grid[p10+y])+fz*(ix*grid[p01+y]+fx*grid[p11+y]);
                float step=(high-low)*0.25f;
                // Multiplying by zero and adding +0 are intentional (signed zero, NaN).
                for(int dy=0;dy<4;dy++) out[at++]=DensityUnary.SQUEEZE.sample(low+step*dy)+0f;
                low=high;
            }
        }
        return out;
    }

    EndColumnSampler stockEndColumnSampler() {
        return stockEndCorner<0?null:new EndColumnSampler();
    }

    /** Detached per-owner corner columns, never used with blending or external nodes. */
    final class EndColumnSampler {
        private static final int SIDE=8, Y=33;
        private final Context scratch=context();
        private final int[] xs=new int[SIDE*SIDE],zs=new int[SIDE*SIDE];
        private final long[] present=new long[SIDE*SIDE];
        private final float[] values=new float[SIDE*SIDE*Y];

        static boolean supportsCoordinate(int pos) { return pos>= -30_000_000&&pos<=29_999_984; }

        private static boolean supported(int x,int z,int low,int height) {
            return (low&15)==0&&(height&15)==0&&height>=16&&height<=128&&low>=0&&low<=128-height
                    &&supportsCoordinate(x)&&supportsCoordinate(z);
        }

        float[] density(int x,int z,int low,int height) {
            if(!supported(x,z,low,height)) return null;
            int dx=x&7,dz=z&7,x0=x-dx,z0=z-dz;
            float fx=dx*0.125f,fz=dz*0.125f,ix=1f-fx,iz=1f-fz;
            float[] out=new float[height];
            int at00=slot(x0,z0), at01=dz==0?-1:slot(x0,z0+8);
            int at10=dx==0?-1:slot(x0+8,z0), at11=dx==0||dz==0?-1:slot(x0+8,z0+8);
            float y0=0f;
            for(int dy=0;dy<=height;dy+=4) {
                int yi=(low+dy)>>2;
                float y1=plane(at00,at01,at10,at11,yi,fx,fz,ix,iz);
                if(dy!=0) {
                    float step=(y1-y0)*0.25f;
                    for(int i=0;i<4;i++)out[dy-4+i]=DensityUnary.SQUEEZE.sample(y0+step*i)+0f;
                }
                y0=y1;
            }
            return out;
        }

        /** Highest solid block Y; the value below the range for an empty supported column. */
        int firstSolid(int x,int z,int low,int height) {
            return firstSolidAtLeast(x,z,low,height,low);
        }

        int firstSolidAtLeast(int x,int z,int low,int height,int minimum) {
            if(!supported(x,z,low,height)) return Integer.MIN_VALUE;
            int lowest=Math.max(low,minimum);
            int top=low+height;
            // Keep the actual plane at Y=96 to interpolate the band immediately below it.
            if(provenEndMaterialCeiling()) top=Math.min(top,96);
            if(lowest>=top) return low-1;
            int dx=x&7,dz=z&7,x0=x-dx,z0=z-dz;
            float fx=dx*0.125f,fz=dz*0.125f,ix=1f-fx,iz=1f-fz;
            int at00=slot(x0,z0),at01=dz==0?-1:slot(x0,z0+8);
            int at10=dx==0?-1:slot(x0+8,z0),at11=dx==0||dz==0?-1:slot(x0+8,z0+8);
            float y1=plane(at00,at01,at10,at11,top>>2,fx,fz,ix,iz);
            int bottomCell=lowest&~3;
            for(int y=top-4;y>=bottomCell;y-=4) {
                float y0=plane(at00,at01,at10,at11,y>>2,fx,fz,ix,iz);
                float step=(y1-y0)*0.25f;
                // Reverse visitation only: reconstruct the same float as the full column.
                // Include the rest of the bottom cell: any height below the cutoff still rejects.
                for(int i=3;i>=0;i--)
                    if(DensityUnary.SQUEEZE.sample(y0+step*i)+0f>0f) return y+i;
                y1=y0;
            }
            return low-1;
        }

        private float plane(int at00,int at01,int at10,int at11,int yi,float fx,float fz,float ix,float iz) {
            float front=corner(at00,yi);
            // Aligned axes in a one-column volume take only the nearest corner.
            if(at10>=0) front=ix*front+fx*corner(at10,yi);
            if(at01<0) return front;
            float back=corner(at01,yi);
            if(at11>=0) back=ix*back+fx*corner(at11,yi);
            return iz*front+fz*back;
        }

        private int slot(int x,int z) {
            int at=((x>>3)&(SIDE-1))+(((z>>3)&(SIDE-1))*SIDE);
            if(xs[at]!=x||zs[at]!=z) {
                xs[at]=x; zs[at]=z; present[at]=0;
            }
            return at;
        }

        private float corner(int at,int y) {
            long bit=1L<<y;
            int cell=at*Y+y;
            if((present[at]&bit)==0) {
                begin(scratch);
                values[cell]=scratch.asVolume(stockEndCorner,xs[at],y<<2,zs[at]);
                present[at]|=bit;
            }
            return values[cell];
        }
    }

    boolean stockEndErosion() { return stockEndErosion; }

    public float erosionAtBlock(Context context,int x,int y,int z) {
        begin(context);
        return context.call(fields[3],x,y,z);
    }

    float terrainValue(Context context,int field,int x,int y,int z,boolean volume) {
        begin(context);
        return volume ? context.asVolume(fields[field],x,y,z) : context.call(fields[field],x,y,z);
    }

    float[] stockOverworldChunkDensity(Context context,TerrainNoise.Volume v) {
        if(data!=TerrainTables.DATA||context.blendAccess!=null||context.mode!=0||!OverworldDenseGrid.eligible(v))
            return null;
        var plan=TerrainTables.OVERWORLD_GRID;
        if(plan==null||fields[6]!=plan.root())plan=TerrainTables.AMPLIFIED_GRID;
        if(plan==null||fields[6]!=plan.root())return null;
        context.clearCaveScratch();
        context.columnValues=new ColumnValues(v);
        try {
            return OverworldDenseGrid.sample(plan,v,(node,x,y,z)->{
                begin(context);
                return context.asVolume(node,x,y,z);
            });
        } finally {
            context.columnValues=null;
        }
    }

    float[] stockOverworldColumnDensity(Context context,TerrainNoise.Volume v) {
        if(data!=TerrainTables.DATA||context.blendAccess!=null||context.mode!=0||!OverworldDenseGrid.columnEligible(v))
            return null;
        var plan=TerrainTables.OVERWORLD_GRID;
        if(plan==null||fields[6]!=plan.root())plan=TerrainTables.AMPLIFIED_GRID;
        if(plan==null||fields[6]!=plan.root())return null;
        context.clearCaveScratch();
        context.columnValues=new ColumnValues(new TerrainNoise.Volume(1,1,1,v.x()&~3,0,v.z()&~3,1,1,1));
        try {
            return OverworldDenseGrid.sampleColumn(plan,v,(node,x,y,z)->{
                begin(context);
                return context.asVolume(node,x,y,z);
            });
        } finally { context.columnValues=null; }
    }

    /** Material-only prefix; the caller emits ordinary air above the exact aquifer floor.
     * An exported raw density column always stays on stockOverworldColumnDensity. */
    float[] stockColumnMaterialPrefix(Context c,TerrainNoise.Volume v,int skyFloor) {
        if(!data.provenEndCeiling||legacy||c.blendAccess!=null||c.mode!=0||!OverworldDenseGrid.columnEligible(v)
                ||TerrainTables.OVERWORLD_GRID==null||fields[6]!=TerrainTables.OVERWORLD_GRID.root())return null;
        c.clearCaveScratch();
        c.columnValues=new ColumnValues(new TerrainNoise.Volume(1,1,1,v.x()&~3,0,v.z()&~3,1,1,1));
        try {
            OverworldDenseGrid.Corner corner=(node,x,y,z)->{begin(c);return c.asVolume(node,x,y,z);};
            int height=OverworldDenseGrid.columnSkyPrefix(v,skyFloor,corner);
            if(height==0)return new float[0];
            var prefix=height==v.height()?v:new TerrainNoise.Volume(1,height,1,v.x(),v.y(),v.z(),1,1,1);
            return OverworldDenseGrid.sampleColumn(TerrainTables.OVERWORLD_GRID,prefix,corner);
        } finally {c.columnValues=null;}
    }

    /** Exact decoded-table and root admission for early pure stock aquifer learning. */
    boolean pureStockAquifer() {
        if(data!=TerrainTables.DATA||!data.provenEndCeiling||legacy)return false;
        var plan=TerrainTables.OVERWORLD_GRID;
        if(plan==null||fields[6]!=plan.root())plan=TerrainTables.AMPLIFIED_GRID;
        return plan!=null&&fields[6]==plan.root();
    }

    /** Material-only proof. The decoded table's existing SHA-256 gate is shared with the
     * exact stock End ceiling proof; unlike the raw dense route, no other graph qualifies. */
    OverworldDenseGrid.MaterialVolume stockOverworldChunkMaterials(Context context,TerrainNoise.Volume v,int skyFloor) {
        return stockOverworldChunkMaterials(context,v,skyFloor,null);
    }
    OverworldDenseGrid.MaterialVolume stockOverworldChunkMaterials(Context context,TerrainNoise.Volume v,int skyFloor,TerrainAquifer aquatic) {
        if(data!=TerrainTables.DATA||!data.provenEndCeiling||legacy||context.blendAccess!=null
                ||context.mode!=0||!OverworldDenseGrid.eligible(v))return null;
        var plan=TerrainTables.OVERWORLD_GRID;
        if(plan==null||fields[6]!=plan.root())plan=TerrainTables.AMPLIFIED_GRID;
        if(plan==null||fields[6]!=plan.root())return null;
        context.clearCaveScratch();
        var retained=context.materialColumns;
        context.columnValues=retained!=null&&retained.x0==v.x()&&retained.z0==v.z()
                ?retained:new ColumnValues(v);
        try {
            OverworldDenseGrid.Corner corners=(node,x,y,z)->{
                begin(context);
                return context.asVolume(node,x,y,z);
            };
            int provedSky=plan==TerrainTables.OVERWORLD_GRID
                    ?OverworldDenseGrid.monotoneSkyFloor(v,skyFloor,corners):Integer.MAX_VALUE;
            return OverworldDenseGrid.materials(plan,v,skyFloor,aquatic,provedSky,corners);
        } finally {
            context.columnValues=null;
        }
    }

    float terrainBulkValue(Context context,int field,int x,int y,int z,TerrainNoise.Volume v) {
        begin(context);
        context.bulk(v);
        try { return context.asVolume(fields[field],x,y,z); }
        finally { context.bulk(null); }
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

    /** Exact stock noodle lattice corners, before any interpolation. The pinned
     * gradient is the identity on this Y band, and the range endpoints are integral. */
    static float stockNoodle(TerrainNoise noise,int kind,int x,int y,int z) {
        if(y< -60||y>=321)return kind==0?-1f:0f;
        double scale=kind>=2?2.6666666666666665:1.0;
        float value=noise.volumePoint(x,y,z,scale,scale,1f);
        return kind==1?(value==0f?0f:value*-.025f)+-.075f:value;
    }

    /** In the pinned old blend, the native smeared octave bound and normalized
     * lower/upper FBM weights give |old156| < 2.01 (also used by monotone sky).
     * A finite prefix >4.36 therefore places the original terrain above 2.35:
     * the deep cave branch is selected and its sole terrain-dependent term,
     * clamp(terrain * -.64f + 1.5f, 0f, .5f), is exactly positive zero.
     */
    static boolean stockDeepSaturated(float prefix) {
        return Float.isFinite(prefix)&&prefix>4.36f;
    }

    private Sampler compile(List<?> n) {
        String op=(String)n.getFirst();
        return switch(op) {
            case "v" -> { float value=floating(n,1); yield (c,x,y,z)->value; }
            case "n0" -> {
                var noise=noise(integer(n.get(1)));
                double xz=decimal(n,2), ys=decimal(n,3);
                yield (c,x,y,z)->{
                    if (!c.isVolume()) return noise.sample(x*xz,y*ys,z*xz);
                    if (ys!=0.0 && c.bulk!=null && c.bulk.height()>1)
                        return noise.volumePoint3d(x,y,z,xz,ys,1f);
                    return noise.volumePoint(x,y,z,xz,ys,1f);
                };
            }
            case "n" -> {
                var noise=noise(integer(n.get(1)));
                double xz=decimal(n,2), ys=decimal(n,3);
                int sx=integer(n.get(4)), sy=integer(n.get(5)), sz=integer(n.get(6));
                yield (c,x,y,z)->noise.sample(x*xz+c.call(sx,x,y,z), y*ys+c.call(sy,x,y,z), z*xz+c.call(sz,x,y,z));
            }
            case "a","b" -> {
                var noise=noise(integer(n.get(1)));
                var shift = op.equals("a") ? DensityNoise.Shift.A : DensityNoise.Shift.B;
                yield (c,x,y,z)->c.isVolume()?shift.volume(noise,x,y,z):shift.point(noise,x,y,z);
            }
            case "g" -> {
                var gradient = DensityGradient.resolved(integer(n.get(1)), integer(n.get(6)),
                        integer(n.get(2)), integer(n.get(3)), floating(n,4), floating(n,5));
                yield (c,x,y,z)->gradient.sample(x,y,z);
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
            case "add","sub","mul","div","min","max" -> {
                int a=integer(n.get(1)), b=integer(n.get(2));
                yield switch(op) {
                    case "add" -> (c,x,y,z)->c.call(a,x,y,z)+c.call(b,x,y,z);
                    case "sub" -> (c,x,y,z)->c.call(a,x,y,z)-c.call(b,x,y,z);
                    case "mul" -> (c,x,y,z)->{ float v=c.call(a,x,y,z); return v==0f?0f:v*c.call(b,x,y,z); };
                    case "div" -> (c,x,y,z)->{ float v=c.call(a,x,y,z); return v==0f?0f:v/c.call(b,x,y,z); };
                    case "min" -> (c,x,y,z)->Math.min(c.call(a,x,y,z),c.call(b,x,y,z));
                    default -> (c,x,y,z)->Math.max(c.call(a,x,y,z),c.call(b,x,y,z));
                };
            }
            case "clamp" -> {
                int src=integer(n.get(1)); float low=floating(n,2), high=floating(n,3);
                yield (c,x,y,z)->Math.clamp(c.call(src,x,y,z),low,high);
            }
            case "slice" -> {
                int axis=integer(n.get(1)), at=integer(n.get(2)), src=integer(n.get(3));
                yield (c,x,y,z)->c.call(src,axis==0?at:x,axis==1?at:y,axis==2?at:z);
            }
            case "d" -> {
                var distance = DensityDistance.resolved(integer(n.get(1)), integer(n.get(2)), integer(n.get(3)), integer(n.get(4)));
                yield (c,x,y,z)->distance.sample(x,y,z);
            }
            case "end" -> {
                if(endNoise==null) {
                    var r=new WorldgenRandom.Legacy(seed);
                    r.consume(17292);
                    endNoise=TerrainNoise.simplex(r,true);
                }
                yield (c,x,y,z)->c.endHeight(x,z);
            }
            case "abs","squeeze","cube","square","half_negative","quarter_negative" -> {
                int src=integer(n.get(1));
                var transform=DensityUnary.named(op);
                yield (c,x,y,z)->transform.sample(c.call(src,x,y,z));
            }
            case "range" -> {
                int src=integer(n.get(1)), inside=integer(n.get(4)), outside=integer(n.get(5));
                float low=floating(n,2), high=floating(n,3);
                if(data==TerrainTables.DATA&&data.provenEndCeiling&&!legacy&&src==279
                        &&low==-60f&&high==321f) {
                    int kind=switch(inside){case 280->0;case 288->1;case 291->2;case 295->3;default->-1;};
                    if(kind>=0) {
                        var leaf=noise(23+kind);
                        yield (c,x,y,z)->{
                            if(c.columnValues!=null&&c.mode==Context.VOLUME)
                                return stockNoodle(leaf,kind,x,y,z);
                            return c.call(DensitySelector.inRange(c.call(src,x,y,z),low,high)?inside:outside,x,y,z);
                        };
                    }
                }
                // These three range roots share the same pinned cave DAG. Outside
                // the exact stock corner owner the original interpreter remains.
                if(data==TerrainTables.DATA&&data.provenEndCeiling&&!legacy
                        &&(src==157||src==474||src==543)&&low==-1_000_000f&&high==1.5625f) {
                    if(stockCaves==null)stockCaves=new StockCaveDensity(this::noise,true);
                    var caves=stockCaves;
                    int prefix=src==157?155:src==474?473:542;
                    yield (c,x,y,z)->{
                        if(c.columnValues!=null&&c.mode==Context.VOLUME) {
                            float base=c.call(prefix,x,y,z);
                            float terrain=stockDeepSaturated(base)?2.5f:base+c.call(156,x,y,z);
                            return caves.sample(terrain,x,y,z,c.caveScratch(caves));
                        }
                        float v=c.call(src,x,y,z);
                        return c.call(DensitySelector.inRange(v,low,high)?inside:outside,x,y,z);
                    };
                }
                yield (c,x,y,z)->{
                    float v=c.call(src,x,y,z);
                    return c.call(DensitySelector.inRange(v,low,high)?inside:outside,x,y,z);
                };
            }
            case "select" -> {
                int src=integer(n.get(1));
                var boundaries=list(n.get(2));
                var alternatives=list(n.get(3));
                float[] limits=new float[boundaries.size()];
                int[] choices=new int[alternatives.size()];
                for (int i=0;i<limits.length;i++) limits[i]=floating(boundaries,i);
                for (int i=0;i<choices.length;i++) choices[i]=integer(alternatives.get(i));
                if (limits.length+1!=choices.length) throw new IllegalArgumentException("invalid density select");
                yield (c,x,y,z)->{
                    float v=c.call(src,x,y,z);
                    return c.call(choices[DensitySelector.intervalIndex(v,limits)],x,y,z);
                };
            }
            case "grid" -> {
                int src=integer(n.get(1)), sx=integer(n.get(2)),sy=integer(n.get(3)),sz=integer(n.get(4));
                yield (c,x,y,z)->linearGrid(c,src,sx,sy,sz,x,y,z);
            }
            case "top" -> {
                int src=integer(n.get(1)), bound=integer(n.get(2)), low=integer(n.get(3)), cell=integer(n.get(4));
                var plan=StockFindTop.compile(data.nodes,src);
                yield (c,x,y,z)->{
                    int top=(int)Math.floor(c.call(bound,x,0,z)/(float)cell)*cell;
                    if(top<=low) return low;
                    if(plan!=null && c.blendAccess==null) {
                        if(c.findTopScratch==null) c.findTopScratch=new float[StockFindTop.SCRATCH];
                        plan.prepare(c.findTopNodes,c.findTopScratch,x,z);
                        for(int by=top;by>=low;by-=cell) if(plan.at(c.findTopScratch,by)>0f) return by;
                        return low;
                    }
                    for(int by=top;by>=low;by-=cell) if(c.call(src,x,by,z)>0f) return by;
                    return low;
                };
            }
            case "old" -> blended(n);
            case "ba" -> (c,x,y,z)->c.blendAccess==null?1f:c.blendAccess.alpha(x,z);
            case "bo" -> (c,x,y,z)->c.blendAccess==null?0f:c.blendAccess.offset(x,z);
            case "bd" -> {
                int src=integer(n.get(1));
                yield (c,x,y,z)->{
                    float input=c.call(src,x,y,z);
                    return c.blendAccess==null?input:c.blendAccess.density(x,y,z,input);
                };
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

    private Sampler blended(List<?> n) {
        var parameters = new DensityBlended.Parameters(decimal(n,1), decimal(n,2), decimal(n,3), decimal(n,4), decimal(n,5));
        WorldgenRandomBits random=legacy?new WorldgenRandom.Legacy(seed):modern.fromHashOf("minecraft:terrain");
        var sampler = new DensityBlended(random, parameters);
        return (c,x,y,z)->c.isVolume() ? sampler.inVolume(x,y,z) : sampler.sample(x,y,z);
    }

    private static float linearGrid(Context c,int src,int sx,int sy,int sz,int x,int y,int z) {
        if (c.bulk!=null) return bulkGrid(c,src,sx,sy,sz,x,y,z,c.bulk);
        int dx=Math.floorMod(x,sx),dy=Math.floorMod(y,sy),dz=Math.floorMod(z,sz);
        if ((dx|dy|dz)==0 && !c.isVolume()) return c.call(src,x,y,z);
        int a=x-dx,b=y-dy,e=z-dz;
        float u=(float)dx/sx,v=(float)dy/sy,w=(float)dz/sz;
        float x0=1f-u,y0=1f-v,z0=1f-w;
        float c00=x0*c.asVolume(src,a,b,e)+u*c.asVolume(src,a+sx,b,e);
        float c10=x0*c.asVolume(src,a,b+sy,e)+u*c.asVolume(src,a+sx,b+sy,e);
        float c01=x0*c.asVolume(src,a,b,e+sz)+u*c.asVolume(src,a+sx,b,e+sz);
        float c11=x0*c.asVolume(src,a,b+sy,e+sz)+u*c.asVolume(src,a+sx,b+sy,e+sz);
        return y0*(z0*c00+w*c01)+v*(z0*c10+w*c11);
    }

    private static boolean gridAligned(int min,int step,int count,int size) {
        return Math.floorMod(min,size)==0 && (count==1 || step%size==0);
    }

    // The original bulk upscaler uses step arithmetic in its innermost linear axis,
    // unlike the weighted X/Z/Y scalar interpolation. Aligned axes use nearest samples.
    private static boolean dense(TerrainNoise.Volume box) {
        return box.stepX()==1&&box.stepY()==1&&box.stepZ()==1&&box.width()>1&&box.height()>1&&box.depth()>1;
    }

    private static float bulkGrid(Context c,int src,int sx,int sy,int sz,int x,int y,int z,TerrainNoise.Volume box) {
        boolean dense=dense(box);
        c.bulk(null);
        try {
            // A unit-step, multi-sample Y axis cannot be aligned when sy > 1.
            if (dense && sy > 1 && c.reuseCorners)
                return c.stockPlanes.sample(c, src, sx, sy, sz, x, y, z, box);
            boolean ax=gridAligned(box.x(),box.stepX(),box.width(),sx);
            boolean ay=gridAligned(box.y(),box.stepY(),box.height(),sy);
            boolean az=gridAligned(box.z(),box.stepZ(),box.depth(),sz);
            if (ax&&ay&&az) return c.bulkCorner(src,x,y,z);
            int px=box.width()==1?1:box.stepX(),py=box.height()==1?1:box.stepY(),pz=box.depth()==1?1:box.stepZ();
            boolean fallback=(!ax && (sx%px!=0||Math.floorMod(box.x(),sx)%px!=0))||
                    (!ay && (sy%py!=0||Math.floorMod(box.y(),sy)%py!=0))||
                    (!az && (sz%pz!=0||Math.floorMod(box.z(),sz)%pz!=0));
            if (fallback) {
                px=py=pz=1;
                ax=box.width()==1&&Math.floorMod(box.x(),sx)==0 || sx==1;
                ay=box.height()==1&&Math.floorMod(box.y(),sy)==0 || sy==1;
                az=box.depth()==1&&Math.floorMod(box.z(),sz)==0 || sz==1;
            } else if (dense) {
                // InterpolatedFunction's dense specialization treats X/Z as linear.
                ax=az=false; ay=sy==1;
            }
            var dx=Math.floorMod(x,sx); var dy=Math.floorMod(y,sy); var dz=Math.floorMod(z,sz);
            int x0=x-dx,y0=y-dy,z0=z-dz;
            int x1=ax?x0:Math.min(x0+sx,maxCorner(box.x(),box.stepX(),box.width(),sx));
            int y1=ay?y0:Math.min(y0+sy,maxCorner(box.y(),box.stepY(),box.height(),sy));
            int z1=az?z0:Math.min(z0+sz,maxCorner(box.z(),box.stepZ(),box.depth(),sz));
            float u=ax?0f:(float)(dx/px)/(sx/px), w=az?0f:(float)(dz/pz)/(sz/pz);
            float c00=blendX(c,src,x0,x1,y0,z0,u,ax), c01=blendX(c,src,x0,x1,y0,z1,u,ax);
            if (ay) return az?c00:c00+(c01-c00)*(1f/(sz/pz))*(dz/pz);
            float c10=blendX(c,src,x0,x1,y1,z0,u,ax), c11=blendX(c,src,x0,x1,y1,z1,u,ax);
            float w0=az?c00:(1f-w)*c00+w*c01, w1=az?c10:(1f-w)*c10+w*c11;
            return w0+(w1-w0)*(1f/(sy/py))*(dy/py);
        } finally { c.bulk(box); }
    }

    private static float blendX(Context c,int src,int x0,int x1,int y,int z,float a,boolean aligned) {
        float v=c.bulkCorner(src,x0,y,z);
        return aligned?v:(1f-a)*v+a*c.bulkCorner(src,x1,y,z);
    }

    private static int maxCorner(int start,int step,int count,int size) {
        int end=start+(count-1)*step;
        int mod=Math.floorMod(end,size);
        return mod==0?end:end+size-mod;
    }

    static TerrainNoise stockNoise(String key, long seed, boolean legacy) {
        key = qualified(key);
        for (var row : TerrainTables.DATA.noise) {
            var raw = list(row);
            if (!key.equals(raw.getFirst())) continue;
            boolean nether = legacyNether(key);
            var random = nether ? netherRandom(key, seed)
                    : legacy ? new WorldgenRandom.Legacy(seed).forkPositional().fromHashOf(key)
                    : new WorldgenRandom.Xoroshiro(seed).forkPositional().fromHashOf(key);
            return createNoise(raw, random, nether);
        }
        throw new UnsupportedOperationException("no pinned stock normal noise " + key);
    }

    private TerrainNoise noise(int index) {
        if (noises[index]!=null) return noises[index];
        var raw=list(data.noise.get(index));
        String key=(String)raw.getFirst();
        boolean nether=legacyNether(key);
        WorldgenRandomBits random=nether?netherRandom(key,seed)
                :legacy?previous.fromHashOf(key):modern.fromHashOf(key);
        return noises[index]=createNoise(raw,random,nether);
    }

    private static boolean legacyNether(String key) {
        return key.equals("minecraft:nether/temperature") || key.equals("minecraft:nether/vegetation");
    }

    private static WorldgenRandom.Legacy netherRandom(String key, long seed) {
        return new WorldgenRandom.Legacy(seed + (key.endsWith("vegetation") ? 1 : 0));
    }

    private static TerrainNoise createNoise(List<?> raw, WorldgenRandomBits random, boolean nether) {
        List<Double> modifiers=new ArrayList<>();
        for (var d:list(raw.get(5))) modifiers.add(((Number)d).doubleValue());
        var p=new TerrainNoise.NormalParameters(decimal(raw,1),integer(raw.get(2)),integer(raw.get(3)),
                TerrainNoise.Normalization.values()[integer(raw.get(4))],modifiers);
        return TerrainNoise.normal(random,p,nether);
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
        int start=p<0?0:p+1;
        if ((p==2&&string.charAt(0)=='.'&&string.charAt(1)=='.')
                ||(p>0&&!resourceChars(string,0,p,false))
                ||!resourceChars(string,start,string.length(),true))
            throw new IllegalArgumentException("invalid resource location "+string);
        if(p>0) return string;
        return "minecraft:"+(p<0?string:string.substring(1));
    }

    private static boolean resourceChars(String value,int start,int end,boolean path) {
        for(int i=start;i<end;i++) {
            char c=value.charAt(i);
            if(!((c>='a'&&c<='z')||(c>='0'&&c<='9')||c=='_'||c=='.'||c=='-'||(path&&c=='/')))
                return false;
        }
        return true;
    }
}
