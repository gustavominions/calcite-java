package calcite.world;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import static calcite.world.SurfaceAssets.i;
import static calcite.world.SurfaceAssets.number;
import static calcite.world.SurfaceAssets.map;
import static calcite.world.SurfaceAssets.text;

/** Material density subgraphs: the same numeric functions used by the terrain compiler. */
final class OreDensity {
    @FunctionalInterface interface Field {
        float at(int x,int y,int z,boolean volume);
        default void beginVolume(TerrainNoise.Volume volume) {}
    }
    private final SurfaceAssets assets;
    private final Function<String,TerrainNoise> noise;
    private final Field overworldDepth;
    private final SurfaceAssets.Settings settings;
    private final long seed;
    private final Map<String,TerrainNoise> legacyNether=new HashMap<>();
    private int nodes;
    private boolean preparedVolume;

    boolean preparedVolume() { return preparedVolume; }

    OreDensity(SurfaceAssets assets,Function<String,TerrainNoise> noise,Field overworldDepth,
               SurfaceAssets.Settings settings,long seed) {
        this.assets=assets; this.noise=noise; this.overworldDepth=overworldDepth; this.settings=settings;this.seed=seed;
    }

    Field read(Object raw,int depth) {
        return field(root(raw,depth));
    }

    private static Field field(DirectDensitySlice.Root root) {
        return new Field() {
            @Override public float at(int x,int y,int z,boolean bulk) {
                return bulk?root.sampler().inVolume(x,y,z):root.sampler().sample(x,y,z);
            }
            @Override public void beginVolume(TerrainNoise.Volume volume) { root.sampler().beginVolume(volume); }
        };
    }

    private static DirectDensitySlice.Root fieldRoot(Field f) {
        return new DirectDensitySlice.Root(7,null,new DirectDensitySlice.Sampler() {
            @Override public float sample(int x,int y,int z) { return f.at(x,y,z,false); }
            @Override public float inVolume(int x,int y,int z) { return f.at(x,y,z,true); }
            @Override public void beginVolume(TerrainNoise.Volume volume) { f.beginVolume(volume); }
        });
    }

    private static Float literal(Object raw) {
        if(raw instanceof Map<?,?> node && "minecraft:constant".equals(ClimateRouter.qualified(text(node.get("type")))))
            raw=node.get("value");
        if(raw instanceof Boolean b) return b?1f:0f;
        if(!(raw instanceof Number n)) return null;
        float v=n.floatValue();
        if(!(v>=-1_000_000f && v<=1_000_000f)) throw new IllegalArgumentException("density constant outside codec range");
        return v;
    }

    private static float constant(Object raw) {
        Float f=literal(raw);
        if(f==null) throw new IllegalArgumentException("expected a density constant");
        return f;
    }

    private static DirectDensitySlice.Root fixed(float n) {
        return new DirectDensitySlice.Root(0,DensityUnary.bounds(n,n),(x,y,z)->n);
    }

    private DensityNoise.Offset offset(Map<?,?> node,String key,int depth) {
        Object v=node.containsKey(key)?node.get(key):0L;
        Float n=literal(v);
        return new DensityNoise.Offset(root(v,depth),n!=null&&Float.floatToRawIntBits(n)==0);
    }

