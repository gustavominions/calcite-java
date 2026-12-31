package calcite.world;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Exact RNG-draw order for the pinned cave/canyon configuration providers. */
final class CarverProviders {
    private static final int DEPTH_CAP=64, LIST_CAP=4096;

    record Bounds(int minY,int height,int sea) {}
    private record Anchor(String kind,int offset) {
        int at(Bounds b) {
            return switch(kind) {
                case "absolute" -> offset;
                case "above_bottom" -> b.minY+offset;
                case "below_top" -> b.minY+b.height-1-offset;
                default -> b.sea+offset;
            };
        }
    }

    @FunctionalInterface interface IntDraw { int draw(WorldgenRandomBits r); }
    @FunctionalInterface interface FloatDraw { float draw(WorldgenRandomBits r); }
    @FunctionalInterface interface Height { int draw(WorldgenRandomBits r,Bounds bounds); }
    record IntegerRange(int min,int max,IntDraw sample) {}
    record FloatRange(float min,float max,FloatDraw sample) {}
    private record Weighted<T>(T value,int weight) {}

    private CarverProviders() {}

    static IntegerRange integer(Object raw,int requiredMin,int requiredMax) {
        IntegerRange provider=intProvider(raw,0);
        if(provider.min<requiredMin||provider.max>requiredMax) throw invalid("int provider exceeds allowed range");
        return provider;
    }

    private static IntegerRange intProvider(Object raw,int depth) {
        depth(depth);
        if(raw instanceof Number||raw instanceof Boolean) {
            int n=i(raw);
            return new IntegerRange(n,n,r->n);
        }
        var vars=SurfaceAssets.map(raw);
        return switch(type(vars)) {
            case "constant" -> intProvider(i(vars.get("value")),depth+1);
            case "uniform","biased_to_bottom","very_biased_to_bottom" -> {
                int lo=i(vars.get("min_inclusive")),hi=i(vars.get("max_inclusive"));
                ordered(lo,hi);
                yield switch(type(vars)) {
                    case "biased_to_bottom" -> new IntegerRange(lo,hi,r->lo+r.nextInt(r.nextInt(hi-lo+1)+1));
                    case "very_biased_to_bottom" -> new IntegerRange(lo,hi,r->lo+r.nextInt(r.nextInt(r.nextInt(hi-lo+1)+1)+1));
                    default -> new IntegerRange(lo,hi,r->r.nextIntBetween(lo,hi));
                };
            }
            case "clamped" -> {
                var source=intProvider(vars.get("source"),depth+1);
                int lo=i(vars.get("min_inclusive")),hi=i(vars.get("max_inclusive"));
                ordered(lo,hi);
                yield new IntegerRange(Math.max(lo,source.min),Math.min(hi,source.max),
                                       r->Math.clamp(source.sample.draw(r),lo,hi));
            }
            case "weighted_list" -> {
                var entries=new ArrayList<Weighted<IntegerRange>>();
                long sum=0;
                int min=Integer.MAX_VALUE,max=Integer.MIN_VALUE;
                for(var item:distribution(vars)) {
                    var entry=SurfaceAssets.map(item);
                    int weight=weight(entry);
                    var part=intProvider(entry.get("data"),depth+1);
                    sum+=weight;
                    min=Math.min(min,part.min); max=Math.max(max,part.max);
                    entries.add(new Weighted<>(part,weight));
                }
                int total=total(sum);
                yield new IntegerRange(min,max,r->pick(entries,total,r).sample.draw(r));
            }
            case "clamped_normal" -> {
                int lo=i(vars.get("min_inclusive")),hi=i(vars.get("max_inclusive"));
                ordered(lo,hi);
                float mean=f(vars.get("mean")),dev=f(vars.get("deviation"));
                yield new IntegerRange(lo,hi,r->(int)Math.clamp(mean+(float)r.nextGaussian()*dev,(float)lo,(float)hi));
            }
            case "trapezoid" -> {
                int lo=i(vars.get("min")),hi=i(vars.get("max")),flat=i(vars.get("plateau"));
                ordered(lo,hi);
                if(flat>hi-lo) throw invalid("int plateau");
                yield new IntegerRange(lo,hi,r->intTrapezoid(lo,hi,flat,r));
            }
            default -> throw invalid("unknown integer provider");
        };
    }

    static FloatRange floating(Object raw,float requiredMin,float requiredMax) {
        var range=floatProvider(raw);
        // Provider bounds use numeric comparisons, unlike the scalar probability codec.
        if(range.min<requiredMin||range.max>requiredMax)
            throw invalid("float provider exceeds allowed range");
        return range;
    }

