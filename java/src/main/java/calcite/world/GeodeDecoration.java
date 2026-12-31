package calcite.world;

import calcite.world.FeatureRegion.Pos;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Noise shells, cracks, and oriented crystal buds for a detached geode. */
final class GeodeDecoration {
    private static final ChunkProperties PROPERTIES=ChunkProperties.vanilla26_4_1();
    private static final int WATER=FeatureFacts.blockId(SurfaceAssets.state("minecraft:water"));
    private final FeatureProviders.Provider filling,inner,alternate,middle,outer;
    private final int[] crystals;
    private final Set<String> protectedBlocks,invalid;
    private final double innerAir,innerLayer,middleLayer,outerLayer,crackChance,crackSize,chance,alternateChance,noiseAmount;
    private final boolean requireAlternate;
    private final CarverProviders.IntegerRange wall,distribution,offset;
    private final int crackOffset,min,max,invalidLimit;
    private final FeatureFacts stockFacts;

    GeodeDecoration(Map<?,?> raw,FeatureProviders providers,FeatureFacts facts) {
        stockFacts=raw==facts.findDefinition("feature","minecraft:amethyst_geode")?facts:null;
        var blocks=SurfaceAssets.map(raw.get("blocks"));
        var layers=SurfaceAssets.map(raw.get("layers"));
        var crack=SurfaceAssets.map(raw.get("crack"));
        filling=providers.read(blocks.get("filling_provider")); inner=providers.read(blocks.get("inner_layer_provider"));
        alternate=providers.read(blocks.get("alternate_inner_layer_provider"));
        middle=providers.read(blocks.get("middle_layer_provider")); outer=providers.read(blocks.get("outer_layer_provider"));
        crystals=ClimateRouter.list(blocks.get("inner_placements")).stream().mapToInt(SurfaceAssets::state).toArray();
        if(crystals.length==0) throw new IllegalArgumentException("List must have contents");
        protectedBlocks=Set.copyOf(facts.resolve("block",blocks.get("cannot_replace")));
        invalid=Set.copyOf(facts.resolve("block",blocks.get("invalid_blocks")));
        innerAir=number(layers,"filling",.01,50,1.7);
        innerLayer=number(layers,"inner_layer",.01,50,2.2);
        middleLayer=number(layers,"middle_layer",.01,50,3.2);
        outerLayer=number(layers,"outer_layer",.01,50,4.2);
        crackChance=number(crack,"generate_crack_chance",0,1,1);
        crackSize=number(crack,"base_crack_size",0,5,2);
        crackOffset=(int)number(crack,"crack_point_offset",0,10,2);
        chance=number(raw,"use_potential_placements_chance",0,1,.35);
        alternateChance=number(raw,"use_alternate_layer0_chance",0,1,0);
        requireAlternate=!raw.containsKey("placements_require_layer0_alternate")||SurfaceAssets.bool(raw.get("placements_require_layer0_alternate"));
        wall=provider(raw,"outer_wall_distance",1,20,4,5);
        distribution=provider(raw,"distribution_points",1,20,3,4);
        offset=provider(raw,"point_offset",0,10,1,2);
        min=raw.containsKey("min_gen_offset")?SurfaceAssets.i(raw.get("min_gen_offset")):-16;
        max=raw.containsKey("max_gen_offset")?SurfaceAssets.i(raw.get("max_gen_offset")):16;
        if(min< -64||min>64||max< -64||max>64||(long)(max-min+1)*(max-min+1)*(max-min+1)>1_000_000)
            throw new UnsupportedOperationException("geode grid exceeds detached region budget");
        noiseAmount=number(raw,"noise_multiplier",0,1,.05);
        invalidLimit=SurfaceAssets.i(raw.get("invalid_blocks_threshold"));
    }

