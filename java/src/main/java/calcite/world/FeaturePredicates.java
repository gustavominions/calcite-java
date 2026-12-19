package calcite.world;

import calcite.world.FeatureRegion.Pos;
import java.util.Map;
import java.util.Set;

/** Detached worldgen predicates compiled once from explicit 26.4.1 placement definitions. */
final class FeaturePredicates {
    @FunctionalInterface interface Test { boolean at(FeatureRegion world,Pos p); }
    record Offset(int x,int y,int z) {
        Pos move(Pos p) { return p.move(x,y,z); }
    }
    private static final Offset ZERO=new Offset(0,0,0);
    private static final String[] DIRECTIONS={"down","up","north","south","west","east"};
    private static final int[][] HORIZONTAL={{0,0,-1},{1,0,0},{0,0,1},{-1,0,0}};
    private final FeatureFacts facts;
    private final CarverProviders.Bounds gen;

    FeaturePredicates(FeatureFacts facts,CarverProviders.Bounds gen) { this.facts=facts; this.gen=gen; }
    Test read(Object definition) { return read(definition,0); }

    private Test read(Object definition,int depth) {
        if(depth>48) throw new IllegalArgumentException("block predicate depth");
        var m=SurfaceAssets.map(definition);
        String type=ClimateRouter.qualified(SurfaceAssets.text(m.get("type")));
        var offset=m.containsKey("offset")?vec(m.get("offset")):ZERO;
        return switch(type) {
            case "minecraft:true","minecraft:unobstructed" -> (w,p)->true;
            case "minecraft:matching_blocks","minecraft:matching_block_tag" -> {
                Object key=type.endsWith("_tag")?"#"+SurfaceAssets.text(m.get("tag")):m.get("blocks");
                var states=Set.copyOf(facts.resolve("block",key));
                for(var block:states) SurfaceAssets.state(block);
                yield (w,p)->states.contains(FeatureFacts.block(w.state(offset.move(p))));
            }
            case "minecraft:matching_biomes" -> {
                var biomes=Set.copyOf(facts.resolve("worldgen/biome",m.get("biomes")));
                yield (w,p)->biomes.contains(w.biome(p));
            }
            case "minecraft:matching_fluids" -> fluid(m,offset);
            case "minecraft:solid" -> (w,p)->facts.solid(w.state(offset.move(p)));
            case "minecraft:replaceable" -> (w,p)->facts.replaceable(w.state(offset.move(p)));
            case "minecraft:has_sturdy_face" -> {
                int face=direction(SurfaceAssets.text(m.get("direction")));
                yield (w,p)->facts.sturdy(w.state(offset.move(p)),face);
            }
            case "minecraft:would_survive" -> {
                int state=SurfaceAssets.state(m.get("state"));
                yield (w,p)->survives(w,offset.move(p),state);
            }
            case "minecraft:inside_world_bounds" -> (w,p)->!w.outside(p.y()+offset.y);
            case "minecraft:all_of","minecraft:any_of" -> {
                var tests=ClimateRouter.list(m.get("predicates")).stream().map(v->read(v,depth+1)).toList();
                boolean all=type.endsWith("all_of");
                yield (w,p)->{
                    for(var test:tests) if(test.at(w,p)!=all) return !all;
                    return all;
                };
            }
            case "minecraft:not" -> {
                var child=read(m.get("predicate"),depth+1);
                yield (w,p)->!child.at(w,p);
            }
            case "minecraft:height_range" -> {
                int lo=anchor(m.get("min_inclusive"),gen),hi=anchor(m.get("max_inclusive"),gen);
                yield (w,p)->p.y()>=lo&&p.y()<=hi;
            }
            case "minecraft:volume_match" -> {
                Offset min=vec(m.get("min")),max=vec(m.get("max"));
                var child=read(m.get("match"),depth+1);
                yield (w,p)->{
                    for(int x=min.x;x<=max.x;x++) for(int z=min.z;z<=max.z;z++) for(int y=min.y;y<=max.y;y++)
                        if(!child.at(w,p.move(x,y,z))) return false;
                    return true;
                };
            }
            case "minecraft:below_heightmap" -> {
                var kind=heightmap(m.get("heightmap"));
                yield (w,p)->p.y()<w.peekHeight(kind,p.x(),p.z());
            }
            default -> throw new UnsupportedOperationException("feature predicate not yet ported: "+type);
        };
    }

