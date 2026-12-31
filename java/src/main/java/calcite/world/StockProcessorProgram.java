package calcite.world;

import calcite.wire.NbtCodec.*;
import calcite.world.StockStructureProcessors.Block;
import calcite.world.StockStructureProcessors.Entry;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntPredicate;

/** Native Processor/ProcessorRule's typed ordinary authored stock program.
 * The verified catalog owns the immutable program, not a placed row,
 * region, positional random stream, or generated result. */
final class StockProcessorProgram {
    @FunctionalInterface private interface Step {
        Block apply(Block b,int ty,int rx,int ry,int rz,FeatureRegion r,WorldgenRandom placementRandom);
    }
    @FunctionalInterface private interface Test {boolean test(int state,int y,WorldgenRandom random);}
    @FunctionalInterface private interface Position {boolean test(Block b,int x,int y,int z,WorldgenRandom random);}
    private record Rule(Test input,Test location,Position position,int output,StringTag loot){}
    private record Cap(int limit,Step delegate){}
    private final Step[] steps;
    private final Cap[] caps;
    private StockProcessorProgram(List<Step> steps,List<Cap> caps){this.steps=steps.toArray(Step[]::new);this.caps=caps.toArray(Cap[]::new);}
    boolean capped(){return caps.length!=0;}
    private static String kind(Map<?,?> m,String key){return ClimateRouter.qualified(SurfaceAssets.text(m.get(key)));}
    private static WorldgenRandom positional(Block b){return WorldgenRandom.legacy(WorldgenRandom.positionSeed(b.x(),b.y(),b.z()));}
    private static int here(FeatureRegion region,Block b){return region.state(new FeatureRegion.Pos(b.x(),b.y(),b.z()));}
    /** Only the named authenticated stock catalog may call this. Inline
     * and custom lists retain the existing raw processor interpreter. */
    static StockProcessorProgram compile(FeatureFacts facts,Object definition){
        var direct=new ArrayList<Step>();var caps=new ArrayList<Cap>();
        for(Object value:ClimateRouter.list(SurfaceAssets.map(definition).get("processors"))){
            var p=SurfaceAssets.map(value);
            if(kind(p,"processor_type").equals("minecraft:capped")){
                // All four pinned stock caps have constant integer limits.
                int limit=SurfaceAssets.i(p.get("limit"));if(limit<0)throw new IllegalArgumentException("invalid stock cap");
                caps.add(new Cap(limit,step(facts,SurfaceAssets.map(p.get("delegate")))));
            }else direct.add(step(facts,p));
        }
        return new StockProcessorProgram(direct,caps);
    }
    private static Step step(FeatureFacts facts,Map<?,?> map){
        return switch(kind(map,"processor_type")){
            case "minecraft:block_rot" -> {
                IntPredicate blocks=map.containsKey("rottable_blocks")?facts.blockMatcher(map.get("rottable_blocks")):null;
                float integrity=(float)SurfaceAssets.number(map.get("integrity"));
                yield (b,ty,rx,ry,rz,r,random)->(blocks!=null&&!blocks.test(b.state()))||
                        (random==null?positional(b):random).nextFloat()<=integrity?b:null;
            }
            case "minecraft:protected_blocks" -> {
                var match=facts.blockMatcher(map.get("value"));
                yield (b,ty,rx,ry,rz,r,random)->match.test(here(r,b))?null:b;
            }
            case "minecraft:rule" -> {
                var rules=new ArrayList<Rule>();
                for(Object value:ClimateRouter.list(map.get("rules"))){
                    var p=SurfaceAssets.map(value);StringTag loot=null;
                    if(p.containsKey("block_entity_modifier")){
                        var modifier=SurfaceAssets.map(p.get("block_entity_modifier"));
                        if(!kind(modifier,"type").equals("minecraft:append_loot"))throw new IllegalArgumentException("unowned stock processor modifier");
                        loot=new StringTag(SurfaceAssets.text(modifier.get("loot_table")));
                    }
                    rules.add(new Rule(test(facts,p.get("input_predicate")),test(facts,p.get("location_predicate")),
                            position(p.get("position_predicate")),SurfaceAssets.state(p.get("output_state")),loot));
                }
                Rule[] typed=rules.toArray(Rule[]::new);
                yield (b,ty,rx,ry,rz,r,placement)->{
                    var random=positional(b);
                    for(var rule:typed){
                        if(!rule.input.test(b.state(),b.y(),random)||!rule.location.test(here(r,b),b.y(),random)||
                                !rule.position.test(b,rx,ry,rz,random))continue;
                        CompoundTag data=b.data();
                        if(rule.loot!=null){
                            var fields=new LinkedHashMap<String,Tag>(data==null?Map.of():data.children());
                            fields.put("LootTable",rule.loot);fields.put("LootTableSeed",new LongTag(random.nextLong()));data=new CompoundTag(fields);
                        }
                        return new Block(b.x(),b.y(),b.z(),rule.output,data);
                    }
                    return b;
                };
            }
            default -> throw new IllegalArgumentException("unowned stock processor kind");
        };
    }
    private static Test test(FeatureFacts facts,Object value){
        var map=SurfaceAssets.map(value);
        return switch(kind(map,"predicate_type")){
            case "minecraft:always_true" -> (state,y,r)->true;
            case "minecraft:block_match","minecraft:tag_match" -> {
                var blocks=facts.blockMatcher(map.containsKey("tag")?"#"+SurfaceAssets.text(map.get("tag")):map.get("block"));
                yield (state,y,r)->blocks.test(state);
            }
            case "minecraft:blockstate_match" -> {
                int expected=SurfaceAssets.state(map.get("block_state"));yield (state,y,r)->state==expected;
            }
            case "minecraft:random_block_match" -> {
                var blocks=facts.blockMatcher(map.get("block"));float p=(float)SurfaceAssets.number(map.get("probability"));
                yield (state,y,r)->blocks.test(state)&&r.nextFloat()<p;
            }
            default -> throw new IllegalArgumentException("unowned stock rule predicate");
        };
    }
    private static Position position(Object value){
        if(value==null)return (b,x,y,z,r)->true;
        var map=SurfaceAssets.map(value);String type=kind(map,"predicate_type");
        if(type.equals("minecraft:always_true"))return (b,x,y,z,r)->true;
        if(!type.equals("minecraft:axis_aligned_linear_pos"))throw new IllegalArgumentException("unowned stock position predicate");
        String axis=map.get("axis") instanceof String a?a:"y";
        int min=map.containsKey("min_dist")?SurfaceAssets.i(map.get("min_dist")):0;
        int max=map.containsKey("max_dist")?SurfaceAssets.i(map.get("max_dist")):0;
        if(max<=min)return (b,x,y,z,r)->true;
        float lo=map.containsKey("min_chance")?(float)SurfaceAssets.number(map.get("min_chance")):0;
        float hi=map.containsKey("max_chance")?(float)SurfaceAssets.number(map.get("max_chance")):0;
        if(!List.of("x","y","z").contains(axis))throw new IllegalArgumentException("invalid stock rule axis");
        return (b,x,y,z,r)->{
            int distance=switch(axis){case "x"->Math.abs(b.x()-x);case "z"->Math.abs(b.z()-z);default->Math.abs(b.y()-y);};
            float roll=r.nextFloat(),factor=((float)distance-(float)min)/((float)max-(float)min);
            return roll<=(factor<0f?lo:factor>1f?hi:lo+factor*(hi-lo));
        };
    }
    Block apply(Block b,int templateY,int rx,int ry,int rz,FeatureRegion r,WorldgenRandom placementRandom){
        for(var step:steps){b=step.apply(b,templateY,rx,ry,rz,r,placementRandom);if(b==null)break;}
        return b;
    }
    void finish(List<Entry> blocks,int x,int y,int z,FeatureRegion.Pos reference,FeatureRegion region,WorldgenRandom placementRandom){
        for(var cap:caps){
            int most=Math.min(cap.limit,blocks.size());if(most<1)continue;
            var random=new WorldgenRandom.Legacy(region.seed()).forkPositional().at(x,y,z);
            int[] order=new int[blocks.size()];for(int i=0;i<order.length;i++)order[i]=i;
            for(int i=order.length;i>1;i--){int to=random.nextInt(i),prior=order[i-1];order[i-1]=order[to];order[to]=prior;}
            int replaced=0;
            for(int index:order){
                if(replaced>=most)break;var entry=blocks.get(index);
                var after=cap.delegate.apply(entry.block(),entry.templateY(),reference.x(),reference.y(),reference.z(),region,placementRandom);
                if(after!=null&&!after.equals(entry.block())){blocks.set(index,new Entry(after,entry.templateY()));replaced++;}
            }
        }
    }
}