    boolean place(FeatureRegion world,WorldgenRandom random,Pos p) {
        int count=distribution.sample().draw(random);
        var noise=TerrainNoise.normal(new WorldgenRandom.Legacy(world.seed()),
                   new TerrainNoise.NormalParameters(1,-4,1,TerrainNoise.Normalization.LEGACY,List.of(1.0)),false);
        double adjustment=(double)count/wall.max(),fillThreshold=inverse(innerAir),innerThreshold=inverse(innerLayer+adjustment),
                middleThreshold=inverse(middleLayer+adjustment),outerThreshold=inverse(outerLayer+adjustment);
        double crackThreshold=inverse(crackSize+random.nextDouble()/2.0+(count>3?adjustment:0.0));
        boolean cracked=(double)random.nextFloat()<crackChance;
        var points=new ArrayList<Pos>(count); var rest=new ArrayList<Integer>(count);
        int failures=0;
        for(int i=0;i<count;i++) {
            Pos at=p.move(wall.sample().draw(random),wall.sample().draw(random),wall.sample().draw(random));
            int state=world.state(at);
            if((PROPERTIES.air(state)||invalid.contains(FeatureFacts.block(state)))&&++failures>invalidLimit) return false;
            points.add(at);
            rest.add(offset.sample().draw(random));
        }
        List<Pos> crackPoints=List.of();
        if(cracked) {
            int which=random.nextInt(4),span=count*2+1;
            int dx=which==0||which==2?span:0,dz=which==1||which==2?span:0;
            crackPoints=List.of(p.move(dx,7,dz),p.move(dx,5,dz),p.move(dx,1,dz));
        }
        var box=shellBounds(p,min,max,points,rest,noise.range(),noiseAmount,outerThreshold);
        var budding=new ArrayList<Pos>();
        int side=max-min+1,total=side*side*side;
        GeodeVolume.Plan plan=volumeOwner(world,p,side,total)?
                GeodeVolume.plan(p,min,max,box,points,rest,noise,noiseAmount,outerThreshold,middleThreshold,innerThreshold,fillThreshold):null;
        if(plan!=null){
            var bounds=plan.bounds();var active=plan.active();
            int nx=bounds.x1-bounds.x0+1,ny=bounds.y1-bounds.y0+1;
            int cursor=0;
            for(int i=0;i<active.ranks().length;i++){
                int rank=active.ranks()[i],x=bounds.x0+rank%nx,y=bounds.y0+rank/nx%ny,z=bounds.z0+rank/nx/ny;
                int fullRank=((z-min)*side+y-min)*side+x-min;
                // Keep every original expansion fence, including skipped cells.
                while(cursor<=fullRank){world.placementStep();cursor++;}
                applyLayer(world,random,p.move(x,y,z),active.kinds()[i],active.offsets()[i],crackPoints,cracked,crackThreshold,budding);
            }
            while(cursor<total){world.placementStep();cursor++;}
        }else{
            for(int z=min;z<=max;z++) for(int y=min;y<=max;y++) for(int x=min;x<=max;x++) {
                world.placementStep();
                if(box!=null&&!box.contains(x,y,z))continue;
                var at=p.move(x,y,z);
                double noisy=(double)noise.sample(at.x(),at.y(),at.z())*noiseAmount,shell=0;
                for(int i=0;i<points.size();i++) shell+=inverse(distance2(at,points.get(i),rest.get(i)))+noisy;
                if(shell<outerThreshold) continue;
                int kind=shell>=fillThreshold?1:shell>=innerThreshold?3:shell>=middleThreshold?4:5;
                applyLayer(world,random,at,kind,noisy,crackPoints,cracked,crackThreshold,budding);
            }
        }
        for(var site:budding) {
            int bud=crystals[random.nextInt(crystals.length)];
            for(int d=0;d<NetherDecoration.SIDES.length;d++) {
                int facing=FeatureFacts.property(bud,"facing",FeaturePredicates.direction(d));
                if(facing>=0) bud=facing;
                var at=NetherDecoration.moved(site,NetherDecoration.SIDES[d]); int state=world.state(at);
                int wet=FeatureFacts.property(bud,"waterlogged",world.facts().fluidSource(state)?"true":"false");
                if(wet>=0) bud=wet;
                if(PROPERTIES.air(state)||(FeatureFacts.blockId(state)==WATER&&world.facts().fluidAmount(state)==8)) {
                    safe(world,at,bud);
                    break;
                }
            }
        }
        return true;
    }

    boolean volumeOwner(FeatureRegion world,Pos p,int side,int total){
        // Only the verified named stock definition and detached held bodies.
        // Leave unusual coordinates and a potentially exhausted budget on the
        // old point owner, where partial mutations/failures keep their order.
        return stockFacts!=null&&world.facts()==stockFacts&&world.stockDetachedFeatureBodies()
                &&world.level().height()<=1024&&side>0&&side<=64&&world.canFitPlacementSteps(total)
                &&Math.abs((long)p.x())<=30_000_000&&Math.abs((long)p.z())<=30_000_000
                &&Math.abs((long)p.y())<=1024;
    }

