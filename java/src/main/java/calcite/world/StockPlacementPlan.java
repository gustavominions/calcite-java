package calcite.world;

import calcite.world.FeatureRegion.Pos;
import calcite.world.PlacedBlockFeature.Builder;
import calcite.world.PlacedBlockFeature.Modifier;
import calcite.world.PlacedBlockFeature.Yield;
import java.util.List;

/** Native FlatPlacement/place_step opcodes with Java's existing validated
 * integer/height/predicate owners. Current XYZ stays in locals; repeat
 * continuations are compact caller-owned frames, never a shared stack. */
final class StockPlacementPlan {
    static final int SQUARE=1,BIOME=2,FILTER=3,RARITY=4,CHANCE=5,HEIGHTMAP=6,HEIGHT=7,
            OFFSET_CONSTANT=8,OFFSET_RANDOM=9,RELATIVE=10,WATER=11,COUNT=12,SCAN=13,NOISE_COUNT=14,NOISE_THRESHOLD=15;
    static final TerrainNoise INFO=TerrainNoise.simplex(TerrainNoise.RandomKind.LEGACY,2345,true);
    private record Encoded(int code,Object args,Modifier fallback) implements Modifier {
        public void apply(FeatureRegion w,WorldgenRandom r,Pos p,Yield next){fallback.apply(w,r,p,next);}
    }
    record Deltas(int x,int y,int z){}
    record Offset(CarverProviders.IntDraw x,CarverProviders.IntDraw y,CarverProviders.IntDraw z){}
    record Relative(WorldChunk.Heightmap kind,int min,int max){}
    record Scan(int direction,int max,FeaturePredicates.Test target,FeaturePredicates.Test allowed){}
    record NoiseCount(int ratio,double factor,double offset){}
    record NoiseThreshold(double level,int below,int above){}

    static Modifier op(int code,Object args,Modifier scalar){
        return code==0?scalar:new Encoded(code,args,scalar);
    }
    static Modifier scalar(Modifier modifier){return modifier instanceof Encoded step?step.fallback:modifier;}
    private static int code(Modifier modifier){return modifier instanceof Encoded step?step.code:0;}
    // Flat immutable opcode/payload columns mirror the native descriptor.
    // Only generic positions need a callback. Keep the first-level dispatch
    // independent of the scalar modifier object's run-time class.
    private final byte[] ops;
    private final Object[] args;
    private final Modifier[] fallback;
    private final int repeatSlots;
    private final CarverProviders.Bounds bounds;

    private StockPlacementPlan(List<Modifier> steps,CarverProviders.Bounds bounds){
        ops=new byte[steps.size()];args=new Object[steps.size()];fallback=new Modifier[steps.size()];
        int repeats=0;
        for(int i=0;i<ops.length;i++){
            var modifier=steps.get(i);
            if(modifier instanceof Encoded encoded){
                ops[i]=(byte)encoded.code;args[i]=encoded.args;
                if(encoded.code==COUNT||encoded.code==NOISE_COUNT||encoded.code==NOISE_THRESHOLD)repeats++;
            }else fallback[i]=modifier;
        }
        repeatSlots=repeats*5;this.bounds=bounds;
    }
    static StockPlacementPlan compile(List<Modifier> steps,CarverProviders.Bounds bounds){
        for(var step:steps)if(code(step)!=0)return new StockPlacementPlan(steps,bounds);
        return null;
    }
    byte[] opcodes(){return ops.clone();}

    // Native compile_pred_rec supports exactly these predicate shapes.
    // The existing predicate owner still executes them, with no unchecked
    // pointers, palette assumptions, or change to read/write authority.
    static boolean flatPredicate(Object raw){
        if(raw==null)return true;
        var m=SurfaceAssets.map(raw);
        return switch(ClimateRouter.qualified(SurfaceAssets.text(m.get("type")))){
            case "minecraft:true","minecraft:unobstructed","minecraft:matching_blocks","minecraft:matching_block_tag",
                    "minecraft:matching_fluids","minecraft:replaceable","minecraft:solid","minecraft:inside_world_bounds",
                    "minecraft:height_range","minecraft:below_heightmap" -> true;
            case "minecraft:not" -> flatPredicate(m.get("predicate"));
            case "minecraft:all_of","minecraft:any_of" -> {
                boolean all=true;for(var item:ClimateRouter.list(m.get("predicates")))if(!flatPredicate(item)){all=false;break;}
                yield all;
            }
            case "minecraft:volume_match" -> flatPredicate(m.get("match"));
            default -> false;
        };
    }

