package calcite.world;

import calcite.wire.NbtCodec.*;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Block processors used by stock jigsaw templates. */
final class StockStructureProcessors {
    record Block(int x,int y,int z,int state,CompoundTag data) {}
    record Entry(Block block,int templateY) {}
    private final FeatureFacts facts;
    private final FeatureRegion region;
    StockStructureProcessors(FeatureFacts facts,FeatureRegion region) {
        this.facts=facts; this.region=region;
    }
    static boolean capped(Map<?,?> p) {
        return "minecraft:capped".equals(ClimateRouter.qualified(SurfaceAssets.text(p.get("processor_type"))));
    }

    /** Apply capped delegates after the ordinary per-block processors have run. */
    void finish(List<Map<?,?>> processors,List<Entry> blocks,int x,int y,int z,WorldgenRandom placementRandom) {
        finish(processors,blocks,x,y,z,new FeatureRegion.Pos(x,y,z),placementRandom);
    }

    void finish(List<Map<?,?>> processors,List<Entry> blocks,int x,int y,int z,FeatureRegion.Pos reference,
                WorldgenRandom placementRandom) {
        for(var processor:processors) {
            if(!capped(processor)||blocks.isEmpty())continue;
            var random=new WorldgenRandom.Legacy(region.seed()).forkPositional().at(x,y,z);
            var limit=CarverProviders.integer(processor.get("limit"),0,Integer.MAX_VALUE);
            int most=Math.min(limit.sample().draw(random),blocks.size());
            if(most<1)continue;
            var order=new ArrayList<Integer>();
            for(int i=0;i<blocks.size();i++)order.add(i);
            for(int i=order.size();i>1;i--)Collections.swap(order,i-1,random.nextInt(i));
            var delegate=SurfaceAssets.map(processor.get("delegate"));
            int replaced=0;
            for(int index:order) {
                if(replaced>=most)break;
                var entry=blocks.get(index);
                var after=apply(delegate,entry.block(),entry.templateY(),reference.x(),reference.y(),reference.z(),placementRandom);
                if(after!=null&&!after.equals(entry.block())) {
                    blocks.set(index,new Entry(after,entry.templateY()));
                    replaced++;
                }
            }
        }
    }

    Block apply(Map<?,?> p,Block b,int templateY,int rx,int ry,int rz) {
        return apply(p,b,templateY,rx,ry,rz,null);
    }

    Block apply(Map<?,?> p,Block b,int templateY,int rx,int ry,int rz,WorldgenRandom placementRandom) {
        String kind=ClimateRouter.qualified(SurfaceAssets.text(p.get("processor_type")));
        return switch(kind) {
            case "minecraft:nop" -> b;
            case "minecraft:protected_blocks" -> matches(p.get("value"),here(b))?null:b;
            case "minecraft:block_ignore" -> matches(p.get("blocks"),b.state)?null:b;
            case "minecraft:block_rot" -> {
                if(p.containsKey("rottable_blocks")&&!matches(p.get("rottable_blocks"),b.state))yield b;
                yield (placementRandom==null?positional(b):placementRandom).nextFloat()
                        <=(float)SurfaceAssets.number(p.get("integrity"))?b:null;
            }
            case "minecraft:gravity" -> {
                String name=p.containsKey("heightmap")?SurfaceAssets.text(p.get("heightmap")):"WORLD_SURFACE_WG";
                var height=WorldChunk.Heightmap.valueOf(name);
                int offset=p.containsKey("offset")?SurfaceAssets.i(p.get("offset")):0;
                yield new Block(b.x,region.height(height,b.x,b.z)+offset+templateY,b.z,b.state,b.data);
            }
            case "minecraft:rule" -> {
                var random=positional(b);
                Block out=b;
                for(Object entry:ClimateRouter.list(p.get("rules"))) {
                    var rule=SurfaceAssets.map(entry);
                    if(!test(rule.get("input_predicate"),b.state,b.y,random)
                            ||!test(rule.get("location_predicate"),here(b),b.y,random)
                            ||!position(rule.get("position_predicate"),b,rx,ry,rz,random))continue;
                    out=new Block(b.x,b.y,b.z,SurfaceAssets.state(rule.get("output_state")),
                            modify(b.data,rule.get("block_entity_modifier"),random));
                    break;
                }
                yield out;
            }
            case "minecraft:lava_submerged_block" -> FeatureFacts.block(here(b)).equals("minecraft:lava")
                    &&!StockOutlineFacts.full(facts,b.state)
                    ?new Block(b.x,b.y,b.z,SurfaceAssets.state("minecraft:lava"),b.data):b;
            case "minecraft:jigsaw_replacement" -> {
                if(!FeatureFacts.block(b.state).equals("minecraft:jigsaw")||b.data==null)yield b;
                Tag raw=b.data.children().get("final_state");
                String value=raw instanceof StringTag s?s.value():"minecraft:air";
                try {
                    var parsed=BlockStateSyntax.parse(VanillaWorldRegistries.v26_4_1(),value,false);
                    if(parsed.cursor()!=value.length()||FeatureFacts.block(parsed.state()).equals("minecraft:structure_void"))yield null;
                    yield new Block(b.x,b.y,b.z,parsed.state(),null);
                } catch(IllegalArgumentException invalid) { yield null; }
            }
            case "minecraft:blackstone_replace" -> blackstone(b);
            case "minecraft:block_age" -> age(b,(float)SurfaceAssets.number(p.get("mossiness")),
                    placementRandom==null?positional(b):placementRandom);
            default -> throw new UnsupportedOperationException("unsupported structure processor "+kind);
        };
    }

