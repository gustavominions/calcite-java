package calcite.world;

import calcite.world.FeatureRegion.Pos;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class FeatureProviders {
    enum GroundMatch { RANDOM, NONE, SOME, ALL }

    /** One caller-owned ground column. Never use a shared scratch on the
     * compiled provider (parallel generation may share that provider). */
    static final class GroundColumn {
        final int[] states=new int[32],picks=new int[32];
        final float[] fast=new float[32],slow=new float[32],shifted=new float[32];
        final boolean[] done=new boolean[32];
    }
    @FunctionalInterface interface Provider {
        int get(FeatureRegion world,WorldgenRandom random,Pos at);
        default GroundMatch groundMatch(int block) { return GroundMatch.RANDOM; }
        default boolean hasGroundColumn(){return false;}
        default boolean groundColumn(Pos at,int dy,int n,GroundColumn out){return false;}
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
    /** Native Providers.ids, scoped to the owning stock feature catalog.
     * Save the decoded relative depth so a cached reference cannot bypass
     * the same depth rejection that an uncached traversal would enforce. */
    private record Named(Provider provider,int depth){}
    private static final class ReadDepth {int max;}
    private static void enter(int pass,ReadDepth depth){
        if(pass>48)throw new IllegalArgumentException("state provider depth");
        if(depth!=null)depth.max=Math.max(depth.max,pass);
    }
    private final Map<String,Named> named;
    FeatureProviders(FeatureFacts facts,FeaturePredicates predicates){this(facts,predicates,false);}
    FeatureProviders(FeatureFacts facts,FeaturePredicates predicates,boolean stockNamed){
        this.facts=facts;this.predicates=predicates;named=stockNamed?new java.util.HashMap<>():null;
    }
    synchronized int namedCount(){return named==null?0:named.size();}
    synchronized boolean hasNamed(String id){return named!=null&&named.containsKey(ClimateRouter.qualified(id));}
    Provider read(Object raw){
        if(named==null)return read(raw,0,null);
        synchronized(this){return read(raw,0,null);}
    }

    private Provider read(Object raw,int pass,ReadDepth depth){
        enter(pass,depth);
        if(raw instanceof String value){
            if(named==null)return read(facts.definition("block_state_provider",value),pass+1,depth);
            String id=ClimateRouter.qualified(value);
            var known=named.get(id);
            if(known!=null){enter(pass+known.depth(),depth);return known.provider();}
            var relative=new ReadDepth();
            // Native inserts the holder only after successful construction;
            // failures and recursion never expose an incomplete provider.
            var provider=read(facts.definition("block_state_provider",id),pass+1,relative);
            enter(relative.max,depth);
            named.put(id,new Named(provider,relative.max-pass));
            return provider;
        }
        var m=SurfaceAssets.map(raw);
        if(m.containsKey("id")) {
            if(m.containsKey("type")) throw new IllegalArgumentException("ambiguous state provider");
            return fixed(m);
        }
        return switch(ClimateRouter.qualified(SurfaceAssets.text(m.get("type")))) {
            case "minecraft:simple" -> fixed(m.get("state"));
            case "minecraft:weighted" -> weighted(m);
            case "minecraft:rotated" -> {
                var child=read(m.get("state"),pass+1,depth);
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
                var child=read(m.get("source"),pass+1,depth);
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
                Provider fallback=m.containsKey("fallback")?read(m.get("fallback"),pass+1,depth):null;
                var steps=new ArrayList<Rule>();
                for(var each:ClimateRouter.list(m.get("rules"))) {
                    var row=SurfaceAssets.map(each);
                    steps.add(new Rule(predicates.read(row.get("if_true")),read(row.get("then"),pass+1,depth)));
                }
                var plan=List.copyOf(steps);
                yield (w,r,p)->{
                    for(var rule:plan) if(rule.ifTrue.at(w,p)) {
                        int state=rule.then.get(w,r,p);
                        if(state>=0) return state;
                    }
                    return fallback==null?-1:fallback.get(w,r,p);
                };
            }
            case "minecraft:copy_properties" -> {
                var child=read(m.get("source"),pass+1,depth);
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
            public boolean hasGroundColumn(){return true;}
            public boolean groundColumn(Pos at,int dy,int n,GroundColumn out){
                if(n<1||n>32)return false;
                java.util.Arrays.fill(out.states,0,n,state);return true;
            }
        };
    }

    @FunctionalInterface private interface ColumnDraw {
        boolean read(Pos at,int dy,int n,GroundColumn out);
    }
    private record NoiseGround(Provider sample,Set<Integer> blocks,ColumnDraw column) implements Provider {
        public int get(FeatureRegion w,WorldgenRandom r,Pos p) { return sample.get(w,r,p); }
        public GroundMatch groundMatch(int block) {
            return !blocks.contains(block)?GroundMatch.NONE:blocks.size()==1?GroundMatch.ALL:GroundMatch.SOME;
        }
        public boolean hasGroundColumn(){return true;}
        public boolean groundColumn(Pos at,int dy,int n,GroundColumn out){
            return n>=1&&n<=32&&column.read(at,dy,n,out);
        }
    }

    private static Provider noiseGround(Provider sample,int[] states,ColumnDraw column) {
        if(states.length==0)return sample;
        var blocks=new java.util.HashSet<Integer>();
        for(int state:states)blocks.add(FeatureFacts.blockId(state));
        return new NoiseGround(sample,Set.copyOf(blocks),column);
    }

    /** Native Providers.ground_col_noise for DualNoise. Preserve the f32
     * coordinates, one-local-variety bypass, group order and singleton lane. */
    private static boolean dualColumn(Pos at,int dy,int n,GroundColumn out,int[] states,int low,int high,
                                      FeatureNoiseColumn fast,float scale,FeatureNoiseColumn slowColumn,TerrainNoise slow,float slowScale){
        int x=at.x(),y=at.y(),z=at.z();
        slowColumn.read(x,y,dy,z,slowScale,true,n,out.slow);
        boolean anyMultiple=false;
        for(int i=0;i<n;i++){
            int local=varieties(out.slow[i],low,high);
            if(local<1)return false;
            out.picks[i]=local;
            if(local>1)anyMultiple=true;
        }
        if(!anyMultiple){
            for(int i=0;i<n;i++)out.states[i]=states[pick(states.length,out.slow[i])];
            return true;
        }
        fast.read(x,y,dy,z,scale,false,n,out.fast);
        boolean same=true;
        for(int i=0;i<n;i++){
            int local=out.picks[i],p=local==1?0:pick(local,out.fast[i]);
            out.picks[i]=p;
            if(i>0&&p!=out.picks[0])same=false;
        }
        if(same){
            int p=out.picks[0];float[] v=out.slow;
            if(p!=0){
                slowColumn.read(x+p*54545,y,dy,z+p*34234,slowScale,true,n,out.shifted);
                v=out.shifted;
            }
            for(int i=0;i<n;i++)out.states[i]=states[pick(states.length,v[i])];
            return true;
        }
        java.util.Arrays.fill(out.done,0,n,false);
        for(int i=0;i<n;i++){
            if(out.done[i])continue;
            int p=out.picks[i];
            if(p==0){
                for(int j=i;j<n;j++)if(!out.done[j]&&out.picks[j]==0){
                    out.states[j]=states[pick(states.length,out.slow[j])];out.done[j]=true;
                }
                continue;
            }
            int count=0;
            for(int j=i;j<n;j++)if(!out.done[j]&&out.picks[j]==p)count++;
            if(count>=2){
                slowColumn.read(x+p*54545,y,dy,z+p*34234,slowScale,true,n,out.shifted);
                for(int j=i;j<n;j++)if(!out.done[j]&&out.picks[j]==p){
                    out.states[j]=states[pick(states.length,out.shifted[j])];out.done[j]=true;
                }
            }else{
                float value=sampleSlow(slow,slowScale,at.move(p*54545,i*dy,p*34234));
                out.states[i]=states[pick(states.length,value)];out.done[i]=true;
            }
        }
        return true;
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
        int total=(int)sum;var choices=List.copyOf(options);
        return (w,r,p)->{
            int choice=r.nextInt(total);
            for(var option:choices) if((choice-=option.weight)<0) return option.state;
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
        var fastColumn=new FeatureNoiseColumn(noise);
        if(type.equals("minecraft:noise"))return noiseGround((w,r,p)->states[pick(states.length,sample(noise,scale,p))],states,
                (at,dy,n,out)->{
                    fastColumn.read(at.x(),at.y(),dy,at.z(),scale,false,n,out.fast);
                    for(int i=0;i<n;i++)out.states[i]=states[pick(states.length,out.fast[i])];
                    return true;
                });
        var variety=Variety.read(m.get("variety"));
        int low=variety.min,high=variety.max;
        float slowScale=(float)SurfaceAssets.number(m.get("slow_scale"));
        TerrainNoise slow=normal(m.get("slow_noise"),seed);
        var slowColumn=new FeatureNoiseColumn(slow);
        Provider sample=(w,r,p)->{
            float v=sampleSlow(slow,slowScale,p);
            int variants=varieties(v,low,high);
            if(variants<1) throw new IndexOutOfBoundsException("Index 0 out of bounds for length 0");
            // The native DualNoise provider never evaluates the fast noise for
            // a single local variety, and reuses the original slow sample for
            // variety zero. Neither branch draws from the placement RNG.
            if(variants==1)return states[pick(states.length,v)];
            int idx=pick(variants,sample(noise,scale,p));
            float n=idx==0?v:sampleSlow(slow,slowScale,p.move(idx*54545,0,idx*34234));
            return states[pick(states.length,n)];
        };
        return noiseGround(sample,states,(at,dy,n,out)->dualColumn(at,dy,n,out,states,low,high,fastColumn,scale,slowColumn,slow,slowScale));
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

    static TerrainNoise normal(Object spec,long seed) {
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
    private static int varieties(float v,int low,int high){return (int)(low+Math.clamp(((double)v+1d)/2d,0d,1d)*(high+1-low));}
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