    boolean place(FeatureRegion w,WorldgenRandom random,Pos origin,Builder builder){
        return walk(w,random,builder,origin.x(),origin.y(),origin.z(),0);
    }
    private boolean walk(FeatureRegion w,WorldgenRandom r,Builder builder,int x,int y,int z,int index){
        // One repeat frame per preceding count modifier, not one per output.
        // The reader limits the chain to 64; placementStep still decrements
        // the existing region budget for EVERY visited modifier and leaf.
        int[] pending=null;int top=0;boolean placed=false;
        Pos position=null;
        while(true){
            branch: while(index<ops.length){
                w.placementStep();
                int op=ops[index];Object arg=args[index];
                if(op==0){
                    // Native pauses the flat interpreter for one generic
                    // modifier. Resume the rest for each output in order.
                    final int resume=index+1;
                    boolean[] child={false};
                    fallback[index].apply(w,r,position==null?new Pos(x,y,z):position,p->{
                        if(walk(w,r,builder,p.x(),p.y(),p.z(),resume))child[0]=true;
                    });
                    placed|=child[0];break;
                }
                int repeat=1;
                switch(op){
                    case SQUARE -> {
                        x+=r.nextInt(16);z+=r.nextInt(16);position=null;
                        // Native place_step fuses an in-square with the
                        // following heightmap; count both Java budget steps.
                        if(index+1<ops.length&&ops[index+1]==HEIGHTMAP){
                            index++;w.placementStep();
                            int h=w.height((WorldChunk.Heightmap)args[index],x,z);
                            if(h<=w.level().minY())break branch;
                            y=h;
                        }
                    }
                    case BIOME -> {
                        if(position==null)position=new Pos(x,y,z);
                        if(!w.allowsBiome(position))break branch;
                    }
                    case FILTER -> {
                        if(position==null)position=new Pos(x,y,z);
                        if(!((FeaturePredicates.Test)arg).at(w,position))break branch;
                    }
                    case RARITY,CHANCE -> {if(!(r.nextFloat()<(Float)arg))break branch;}
                    case HEIGHTMAP -> {
                        int h=w.height((WorldChunk.Heightmap)arg,x,z);
                        if(h<=w.level().minY())break branch;
                        y=h;position=null;
                    }
                    case HEIGHT -> {y=((CarverProviders.Height)arg).draw(r,bounds);position=null;}
                    case OFFSET_CONSTANT -> {var d=(Deltas)arg;x+=d.x;y+=d.y;z+=d.z;position=null;}
                    case OFFSET_RANDOM -> {
                        var d=(Offset)arg;
                        x+=d.x.draw(r);y+=d.y.draw(r);z+=d.z.draw(r);position=null;
                    }
                    case RELATIVE -> {
                        var rel=(Relative)arg;long h=w.height(rel.kind,x,z);
                        if(y<h+rel.min||y>h+rel.max)break branch;
                    }
                    case WATER -> {
                        int floor=w.height(WorldChunk.Heightmap.OCEAN_FLOOR,x,z);
                        int surface=w.height(WorldChunk.Heightmap.WORLD_SURFACE,x,z);
                        if(surface-floor>(Integer)arg)break branch;
                    }
                    case COUNT -> repeat=((CarverProviders.IntDraw)arg).draw(r);
                    case SCAN -> {
                        var scan=(Scan)arg;
                        var at=FeaturePredicates.scan(w,position==null?new Pos(x,y,z):position,scan.direction,scan.max,scan.target,scan.allowed);
                        if(at==null)break branch;
                        x=at.x();y=at.y();z=at.z();position=at;
                    }
                    case NOISE_COUNT -> {
                        var n=(NoiseCount)arg;
                        repeat=(int)Math.ceil(((double)INFO.sample(x/n.factor,z/n.factor)+n.offset)*n.ratio);
                    }
                    case NOISE_THRESHOLD -> {
                        var n=(NoiseThreshold)arg;
                        repeat=(double)INFO.sample(x/200d,z/200d)<n.level?n.below:n.above;
                    }
                    default -> throw new AssertionError("bad prepared placement opcode");
                }
                if(repeat<=0)break;
                index++;
                if(repeat>1){
                    if(pending==null)pending=new int[repeatSlots];
                    pending[top++]=x;pending[top++]=y;pending[top++]=z;
                    pending[top++]=index;pending[top++]=repeat-1;
                }
            }
            if(index==ops.length){
                w.placementStep();
                placed|=builder.place(w,r,position==null?new Pos(x,y,z):position);
            }
            if(top==0)return placed;
            int at=top-5;
            x=pending[at];y=pending[at+1];z=pending[at+2];index=pending[at+3];
            position=null;
            if(--pending[at+4]==0)top=at;
        }
    }
}