    private int here(Block block) {
        return region.state(new FeatureRegion.Pos(block.x,block.y,block.z));
    }

    private static WorldgenRandom positional(Block block) {
        return WorldgenRandom.legacy(WorldgenRandom.positionSeed(block.x,block.y,block.z));
    }

    private boolean matches(Object holder,int state) {
        if(holder instanceof List<?> list) {
            for(Object value:list)if(matches(value,state))return true;
            return false;
        }
        if(holder instanceof String id){
            if(id.startsWith("#"))return facts.inRequiredBlockTag(state,id.substring(1));
            return FeatureFacts.block(state).equals(ClimateRouter.qualified(id));
        }
        String block=FeatureFacts.block(state);
        for(String name:facts.resolve("block",holder))if(name.equals(block))return true;
        return false;
    }

    private boolean test(Object value,int state,int y,WorldgenRandom random) {
        var p=SurfaceAssets.map(value);
        String kind=ClimateRouter.qualified(SurfaceAssets.text(p.get("predicate_type")));
        return switch(kind) {
            case "minecraft:always_true" -> true;
            case "minecraft:block_match" -> matches(p.get("block"),state);
            case "minecraft:blockstate_match" -> SurfaceAssets.state(p.get("block_state"))==state;
            case "minecraft:tag_match" -> matches("#"+SurfaceAssets.text(p.get("tag")),state);
            case "minecraft:random_block_match" -> matches(p.get("block"),state)
                    &&random.nextFloat()<(float)SurfaceAssets.number(p.get("probability"));
            case "minecraft:random_blockstate_match" -> SurfaceAssets.state(p.get("block_state"))==state
                    &&random.nextFloat()<(float)SurfaceAssets.number(p.get("probability"));
            case "minecraft:height_match" -> y>=SurfaceAssets.i(p.get("min_inclusive"))
                    &&y<=SurfaceAssets.i(p.get("max_inclusive"));
            case "minecraft:all_of" -> {
                boolean result=true;
                for(Object child:ClimateRouter.list(p.get("rules")))if(!test(child,state,y,random)){result=false;break;}
                yield result;
            }
            case "minecraft:any_of" -> {
                boolean result=false;
                for(Object child:ClimateRouter.list(p.get("rules")))if(test(child,state,y,random)){result=true;break;}
                yield result;
            }
            case "minecraft:not" -> !test(p.get("rule"),state,y,random);
            default -> throw new UnsupportedOperationException("unsupported structure rule "+kind);
        };
    }