    private void applyLayer(FeatureRegion world,WorldgenRandom random,Pos at,int kind,double noisy,List<Pos> crackPoints,
                            boolean cracked,double crackThreshold,List<Pos> budding){
        if(kind==1){
            safe(world,at,filling.get(world,random,at));
            return;
        }
        double gap=0;
        for(var site:crackPoints)gap+=inverse(distance2(at,site,crackOffset))+noisy;
        if(cracked&&gap>=crackThreshold){
            safe(world,at,FeatureRegion.AIR);
            for(var dir:NetherDecoration.SIDES){
                var near=NetherDecoration.moved(at,dir);int fluid=world.facts().fluid(world.state(near));
                if(fluid!=0)world.schedule(true,fluid,near,0);
            }
        }else if(kind==3){
            boolean choose=(double)random.nextFloat()<alternateChance;
            safe(world,at,(choose?alternate:inner).get(world,random,at));
            if((!requireAlternate||choose)&&(double)random.nextFloat()<chance)budding.add(at);
        }else if(kind==4)safe(world,at,middle.get(world,random,at));
        else safe(world,at,outer.get(world,random,at));
    }

    record Bounds(int x0,int y0,int z0,int x1,int y1,int z1) {
        boolean contains(int x,int y,int z) {
            return x>=x0&&x<=x1&&y>=y0&&y<=y1&&z>=z0&&z<=z1;
        }
    }

    // Outside this box even the largest possible noise leaves the shell below the outer layer.
    static Bounds shellBounds(Pos origin,int lo,int hi,List<Pos> points,List<Integer> offsets,
                              TerrainNoise.Range range,double multiplier,double outer) {
        int n=points.size();
        if(n==0||n>16||hi-lo+1>64||hi<lo)return null;
        double magnitude=Math.max(Math.abs(range.min()),Math.abs(range.max()))*Math.abs(multiplier)*1.0001+1e-6;
        double gap=outer-n*magnitude;
        if(!Double.isFinite(magnitude)||!(gap>1e-9))return null;
        double ratio=n/gap,coarse=ratio*ratio;
        if(!Double.isFinite(coarse))return null;
        int x0=hi+1,y0=hi+1,z0=hi+1,x1=lo-1,y1=lo-1,z1=lo-1;
        for(int i=0;i<n;i++) {
            double effective=coarse-Math.max(0,offsets.get(i));
            if(effective<0)continue;
            int radius=(int)Math.min(100000,Math.sqrt(effective))+1;
            var pt=points.get(i);
            int x=pt.x()-origin.x(),y=pt.y()-origin.y(),z=pt.z()-origin.z();
            x0=Math.min(x0,x-radius);x1=Math.max(x1,x+radius);
            y0=Math.min(y0,y-radius);y1=Math.max(y1,y+radius);
            z0=Math.min(z0,z-radius);z1=Math.max(z1,z+radius);
        }
        var box=new Bounds(Math.max(lo,x0),Math.max(lo,y0),Math.max(lo,z0),
                Math.min(hi,x1),Math.min(hi,y1),Math.min(hi,z1));
        if(box.x0>box.x1||box.y0>box.y1||box.z0>box.z1)return box;
        if((long)(box.x1-box.x0+1)*(box.y1-box.y0+1)*(box.z1-box.z0+1)>98304)return null;
        return box.x0==lo&&box.x1==hi&&box.y0==lo&&box.y1==hi&&box.z0==lo&&box.z1==hi?null:box;
    }

    private void safe(FeatureRegion world,Pos at,int state) {
        if(!protectedBlocks.contains(FeatureFacts.block(world.state(at)))) world.set(at,state,2);
    }
    private static double inverse(double x) { return 1/Math.sqrt(x); }
    private static double distance2(Pos a,Pos b,int offset) {
        double x=a.x()-b.x(),y=a.y()-b.y(),z=a.z()-b.z();
        return x*x+(y*y+z*z+offset);
    }
    private static double number(Map<?,?> m,String key,double min,double max,double fallback) {
        double result=m.containsKey(key)?SurfaceAssets.number(m.get(key)):fallback;
        if(!(result>=min&&result<=max)) throw new IllegalArgumentException(key+" outside geode codec range");
        return result;
    }
    private static CarverProviders.IntegerRange provider(Map<?,?> m,String key,int min,int max,int lo,int hi) {
        Object value=m.containsKey(key)?m.get(key):Map.of("type","minecraft:uniform","min_inclusive",(long)lo,"max_inclusive",(long)hi);
        return CarverProviders.integer(value,min,max);
    }
}