    private Test fluid(Map<?,?> m,Offset offset) {
        int mask=0;
        for(String name:facts.resolve("fluid",m.get("fluids"))) {
            int fluid=switch(name) {
                case "minecraft:empty" -> 0;
                case "minecraft:water","minecraft:flowing_water" -> 1;
                case "minecraft:lava","minecraft:flowing_lava" -> 2;
                default -> throw new IllegalArgumentException("unknown fluid "+name);
            };
            mask|=1<<fluid;
        }
        int allow=mask;
        var properties=m.containsKey("state")?SurfaceAssets.map(m.get("state")):Map.of();
        boolean has=!properties.isEmpty(),bad=false;
        Boolean src=null; int lo=Integer.MIN_VALUE,hi=Integer.MAX_VALUE;
        for(var entry:properties.entrySet()) try {
            switch(SurfaceAssets.text(entry.getKey())) {
                case "source" -> {
                    String value=SurfaceAssets.text(entry.getValue());
                    if(value.equals("true")) src=true;
                    else if(value.equals("false")) src=false;
                    else bad=true;
                }
                case "level" -> {
                    if(entry.getValue() instanceof String n) lo=hi=Integer.parseInt(n);
                    else {
                        var range=SurfaceAssets.map(entry.getValue());
                        if(range.containsKey("min")) lo=Integer.parseInt(SurfaceAssets.text(range.get("min")));
                        if(range.containsKey("max")) hi=Integer.parseInt(SurfaceAssets.text(range.get("max")));
                    }
                }
                default -> bad=true;
            }
        } catch(IllegalArgumentException malformed) { bad=true; }
        Boolean source=src; int low=lo,high=hi; boolean impossible=bad;
        return (w,p)->{
            int state=w.state(offset.move(p)),fl=facts.fluid(state),amount=facts.fluidAmount(state);
            return (allow&(1<<fl))!=0&&!impossible&&(!has||fl!=0)&&(source==null||facts.fluidSource(state)==source)
                    &&amount>=low&&amount<=high;
        };
    }

    boolean survives(FeatureRegion w,Pos pos,int state) {
        String behavior=facts.survive(state);
        if("BlockBehaviour".equals(behavior)) return true;
        return switch(behavior) {
            case "MossyCarpetBlock" -> {
                int below=w.state(pos.move(0,-1,0));
                if(FeatureFacts.property(state,"bottom","true")==state)
                    yield !ChunkProperties.vanilla26_4_1().air(below);
                yield FeatureFacts.blockId(below)==FeatureFacts.blockId(state)
                        &&FeatureFacts.property(below,"bottom","true")==below;
            }
            case "VegetationBlock" -> plantSoil(w,pos,state);
            case "DoublePlantBlock" -> {
                int below=w.state(pos.move(0,-1,0));
                if(FeatureFacts.property(state,"half","upper")!=state) yield plantSoil(w,pos,state);
                yield FeatureFacts.blockId(below)==FeatureFacts.blockId(state)&&FeatureFacts.property(below,"half","lower")==below;
            }
            case "CandleBlock" -> facts.sturdyCenter(w.state(pos.move(0,-1,0)),1);
            case "CactusBlock" -> {
                for(var side:HORIZONTAL) {
                    int near=w.state(pos.move(side[0],0,side[2]));
                    if(facts.solid(near)||facts.fluid(near)==2) yield false;
                }
                int below=w.state(pos.move(0,-1,0));
                yield (FeatureFacts.block(below).equals("minecraft:cactus")||member(below,"minecraft:supports_cactus"))&&!facts.liquid(w.state(pos.move(0,1,0)));
            }
            case "SnowLayerBlock" -> {
                int below=w.state(pos.move(0,-1,0));
                if(member(below,"minecraft:cannot_support_snow_layer")) yield false;
                if(member(below,"minecraft:support_override_snow_layer")) yield true;
                yield facts.collisionFace(below,1)||below==SurfaceAssets.state(Map.of("id","minecraft:snow","properties",Map.of("layers","8")));
            }
            case "SoulFireBlock" -> member(w.state(pos.move(0,-1,0)),"minecraft:soul_fire_base_blocks");
            case "FireBlock" -> {
                if(facts.sturdy(w.state(pos.move(0,-1,0)),1)) yield true;
                boolean supports=false;
                for(var d:NetherDecoration.SIDES) if(facts.canBurn(w.state(NetherDecoration.moved(pos,d)))) { supports=true; break; }
                yield supports;
            }
            case "MushroomBlock" -> facts.sturdyCenter(w.state(pos.move(0,-1,0)),1);
            case "SugarCaneBlock" -> {
                var below=pos.move(0,-1,0);
                int support=w.state(below);
                if(FeatureFacts.blockId(state)==FeatureFacts.blockId(support)) yield true;
                if(!member(support,"minecraft:supports_sugar_cane")) yield false;
                boolean wet=false;
                for(var side:HORIZONTAL) {
                    int neighbor=w.state(below.move(side[0],0,side[2]));
                    if(facts.fluid(neighbor)==1||member(neighbor,"minecraft:supports_sugar_cane_adjacently")) { wet=true; break; }
                }
                yield wet;
            }
            default -> throw new UnsupportedOperationException("feature block survival not yet ported: "+behavior);
        };
    }