    private boolean position(Object value,Block b,int x,int y,int z,WorldgenRandom random) {
        if(value==null)return true;
        var p=SurfaceAssets.map(value);
        String kind=ClimateRouter.qualified(SurfaceAssets.text(p.get("predicate_type")));
        if(kind.equals("minecraft:always_true"))return true;
        int distance=switch(kind) {
            case "minecraft:linear_pos" -> Math.abs(b.x-x)+Math.abs(b.y-y)+Math.abs(b.z-z);
            case "minecraft:axis_aligned_linear_pos" -> switch(p.getOrDefault("axis",null) instanceof String a?a:"y") {
                case "x" -> Math.abs(b.x-x);
                case "y" -> Math.abs(b.y-y);
                case "z" -> Math.abs(b.z-z);
                default -> throw new IllegalArgumentException("invalid rule axis");
            };
            default -> throw new UnsupportedOperationException("unsupported position rule "+kind);
        };
        int min=p.containsKey("min_dist")?SurfaceAssets.i(p.get("min_dist")):0;
        int max=p.containsKey("max_dist")?SurfaceAssets.i(p.get("max_dist")):0;
        if(max<=min)return true;
        float lo=p.containsKey("min_chance")?(float)SurfaceAssets.number(p.get("min_chance")):0;
        float hi=p.containsKey("max_chance")?(float)SurfaceAssets.number(p.get("max_chance")):0;
        float roll=random.nextFloat();
        float factor=((float)distance-(float)min)/((float)max-(float)min);
        // Native clampedLerp returns the endpoint directly outside the interval.
        return roll<=(factor<0f?lo:factor>1f?hi:lo+factor*(hi-lo));
    }

    private CompoundTag modify(CompoundTag data,Object value,WorldgenRandom random) {
        if(value==null)return data;
        var p=SurfaceAssets.map(value);
        String kind=ClimateRouter.qualified(SurfaceAssets.text(p.get("type")));
        if(kind.equals("minecraft:passthrough"))return data;
        if(kind.equals("minecraft:clear"))return new CompoundTag(Map.of());
        var fields=new LinkedHashMap<String,Tag>(data==null?Map.of():data.children());
        switch(kind) {
            case "minecraft:append_loot" -> {
                fields.put("LootTable",new StringTag(SurfaceAssets.text(p.get("loot_table"))));
                fields.put("LootTableSeed",new LongTag(random.nextLong()));
            }
            case "minecraft:append_static" -> merge(fields,SurfaceAssets.map(p.get("data")));
            default -> throw new UnsupportedOperationException("unsupported structure entity modifier "+kind);
        }
        return new CompoundTag(fields);
    }

    private static void merge(Map<String,Tag> into,Map<?,?> extra) {
        for(var entry:extra.entrySet()) {
            String key=SurfaceAssets.text(entry.getKey());
            Object value=entry.getValue();
            if(value instanceof Map<?,?> map && into.get(key) instanceof CompoundTag previous) {
                var nested=new LinkedHashMap<>(previous.children());
                merge(nested,map);
                into.put(key,new CompoundTag(nested));
            } else into.put(key,jsonTag(value));
        }
    }

    private static Tag jsonTag(Object value) {
        if(value instanceof String s)return new StringTag(s);
        if(value instanceof Boolean b)return new ByteTag((byte)(b?1:0));
        if(value instanceof Long n) {
            if(n>=Integer.MIN_VALUE&&n<=Integer.MAX_VALUE)return new IntTag(n.intValue());
            return new LongTag(n);
        }
        if(value instanceof Number n)return new DoubleTag(n.doubleValue());
        if(value instanceof Map<?,?> map) {
            var out=new LinkedHashMap<String,Tag>(); merge(out,map); return new CompoundTag(out);
        }
        if(value instanceof List<?> list) {
            var tags=new ArrayList<Tag>();
            for(Object item:list)tags.add(jsonTag(item));
            return new ListTag(tags.isEmpty()?0:tags.getFirst().type(),tags);
        }
        throw new IllegalArgumentException("invalid structure entity data");
    }

