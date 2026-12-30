package calcite.world;

import calcite.world.FeatureRegion.Pos;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class FeatureProviders {
    enum GroundMatch { RANDOM, NONE, SOME, ALL }

    @FunctionalInterface interface Provider {
        int get(FeatureRegion world,WorldgenRandom random,Pos at);
        default GroundMatch groundMatch(int block) { return GroundMatch.RANDOM; }
        default int state(FeatureRegion world,WorldgenRandom random,Pos at) {
            int value=get(world,random,at);
            return value<0?world.state(at):value;
        }
    }
    private record Choice(int state,int weight) {}
    private record Rule(FeaturePredicates.Test ifTrue,Provider then) {}
    private static final VanillaWorldRegistries REGISTRY=VanillaWorldRegistries.v26_4_1();
    private final FeatureFacts facts;
    private final FeaturePredicates predicates;
    FeatureProviders(FeatureFacts facts,FeaturePredicates predicates) { this.facts=facts; this.predicates=predicates; }

    Provider read(Object raw) { return read(raw,0); }
    private Provider read(Object raw,int pass) {
        if(pass>48) throw new IllegalArgumentException("state provider depth");
        if(raw instanceof String named) return read(facts.definition("block_state_provider",named),pass+1);
        var m=SurfaceAssets.map(raw);
        if(m.containsKey("id")) {
            if(m.containsKey("type")) throw new IllegalArgumentException("ambiguous state provider");
            return fixed(m);
        }
        return switch(ClimateRouter.qualified(SurfaceAssets.text(m.get("type")))) {
            case "minecraft:simple" -> fixed(m.get("state"));
            case "minecraft:weighted" -> weighted(m);
            case "minecraft:rotated" -> {
                var child=read(m.get("state"),pass+1);
                int forced=m.containsKey("direction")?FeaturePredicates.direction(SurfaceAssets.text(m.get("direction"))):-1;
                yield (w,r,p)->{
                    int d=forced<0?r.nextInt(6):forced;
                    int state=child.state(w,r,p);
                    state=exact(state,"axis",3,d<2?"y":d<4?"z":"x");
                    state=exact(state,"facing",6,FeaturePredicates.direction(d));
                    return d>=2?exact(state,"facing",4,FeaturePredicates.direction(d)):state;
                };
            }
            case "minecraft:randomized_int" -> {
                var child=read(m.get("source"),pass+1);
                String name=SurfaceAssets.text(m.get("property"));
                var values=CarverProviders.integer(m.get("values"),Integer.MIN_VALUE,Integer.MAX_VALUE);
                yield (w,r,p)->{
                    int base=child.state(w,r,p);
                    var field=property(base,name);
                    if(field==null||field.firstInteger()==null) return base;
                    long first=field.firstInteger(),least=(long)values.min()-first,greatest=(long)values.max()-first;
                    // Vanilla checks for index -1, not for every negative index.
                    if(least<=greatest&&(greatest>=field.options().length||least<=-1&&greatest>=-1))return base;
                    int value=values.sample().draw(r);
                    int state=FeatureFacts.property(base,name,Integer.toString(value));
                    if(state<0) throw new IllegalArgumentException("Cannot set property "+name+" to "+value+
                            " on "+FeatureFacts.block(base)+", it is not an allowed value");
                    return state;
                };
            }
            case "minecraft:rule_based" -> {
                Provider fallback=m.containsKey("fallback")?read(m.get("fallback"),pass+1):null;
                var steps=new ArrayList<Rule>();
                for(var each:ClimateRouter.list(m.get("rules"))) {
                    var row=SurfaceAssets.map(each);
                    steps.add(new Rule(predicates.read(row.get("if_true")),read(row.get("then"),pass+1)));
                }
                yield (w,r,p)->{
                    for(var rule:steps) if(rule.ifTrue.at(w,p)) {
                        int state=rule.then.get(w,r,p);
                        if(state>=0) return state;
                    }
                    return fallback==null?-1:fallback.get(w,r,p);
                };
            }
            case "minecraft:copy_properties" -> {
                var child=read(m.get("source"),pass+1);
                yield (w,r,p)->copySharedProperties(child.state(w,r,p),w.state(p));
            }
            case "minecraft:random_block" -> {
                int[] states=facts.resolve("block",m.get("blocks")).stream().mapToInt(SurfaceAssets::state).toArray();
                yield (w,r,p)->states.length==0?-1:states[r.nextInt(states.length)];
            }
            case "minecraft:noise","minecraft:noise_threshold","minecraft:dual_noise" -> noise(m);
            default -> throw new UnsupportedOperationException("unknown feature state-provider type: "+m.get("type"));
        };
    }

    private static Provider fixed(Object raw) {
        int state=SurfaceAssets.state(raw);
        int block=FeatureFacts.blockId(state);
        return new Provider() {
            public int get(FeatureRegion w,WorldgenRandom r,Pos p) { return state; }
            public GroundMatch groundMatch(int other) { return block==other?GroundMatch.ALL:GroundMatch.NONE; }
        };
    }

    private record NoiseGround(Provider sample,Set<Integer> blocks) implements Provider {
        public int get(FeatureRegion w,WorldgenRandom r,Pos p) { return sample.get(w,r,p); }
        public GroundMatch groundMatch(int block) {
            return !blocks.contains(block)?GroundMatch.NONE:blocks.size()==1?GroundMatch.ALL:GroundMatch.SOME;
        }
    }

    private static Provider noiseGround(Provider sample,int[] states) {
        if(states.length==0)return sample;
        var blocks=new java.util.HashSet<Integer>();
        for(int state:states)blocks.add(FeatureFacts.blockId(state));
        return new NoiseGround(sample,Set.copyOf(blocks));
    }

    private static Provider weighted(Map<?,?> text) {
        var options=new ArrayList<Choice>();
        long sum=0;
        for(var v:ClimateRouter.list(text.get("entries"))) {
            var m=SurfaceAssets.map(v);
            int weight=SurfaceAssets.i(m.get("weight"));
            if(weight<0) throw new IllegalArgumentException("negative provider weight");
            options.add(new Choice(SurfaceAssets.state(m.get("data")),weight));
            sum+=weight;
        }
        if(sum<=0||sum>Integer.MAX_VALUE) throw new IllegalArgumentException("invalid provider weight sum");
        int total=(int)sum;
        return (w,r,p)->{
            int choice=r.nextInt(total);
            for(var option:options) if((choice-=option.weight)<0) return option.state;
            throw new IllegalStateException("weighted feature provider escaped its list");
        };
    }

    private static Provider noise(Map<?,?> m) {
        String type=ClimateRouter.qualified(SurfaceAssets.text(m.get("type")));
        long seed=((Number)m.get("seed")).longValue();
        TerrainNoise noise=normal(m.get("noise"),seed);
        float scale=(float)SurfaceAssets.number(m.get("scale"));
        if(!(scale>0f)) throw new IllegalArgumentException("feature noise scale");
        if(type.equals("minecraft:noise_threshold")) {
            float threshold=(float)SurfaceAssets.number(m.get("threshold")),chance=(float)SurfaceAssets.number(m.get("high_chance"));
            int[] low=states(m.get("low_states")),high=states(m.get("high_states"));
            int fallback=SurfaceAssets.state(m.get("default_state"));
            return (w,r,p)->sample(noise,scale,p)<threshold?low[r.nextInt(low.length)]
                    :r.nextFloat()<chance?high[r.nextInt(high.length)]:fallback;
        }
        int[] states=states(m.get("states"));
        if(type.equals("minecraft:noise")) return noiseGround((w,r,p)->states[pick(states.length,sample(noise,scale,p))],states);
        var variety=Variety.read(m.get("variety"));
        int low=variety.min,high=variety.max;
        float slowScale=(float)SurfaceAssets.number(m.get("slow_scale"));
        TerrainNoise slow=normal(m.get("slow_noise"),seed);
        Provider sample=(w,r,p)->{
            float v=sampleSlow(slow,slowScale,p);
            int variants=(int)(low+Math.clamp(((double)v+1d)/2d,0d,1d)*(high+1-low));
            if(variants<1) throw new IndexOutOfBoundsException("Index 0 out of bounds for length 0");
            // The native DualNoise provider never evaluates the fast noise for
            // a single local variety, and reuses the original slow sample for
            // variety zero. Neither branch draws from the placement RNG.
            if(variants==1)return states[pick(states.length,v)];
            int idx=pick(variants,sample(noise,scale,p));
            float n=idx==0?v:sampleSlow(slow,slowScale,p.move(idx*54545,0,idx*34234));
            return states[pick(states.length,n)];
        };
        return noiseGround(sample,states);
    }

    private record Variety(int min,int max) {
        static Variety read(Object value) {
            int min,max;
            if(value instanceof Map<?,?> map) {
                min=CarverProviders.i(map.get("min_inclusive"));
                max=CarverProviders.i(map.get("max_inclusive"));
            } else if(value instanceof List<?> range) {
                if(range.size()!=2)throw new IllegalArgumentException("noise variety needs two endpoints");
                min=CarverProviders.i(range.getFirst());
                max=CarverProviders.i(range.getLast());
            } else min=max=CarverProviders.i(value);
            if(min<1||max>64||min>max)throw new IllegalArgumentException("noise variety outside [1, 64] or reversed");
            return new Variety(min,max);
        }
    }

    private static TerrainNoise normal(Object spec,long seed) {
        var m=SurfaceAssets.map(spec); Object n=m.get("normalize");
        var normalize=Boolean.FALSE.equals(n)?TerrainNoise.Normalization.DISABLED
                :"legacy".equals(n)?TerrainNoise.Normalization.LEGACY:TerrainNoise.Normalization.ENABLED;
        double amp=m.containsKey("base_amplitude")?SurfaceAssets.number(m.get("base_amplitude")):1d;
        int base=SurfaceAssets.i(m.get("base_octave")),count=m.containsKey("octave_count")?SurfaceAssets.i(m.get("octave_count")):1;
        List<Double> modifiers=m.containsKey("amplitude_modifiers")?ClimateRouter.list(m.get("amplitude_modifiers")).stream().map(SurfaceAssets::number).toList():List.of();
        return TerrainNoise.normal(TerrainNoise.RandomKind.LEGACY,seed,new TerrainNoise.NormalParameters(amp,base,count,normalize,modifiers),false);
    }

    private static float sample(TerrainNoise noise,float scale,Pos p) { return noise.sample(p.x()*(double)scale,p.y()*(double)scale,p.z()*(double)scale); }
    private static float sampleSlow(TerrainNoise noise,float scale,Pos p) { return noise.sample(p.x()*scale,p.y()*scale,p.z()*scale); }
    private static int pick(int count,float noise) { return (int)(Math.clamp((1f+noise)/2f,0f,.9999f)*count); }
    private static int[] states(Object raw) {
        var list=ClimateRouter.list(raw);
        if(list.isEmpty())throw new IllegalArgumentException("empty noise state palette");
        return list.stream().mapToInt(SurfaceAssets::state).toArray();
    }
    private static int copySharedProperties(int target,int source) {
        var to=REGISTRY.blockAt(target);
        var from=REGISTRY.blockAt(source);
        int[] mine=to.indices(target-to.first()),theirs=from.indices(source-from.first());
        int offset=0;
        for(int i=0;i<mine.length;i++) {
            var field=to.props()[i];
            for(int j=0;j<theirs.length;j++)if(field==from.props()[j]) {
                mine[i]=theirs[j];
                break;
            }
            offset=offset*field.options().length+mine[i];
        }
        return to.first()+offset;
    }
    private static VanillaWorldRegistries.Property property(int state,String name) {
        for(var prop:REGISTRY.blockAt(state).props()) if(prop.name().equals(name)) return prop;
        return null;
    }
    private static int exact(int state,String name,int count,String value) {
        var property=property(state,name);
        int result=property!=null&&property.options().length==count?FeatureFacts.property(state,name,value):-1;
        return result<0?state:result;
    }
}