    private boolean plantSoil(FeatureRegion w,Pos at,int state) {
        int below=w.state(at.move(0,-1,0));
        return switch(facts.mayPlaceOn(state)) {
            case "VegetationBlock" -> member(below,"minecraft:supports_vegetation");
            case "DryVegetationBlock" -> member(below,"minecraft:supports_dry_vegetation");
            case "NetherSproutsBlock" -> member(below,"minecraft:supports_nether_sprouts");
            case "NetherFungusBlock","NetherRootsBlock" -> member(below,"minecraft:supports_"+FeatureFacts.block(state).substring("minecraft:".length()));
            default -> throw new UnsupportedOperationException("feature planting substrate not yet ported: "+facts.mayPlaceOn(state));
        };
    }

    private boolean member(int state,String tag) {
        return facts.resolve("block","#"+tag).contains(FeatureFacts.block(state));
    }

    static Offset vec(Object raw) {
        var v=ClimateRouter.list(raw);
        if(v.size()!=3) throw new IllegalArgumentException("feature offset must have three elements");
        int x=SurfaceAssets.i(v.get(0)),y=SurfaceAssets.i(v.get(1)),z=SurfaceAssets.i(v.get(2));
        if(x< -16||x>16||y< -16||y>16||z< -16||z>16) throw new IllegalArgumentException("feature offset outside range");
        return new Offset(x,y,z);
    }

    static int direction(String name) {
        for(int i=0;i<DIRECTIONS.length;i++) if(DIRECTIONS[i].equals(name)) return i;
        throw new IllegalArgumentException("unknown feature direction "+name);
    }
    static String direction(int id) { return DIRECTIONS[id]; }

    static int anchor(Object raw,CarverProviders.Bounds b) {
        var m=SurfaceAssets.map(raw);
        Integer absolute=part(m,"absolute",0),bottom=part(m,"above_bottom",b.minY());
        Integer top=part(m,"below_top",b.minY()+b.height()-1),sea=part(m,"relative_to_sea_level",b.sea());
        Integer value=xor(absolute,xor(bottom,xor(top,sea)));
        if(value==null) throw new IllegalArgumentException("feature vertical anchor");
        return value;
    }

    private static Integer part(Map<?,?> src,String key,int reference) {
        if(!(src.get(key) instanceof Number n)) return null;
        int i=n.intValue();
        if(n.doubleValue()!=i||i< -2032||i>2031) return null;
        return key.equals("below_top")?reference-i:reference+i;
    }

    private static Integer xor(Integer a,Integer b) { return a==null?b:b==null?a:null; }
    static WorldChunk.Heightmap heightmap(Object type) { return WorldChunk.Heightmap.valueOf(SurfaceAssets.text(type)); }
}