    private DirectDensitySlice.Root root(Object raw,int depth) {
        if(depth>96||++nodes>16384) throw new IllegalArgumentException("ore density exceeds limit");
        if(raw instanceof Number || raw instanceof Boolean) return fixed(constant(raw));
        if(raw instanceof String key) {
            String id=ClimateRouter.qualified(key);
            if(id.equals("minecraft:overworld/depth")) return fieldRoot(overworldDepth);
            Object definition=assets.densities.get(id);
            if(definition==null)throw new IllegalArgumentException("unknown or contextual stock material density "+id);
            return root(definition,depth+1);
        }
        var f=map(raw);
        String id=ClimateRouter.qualified(text(f.get("type")));
        String kind=id.startsWith("minecraft:")?id.substring(10):id;
        return switch(kind) {
            case "cache" -> root(f.get("input"),depth+1);
            case "constant" -> fixed(constant(f.get("value")));
            case "old_blended_noise" -> DensityBlendedSlice.root(f,seed,settings.legacy());
            case "end_outer_islands" -> {
                // Pure XZ source. Native End roots always start with legacy
                // seed; the private volume cache projects away vertical Y.
                preparedVolume=true;
                yield DensityExtended.cache(DensityEndIslands.root(seed));
            }
            case "sub","add","min","max","mul","div" -> {
                Object l=f.get("left"),r=f.get("right");
                yield DensityBinary.named(kind).compile(root(l,depth+1),root(r,depth+1),literal(l),literal(r));
            }
            case "abs","negate","square","cube","sqrt","half_negative","quarter_negative","reciprocal","squeeze","log","sign" -> {
                var in=root(f.get("input"),depth+1);
                var op=DensityUnary.named(kind);
                yield new DirectDensitySlice.Root(in.axes(),op.range(in.range()),new DirectDensitySlice.Sampler() {
                    @Override public float sample(int x,int y,int z) { return op.sample(in.sampler().sample(x,y,z)); }
                    @Override public float inVolume(int x,int y,int z) { return op.sample(in.sampler().inVolume(x,y,z)); }
                    @Override public void beginVolume(TerrainNoise.Volume volume) { in.sampler().beginVolume(volume); }
                });
            }
            case "clamp" -> DensityBinary.clamp(root(f.get("input"),depth+1),constant(f.get("min")),constant(f.get("max")));
            case "range_choice" -> DensitySelector.rangeChoice(root(f.get("input"),depth+1),
                    constant(f.get("min_inclusive")),constant(f.get("max_exclusive")),
                    root(f.get("when_in_range"),depth+1),root(f.get("when_out_of_range"),depth+1));
            case "interval_select" -> {
                List<?> thresholds=ClimateRouter.list(f.get("thresholds")), branches=ClimateRouter.list(f.get("functions"));
                if(thresholds.isEmpty()||branches.size()!=thresholds.size()+1||branches.size()>64)
                    throw new IllegalArgumentException("invalid interval density alternatives");
                float[] limits=new float[thresholds.size()];
                for(int j=0;j<limits.length;j++) {
                    if(!(thresholds.get(j) instanceof Number)) throw new IllegalArgumentException("non-numeric interval threshold");
                    limits[j]=constant(thresholds.get(j));
                    if(j>0&&limits[j]<limits[j-1]) throw new IllegalArgumentException("unordered interval density thresholds");
                }
                var choices=new ArrayList<DirectDensitySlice.Root>();
                for(Object branch:branches) choices.add(root(branch,depth+1));
                yield DensitySelector.intervalSelect(root(f.get("input"),depth+1),limits,List.copyOf(choices));
            }
            case "lerp" -> DensityLerp.compile(root(f.get("alpha"),depth+1),root(f.get("first"),depth+1),root(f.get("second"),depth+1));
            case "pow" -> {
                Object b=f.get("base"),e=f.get("exponent");
                yield DensityPower.compile(root(b,depth+1),root(e,depth+1),literal(b)==null?literal(e):null);
            }
            case "floor","ceil","round","truncate" -> {
                Object rawMultiple=f.containsKey("multiple")?f.get("multiple"):1L;
                Float step=literal(rawMultiple);
                yield DensityRounding.named(kind).compile(root(f.get("input"),depth+1),
                        root(rawMultiple,depth+1),step!=null&&step==1f);
            }
            case "noise" -> DensityNoise.normal(namedNoise(f),number(f.get("xz_scale")),number(f.get("y_scale")),
                    offset(f,"shift_x",depth+1),offset(f,"shift_y",depth+1),offset(f,"shift_z",depth+1));
            case "shift_a","shift_b","shift" -> DensityNoise.shift(namedNoise(f),switch(kind) {
                case "shift_a"->DensityNoise.Shift.A; case "shift_b"->DensityNoise.Shift.B; default->DensityNoise.Shift.XYZ;
            });
            case "gradient" -> {
                var g=DensityGradient.read(f,settings.minY(),settings.height(),settings.sea());
                yield new DirectDensitySlice.Root(g.axes(),g.range(),g::sample);
            }
            case "distance_to_point" -> {
                var d=DensityDistance.read(f);
                yield new DirectDensitySlice.Root(d.axes(),d.range(),d::sample);
            }
            case "slice" -> {
                preparedVolume=true;
                yield DensityAxisSlice.Axis.named(f.get("axis")).compile(root(f.get("input"),depth+1),i(f.get("coordinate")));
            }
            case "find_top_surface" -> {
                preparedVolume=true;
                yield DensityExtended.findTop(root(f.get("density"),depth+1),root(f.get("upper_bound"),depth+1),
                        i(f.get("lower_bound")),i(f.get("cell_height")));
            }
            case "domain_warp" -> {
                preparedVolume=true;
                Object dx=f.containsKey("offset_x")?f.get("offset_x"):0L;
                Object dy=f.containsKey("offset_y")?f.get("offset_y"):0L;
                Object dz=f.containsKey("offset_z")?f.get("offset_z"):0L;
                Float cx=literal(dx),cy=literal(dy),cz=literal(dz);
                if(cx!=null&&cy!=null&&cz!=null&&Float.floatToRawIntBits(cx)==0
                        &&Float.floatToRawIntBits(cy)==0&&Float.floatToRawIntBits(cz)==0)
                    throw new IllegalArgumentException("at least one density warp offset is required");
                yield DensityExtended.warp(root(f.get("input"),depth+1),root(dx,depth+1),root(dy,depth+1),
                        root(dz,depth+1),cx,cy,cz);
            }
            case "spline" -> {
                preparedVolume=true;
                yield DensitySpline.read(f.get("spline"),node->root(node,depth+1));
            }
            case "upscale" -> {
                var child=root(f.get("input"),depth+1);
                if(!preparedVolume&&linear(f.get("x"))&&linear(f.get("y"))&&linear(f.get("z"))) {
                    // The stock ore pack uses this original specialized linear grid.
                    var source=field(child);
                    int sx=cell(map(f.get("x"))),sy=cell(map(f.get("y"))),sz=cell(map(f.get("z")));
                    yield fieldRoot((x,y,z,bulk)->grid(source,sx,sy,sz,x,y,z,bulk));
                }
                preparedVolume=true;
                try { yield DensityExtended.upscale(child,f); }
                catch(UnsupportedOperationException bad){throw new IllegalArgumentException(bad.getMessage(),bad);}
            }
            default -> throw new IllegalArgumentException("unsupported density: "+f.get("type"));
        };
    }