    static FloatRange floatProvider(Object raw) {
        if(raw instanceof Number||raw instanceof Boolean) {
            float n=f(raw);
            return new FloatRange(n,n,r->n);
        }
        var vars=SurfaceAssets.map(raw);
        return switch(type(vars)) {
            case "constant" -> floatProvider(f(vars.get("value")));
            case "uniform" -> {
                float lo=f(vars.get("min_inclusive")),hi=f(vars.get("max_exclusive"));
                if(hi<=lo) throw invalid("empty float uniform");
                yield new FloatRange(lo,hi,r->r.nextFloat()*(hi-lo)+lo);
            }
            case "clamped_normal" -> {
                float lo=f(vars.get("min")),hi=f(vars.get("max")),mean=f(vars.get("mean")),dev=f(vars.get("deviation"));
                ordered(lo,hi);
                yield new FloatRange(lo,hi,r->Math.clamp(mean+(float)r.nextGaussian()*dev,lo,hi));
            }
            case "trapezoid" -> {
                float lo=f(vars.get("min")),hi=f(vars.get("max")),flat=f(vars.get("plateau"));
                ordered(lo,hi);
                if(flat>hi-lo) throw invalid("float plateau");
                float range=hi-lo,start=(range-flat)/2.0f,end=range-start;
                yield new FloatRange(lo,hi,r->lo+r.nextFloat()*end+r.nextFloat()*start);
            }
            default -> throw invalid("unknown float provider");
        };
    }

    // Native compile_place_ip's supported integer programs. A constant
    // provider is not the same as a uniform provider with equal endpoints:
    // the latter still consumes its RNG draw.
    static int flatIntegerKind(Object raw) {
        if(raw instanceof Number||raw instanceof Boolean)return 0;
        var m=SurfaceAssets.map(raw);
        return switch(type(m)){
            case "constant" -> 0;
            case "uniform" -> 1;
            case "biased_to_bottom" -> 2;
            case "very_biased_to_bottom" -> 3;
            case "trapezoid" -> {
                int lo=i(m.get("min")),hi=i(m.get("max")),plateau=i(m.get("plateau"));
                yield plateau>=0&&plateau<=hi-lo?4:-1;
            }
            case "clamped" -> flatIntegerKind(m.get("source"))>=0?5:-1;
            default -> -1;
        };
    }
    // Native height opcode accepts anchor/constant, uniform, biased and
    // trapezoid providers, but weighted height lists remain generic.
    static boolean flatHeight(Object raw) {
        var m=SurfaceAssets.map(raw);
        if(anchorOrNull(m)!=null)return true;
        return switch(type(m)){
            case "constant","uniform","biased_to_bottom","very_biased_to_bottom" -> true;
            case "trapezoid" -> !m.containsKey("plateau")||i(m.get("plateau"))>=0;
            default -> false;
        };
    }

    static Height height(Object raw) { return height(raw,0); }

    private static Height height(Object raw,int depth) {
        depth(depth);
        var vars=SurfaceAssets.map(raw);
        var direct=anchorOrNull(vars);
        if(direct!=null) return (r,b)->direct.at(b);
        return switch(type(vars)) {
            case "constant" -> {
                var at=anchor(vars.get("value"));
                yield (r,b)->at.at(b);
            }
            case "uniform","biased_to_bottom","very_biased_to_bottom","trapezoid" -> {
                var from=anchor(vars.get("min_inclusive")); var to=anchor(vars.get("max_inclusive"));
                String name=type(vars);
                boolean biased=name.equals("biased_to_bottom")||name.equals("very_biased_to_bottom");
                int inner=biased&&vars.get("inner")!=null?i(vars.get("inner")):1;
                int flat=name.equals("trapezoid")&&vars.get("plateau")!=null?i(vars.get("plateau")):0;
                if(biased&&inner<1) throw invalid("biased height inner bound");
                yield (r,b)->{
                    int lo=from.at(b),hi=to.at(b);
                    if(lo>hi) return lo;
                    return switch(name) {
                        case "uniform" -> r.nextIntBetween(lo,hi);
                        case "trapezoid" -> flat>=hi-lo?r.nextIntBetween(lo,hi):heightTrapezoid(lo,hi,flat,r);
                        case "biased_to_bottom" -> hi-lo-inner+1<=0?lo:lo+r.nextInt(r.nextInt(hi-lo-inner+1)+inner);
                        default -> {
                            if(hi-lo-inner+1<=0) yield lo;
                            int upper=nextIn(r,lo+inner,hi), sample=nextIn(r,lo,upper-1);
                            yield nextIn(r,lo,sample-1+inner);
                        }
                    };
                };
            }
            case "weighted_list" -> {
                var entries=new ArrayList<Weighted<Height>>();
                long sum=0;
                for(var item:distribution(vars)) {
                    var entry=SurfaceAssets.map(item);
                    int weight=weight(entry);
                    entries.add(new Weighted<>(height(entry.get("data"),depth+1),weight));
                    sum+=weight;
                }
                int total=total(sum);
                yield (r,b)->pick(entries,total,r).draw(r,b);
            }
            default -> throw invalid("unknown height provider");
        };
    }