    private static final String[] BLACKSTONE={
            "cobblestone","blackstone","mossy_cobblestone","blackstone","stone","polished_blackstone",
            "stone_bricks","polished_blackstone_bricks","mossy_stone_bricks","polished_blackstone_bricks",
            "cobblestone_stairs","blackstone_stairs","mossy_cobblestone_stairs","blackstone_stairs",
            "stone_stairs","polished_blackstone_stairs","stone_brick_stairs","polished_blackstone_brick_stairs",
            "mossy_stone_brick_stairs","polished_blackstone_brick_stairs","cobblestone_slab","blackstone_slab",
            "mossy_cobblestone_slab","blackstone_slab","smooth_stone_slab","polished_blackstone_slab",
            "stone_slab","polished_blackstone_slab","stone_brick_slab","polished_blackstone_brick_slab",
            "mossy_stone_brick_slab","polished_blackstone_brick_slab","stone_brick_wall","polished_blackstone_brick_wall",
            "mossy_stone_brick_wall","polished_blackstone_brick_wall","cobblestone_wall","blackstone_wall",
            "mossy_cobblestone_wall","blackstone_wall","chiseled_stone_bricks","chiseled_polished_blackstone",
            "cracked_stone_bricks","cracked_polished_blackstone_bricks","iron_bars","iron_chain"};
    private Block blackstone(Block b) {
        String name=FeatureFacts.block(b.state).substring(10);
        for(int i=0;i<BLACKSTONE.length;i+=2)if(BLACKSTONE[i].equals(name)) {
            int state=SurfaceAssets.state("minecraft:"+BLACKSTONE[i+1]);
            for(String key:List.of("facing","half","type")) {
                var block=VanillaWorldRegistries.v26_4_1().blockAt(b.state);
                int[] indices=block.indices(b.state-block.first());
                for(int j=0;j<indices.length;j++)if(block.props()[j].name().equals(key)) {
                    int next=FeatureFacts.property(state,key,block.props()[j].options()[indices[j]]);
                    if(next>=0)state=next;
                }
            }
            return new Block(b.x,b.y,b.z,state,b.data);
        }
        return b;
    }

    private static int with(int target,String key,String value) {
        int state=FeatureFacts.property(target,key,value);
        return state<0?target:state;
    }
    private static int stairs(String name,WorldgenRandom random) {
        int state=SurfaceAssets.state("minecraft:"+name);
        state=with(state,"facing",List.of("north","east","south","west").get(random.nextInt(4)));
        return with(state,"half",List.of("top","bottom").get(random.nextInt(2)));
    }
    private Block age(Block b,float mossiness,WorldgenRandom random) {
        String name=FeatureFacts.block(b.state).substring(10);
        int state=b.state;
        if(name.equals("stone_bricks")||name.equals("stone")||name.equals("chiseled_stone_bricks")) {
            if(random.nextFloat()<.5f) {
                int[] plain={SurfaceAssets.state("minecraft:cracked_stone_bricks"),stairs("stone_brick_stairs",random)};
                int[] moss={SurfaceAssets.state("minecraft:mossy_stone_bricks"),stairs("mossy_stone_brick_stairs",random)};
                state=(random.nextFloat()<mossiness?moss:plain)[random.nextInt(2)];
            }
        } else if(matches("#minecraft:stairs",b.state)) {
            if(random.nextFloat()<.5f) {
                int[] moss={FeatureFacts.copyProperties(SurfaceAssets.state("minecraft:mossy_stone_brick_stairs"),b.state),
                        SurfaceAssets.state("minecraft:mossy_stone_brick_slab")};
                int[] plain={SurfaceAssets.state("minecraft:stone_slab"),SurfaceAssets.state("minecraft:stone_brick_slab")};
                state=(random.nextFloat()<mossiness?moss:plain)[random.nextInt(2)];
            }
        } else if(matches("#minecraft:slabs",b.state)) {
            if(random.nextFloat()<mossiness)state=FeatureFacts.copyProperties(SurfaceAssets.state("minecraft:mossy_stone_brick_slab"),b.state);
        } else if(matches("#minecraft:walls",b.state)) {
            if(random.nextFloat()<mossiness)state=FeatureFacts.copyProperties(SurfaceAssets.state("minecraft:mossy_stone_brick_wall"),b.state);
        } else if(name.equals("obsidian")&&random.nextFloat()<.15f)state=SurfaceAssets.state("minecraft:crying_obsidian");
        return new Block(b.x,b.y,b.z,state,b.data);
    }
}