    private TerrainNoise namedNoise(Map<?,?> f) {
        String id=ClimateRouter.qualified(text(f.get("noise")));
        // Functions.noise_sampler, unlike material noise_threshold,
        // seeds these two biome noises from the legacy level seed and
        // seed+1 even under a modern noise setting.
        if(id.equals("minecraft:nether/temperature")||id.equals("minecraft:nether/vegetation"))
            return legacyNether.computeIfAbsent(id,name->TerrainNoise.normal(
                    new WorldgenRandom.Legacy(seed+(name.endsWith("vegetation")?1:0)),assets.noiseParameters(name),true));
        return noise.apply(id);
    }

    private static boolean linear(Object raw) {
        return raw instanceof Map<?,?> f&&"interpolate_linear".equals(f.get("mode"));
    }

    private static int cell(Map<?,?> f) {
        if(!"interpolate_linear".equals(f.get("mode"))) throw new IllegalArgumentException("unsupported ore interpolation");
        int size=i(f.get("cell_size"));
        if(size<=0) throw new IllegalArgumentException("invalid ore interpolation cell");
        return size;
    }

    private static float grid(Field input,int sx,int sy,int sz,int x,int y,int z,boolean bulk) {
        int dx=Math.floorMod(x,sx),dy=Math.floorMod(y,sy),dz=Math.floorMod(z,sz);
        if((dx|dy|dz)==0) return input.at(x,y,z,bulk);
        int x0=x-dx,y0=y-dy,z0=z-dz;
        float wx=(float)dx/sx,wy=(float)dy/sy,wz=(float)dz/sz;
        float x00=x(input,x0,y0,z0,sx,wx),x01=x(input,x0,y0,z0+sz,sx,wx);
        float x10=x(input,x0,y0+sy,z0,sx,wx),x11=x(input,x0,y0+sy,z0+sz,sx,wx);
        float a=(1f-wz)*x00+wz*x01,b=(1f-wz)*x10+wz*x11;
        return bulk?a+(b-a)*(1f/sy)*dy:(1f-wy)*a+wy*b;
    }

    private static float x(Field input,int x,int y,int z,int sx,float wx) {
        return (1f-wx)*input.at(x,y,z,true)+wx*input.at(x+sx,y,z,true);
    }
}