    private static Anchor anchor(Object input) {
        Anchor result=anchorOrNull(SurfaceAssets.map(input));
        if(result==null) throw invalid("invalid vertical anchor");
        return result;
    }

    private static Anchor anchorOrNull(Map<?,?> raw) {
        Anchor a=anchorPart(raw,"absolute"), b=anchorPart(raw,"above_bottom");
        Anchor t=anchorPart(raw,"below_top"), w=anchorPart(raw,"relative_to_sea_level");
        Anchor inner=xor(t,w), middle=xor(b,inner);
        return xor(a,middle);
    }

    private static Anchor anchorPart(Map<?,?> row,String key) {
        Object value=row.get(key);
        if(value instanceof Number||value instanceof Boolean) {
            int offset=i(value);
            if(offset>=-2032&&offset<=2031) return new Anchor(key,offset);
        }
        return null;
    }

    private static Anchor xor(Anchor a,Anchor b) { return a==null?b:b==null?a:null; }
    private static int intTrapezoid(int lo,int hi,int flat,WorldgenRandomBits r) {
        if(flat==0&&hi==-lo) return r.nextInt(hi+1)-r.nextInt(hi+1);
        int range=hi-lo;
        if(flat==range) return r.nextIntBetween(lo,hi);
        int start=(range-flat)/2, end=range-start;
        return lo+r.nextIntBetween(0,end)+r.nextIntBetween(0,start);
    }
    private static int heightTrapezoid(int lo,int hi,int flat,WorldgenRandomBits r) {
        int range=hi-lo,start=(range-flat)/2,end=range-start;
        return lo+r.nextIntBetween(0,end)+r.nextIntBetween(0,start);
    }
    private static int nextIn(WorldgenRandomBits r,int lo,int hi) { return lo>=hi?lo:r.nextIntBetween(lo,hi); }

    private static List<?> distribution(Map<?,?> row) {
        var list=ClimateRouter.list(row.get("distribution"));
        if(list.size()>LIST_CAP) throw invalid("provider list size");
        return list;
    }
    private static int weight(Map<?,?> row) {
        int n=i(row.get("weight"));
        if(n<0) throw invalid("negative weight");
        return n;
    }
    private static int total(long value) {
        if(value<=0||value>Integer.MAX_VALUE) throw invalid("invalid total weight");
        return (int)value;
    }
    private static <T> T pick(List<Weighted<T>> list,int total,WorldgenRandomBits r) {
        int choice=r.nextInt(total);
        for(var entry:list) { choice-=entry.weight; if(choice<0) return entry.value; }
        throw new IllegalStateException("provider weight selection escaped its range");
    }

    private static String type(Map<?,?> row) {
        String id=ClimateRouter.qualified(SurfaceAssets.text(row.get("type")));
        if(!id.startsWith("minecraft:")) throw invalid("unknown provider namespace");
        return id.substring(10);
    }
    private static void depth(int recursion) { if(recursion>DEPTH_CAP) throw invalid("provider nesting"); }
    private static void ordered(float lo,float hi) { if(hi<lo) throw invalid("provider bounds are reversed"); }
    private static void ordered(int lo,int hi) { if(hi<lo) throw invalid("provider bounds are reversed"); }
    private static IllegalArgumentException invalid(String reason) { return new IllegalArgumentException(reason); }
    static int intField(Map<?,?> fields,String key,int min,int max) {
        int value=i(fields.get(key));
        if(value<min||value>max)throw invalid(key+" outside ["+min+", "+max+"]");
        return value;
    }

    static float floatField(Map<?,?> fields,String key,float min,float max) {
        float value=f(fields.get(key));
        if(Float.compare(value,min)<0||Float.compare(value,max)>0)throw invalid(key+" outside ["+min+", "+max+"]");
        return value;
    }

    static float probability(Map<?,?> fields,String key) {
        float value=f(fields.get(key));
        if(value<0||value>1)throw invalid(key+" outside [0, 1]");
        return value;
    }

    static int i(Object v) {
        if(v instanceof Boolean b) return b?1:0;
        // JsonOps' integer codec uses Number.intValue(), including its low-bit
        // conversion for values outside the signed int range.
        if(v instanceof Number n) return n.intValue();
        throw invalid("provider requires an int");
    }
    static float f(Object v) {
        if(v instanceof Boolean b) return b?1:0;
        if(v instanceof Number n && Float.isFinite(n.floatValue())) return n.floatValue();
        throw invalid("provider requires a finite float");
    }
}
