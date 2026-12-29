package calcite.world;

import calcite.world.FeatureRegion.Pos;
import java.util.Map;
import java.util.Set;
import java.util.function.IntPredicate;

/** Detached worldgen predicates compiled once from explicit 26.4.1 placement definitions. */
final class FeaturePredicates {
    @FunctionalInterface interface Test { boolean at(FeatureRegion world,Pos p); }
    record Offset(int x,int y,int z) {
        Pos move(Pos p) { return p.move(x,y,z); }
    }
    private static final IntPredicate ALWAYS=s->true;
    static final Test TRUE=new Column(0,ALWAYS);
    private record Column(int dy,IntPredicate accepts) implements Test {
        public boolean at(FeatureRegion w,Pos p) {
            return accepts==ALWAYS||accepts.test(w.state(dy==0?p:p.move(0,dy,0)));
        }
    }
    private static Test stateTest(Offset off,IntPredicate accepts) {
        return off.x==0&&off.z==0?new Column(off.y,accepts):(w,p)->accepts.test(w.state(off.move(p)));
    }
    private static final Offset ZERO=new Offset(0,0,0);
    private static final String[] DIRECTIONS={"down","up","north","south","west","east"};
    private static final int[][] HORIZONTAL={{0,0,-1},{1,0,0},{0,0,1},{-1,0,0}};
    private static final int[][] STEPS={{0,-1,0},{0,1,0},{0,0,-1},{0,0,1},{-1,0,0},{1,0,0}};
    private final FeatureFacts facts;
    private final CarverProviders.Bounds gen;
    private final CustomFeatureHook declared;
    private final DeclaredFeatureStateFacts declaredFacts;

    FeaturePredicates(FeatureFacts facts,CarverProviders.Bounds gen) { this(facts,gen,null); }
    FeaturePredicates(FeatureFacts facts,CarverProviders.Bounds gen,CustomFeatureHook declared) {
        this.facts=facts;this.gen=gen;this.declared=declared;
        this.declaredFacts=declared==null?null:declared.declaredStateFacts();
    }
    Test read(Object definition) { return read(definition,0); }

    private Test read(Object definition,int depth) {
        if(depth>48) throw new IllegalArgumentException("block predicate depth");
        var m=SurfaceAssets.map(definition);
        String type=ClimateRouter.qualified(SurfaceAssets.text(m.get("type")));
        var offset=m.containsKey("offset")?vec(m.get("offset")):ZERO;
        return switch(type) {
            case "minecraft:true","minecraft:unobstructed" -> TRUE;
            case "minecraft:matching_blocks","minecraft:matching_block_tag" -> {
                boolean tagOnly=type.endsWith("_tag");
                Object holder=tagOnly?m.get("tag"):m.get("blocks");
                var selected=declared==null?null:declared.declaredBlockMatcher(holder,tagOnly);
                if(selected!=null)yield stateTest(offset,selected);
                Object key=tagOnly?"#"+SurfaceAssets.text(holder):holder;
                var states=Set.copyOf(facts.resolve("block",key));
                for(var block:states) SurfaceAssets.state(block);
                yield stateTest(offset,s->states.contains(FeatureFacts.block(s)));
            }
            case "minecraft:matching_biomes" -> {
                var biomes=Set.copyOf(facts.resolve("worldgen/biome",m.get("biomes")));
                yield (w,p)->biomes.contains(w.biome(p));
            }
            case "minecraft:matching_fluids" -> fluid(m,offset);
            case "minecraft:solid" -> stateTest(offset,declaredFacts==null?facts::solid:declaredFacts::solid);
            case "minecraft:replaceable" -> stateTest(offset,declaredFacts==null?facts::replaceable:declaredFacts::replaceable);
            case "minecraft:has_sturdy_face" -> {
                int face=direction(SurfaceAssets.text(m.get("direction")));
                yield declaredFacts==null?(w,p)->facts.sturdy(w.state(offset.move(p)),face):
                        (w,p)->declaredFacts.sturdy(w.state(offset.move(p)),face);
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

    static Pos scan(FeatureRegion world,Pos start,int direction,int count,Test target,Test allowed) {
        if(target instanceof Column t&&allowed instanceof Column a) {
            var chunk=world.chunk(start.x(),start.z());
            if(chunk!=null)return scanColumn(chunk,start,direction,count,t,a);
        }
        Pos p=start;
        if(!allowed.at(world,p))return null;
        for(int i=0;i<count;i++) {
            if(target.at(world,p))return p;
            p=p.move(0,direction,0);
            if(world.outside(p.y()))return null;
            if(!allowed.at(world,p))break;
        }
        return target.at(world,p)?p:null;
    }

    private static Pos scanColumn(FeatureRegion.Chunk chunk,Pos p,int direction,int count,Column t,Column a) {
        int min=chunk.level.minY(),height=chunk.level.height(),row=((p.z()&15)<<4)|(p.x()&15);
        int y=p.y(),allowedState=columnState(chunk,row,y+a.dy-min);
        if(!a.accepts.test(allowedState))return null;
        int state=a.dy==t.dy?allowedState:columnState(chunk,row,y+t.dy-min);
        int lo=Math.min(0,Math.min(a.dy,t.dy)),hi=Math.max(0,Math.max(a.dy,t.dy));
        boolean airPass=a.accepts.test(FeatureRegion.AIR)&&!t.accepts.test(FeatureRegion.AIR);
        for(int step=0;step<count;) {
            if(t.accepts.test(state))return new Pos(p.x(),y,p.z());
            if(airPass) {
                int low=y+lo-min,high=y+hi-min;
                if(low>=0&&high<height&&(low>>4)==(high>>4)&&chunk.nonAir[low>>4]==0) {
                    int skip=Math.min(count-step,direction<0?(low&15):15-(high&15));
                    y+=direction*skip;step+=skip;
                    if(step==count)return null;
                }
            }
            y+=direction;step++;
            if(y<min||y>=min+height)return null;
            allowedState=columnState(chunk,row,y+a.dy-min);
            state=a.dy==t.dy?allowedState:columnState(chunk,row,y+t.dy-min);
            if(!a.accepts.test(allowedState))break;
        }
        return t.accepts.test(state)?new Pos(p.x(),y,p.z()):null;
    }

    private static int columnState(FeatureRegion.Chunk c,int row,int y) {
        if(y<0||y>=c.level.height())return FeatureRegion.VOID;
        return c.nonAir[y>>4]==0?FeatureRegion.AIR:c.blocks[(y<<8)|row];
    }

    static final class UnknownFluid extends IllegalArgumentException {
        UnknownFluid(String name) { super("unknown fluid "+name); }
    }

    private Test fluid(Map<?,?> m,Offset offset) {
        Integer selected=declared==null?null:declared.declaredFluidMask(m.get("fluids"));
        int mask=selected==null?0:selected;
        if(selected==null)for(String name:facts.resolve("fluid",m.get("fluids"))) {
            int fluid=switch(name) {
                case "minecraft:empty" -> 0;
                case "minecraft:water" -> 1;
                case "minecraft:lava" -> 2;
                default -> throw new UnknownFluid(name);
            };
            mask|=1<<fluid;
        }
        int allow=mask;
        var properties=m.get("state")!=null?SurfaceAssets.map(m.get("state")):Map.of();
        boolean has=!properties.isEmpty(),known=true;
        int sources=3,levels=0x1ff;
        for(var entry:properties.entrySet()) {
            String name=SurfaceAssets.text(entry.getKey());
            int accepted=fluidValues(entry.getValue(),name.equals("source"));
            switch(name) {
                case "source" -> sources=accepted;
                case "level" -> levels=accepted;
                default -> known=false;
            }
        }
        int sourceMask=sources,levelMask=known?levels:0;
        return stateTest(offset,state->{
            int packed=declaredFacts==null?facts.packedFluid(state):declaredFacts.packedFluid(state);
            int f=(packed>>>4)&7;
            return (allow&(1<<f))!=0&&(!has||f!=0)
                    &&(sourceMask&((packed&128)!=0?2:1))!=0
                    &&(levelMask&(1<<(packed&15)))!=0;
        });
    }

    private static int fluidValues(Object raw,boolean source) {
        int first=source?0:1,last=source?1:8,lo=first,hi=last;
        if(raw instanceof String exact)lo=hi=fluidValue(exact,source);
        else {
            var range=SurfaceAssets.map(raw);
            if(range.get("min")!=null)lo=fluidValue(SurfaceAssets.text(range.get("min")),source);
            if(range.get("max")!=null)hi=fluidValue(SurfaceAssets.text(range.get("max")),source);
        }
        if(lo<first||hi<first||lo>last||hi>last||hi<lo)return 0;
        return ((1<<(hi-lo+1))-1)<<lo;
    }

    private static int fluidValue(String value,boolean source) {
        if(source)return switch(value){case "true"->1;case "false"->0;default->-1;};
        try{return Integer.parseInt(value);}
        catch(NumberFormatException invalid){return -1;}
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
            case "VegetationBlock","DryVegetationBlock","AzaleaBlock","NetherSproutsBlock","WitherRoseBlock",
                    "SeagrassBlock","CactusFlowerBlock","NetherFungusBlock","NetherRootsBlock",
                    "StemBlock","AttachedStemBlock","NetherWartBlock","LilyPadBlock" -> plantSoil(w,pos,state);
            case "CropBlock" -> w.rawBrightness(pos)>=8&&plantSoil(w,pos,state);
            case "PitcherCropBlock" -> (property(state,"half","upper")||w.rawBrightness(pos)>=8)&&doublePlant(w,pos,state);
            case "DoublePlantBlock" -> {
                yield doublePlant(w,pos,state);
            }
            case "PathBlock" -> {
                int above=w.state(pos.move(0,1,0));
                yield !facts.solid(above)||member(above,"minecraft:fence_gates");
            }
            case "TallSeagrassBlock" -> FeatureFacts.property(state,"half","upper")==state
                    ? lowerHalf(w,pos,state) : plantSoil(w,pos,state)&&facts.fluid(w.state(pos))==1&&facts.fluidAmount(w.state(pos))==8;
            case "SmallDripleafBlock" -> FeatureFacts.property(state,"half","upper")==state
                    ? lowerHalf(w,pos,state) : plantSoil(w,pos,state);
            case "MangrovePropaguleBlock" -> FeatureFacts.property(state,"hanging","true")==state
                    ? member(w.state(pos.move(0,1,0)),"minecraft:supports_hanging_mangrove_propagule") : plantSoil(w,pos,state);
            case "SeaPickleBlock" -> {
                int below=w.state(pos.move(0,-1,0));
                yield facts.sturdy(below,1)||facts.collisionTopAny(below);
            }
            case "BubbleColumnBlock" -> {
                int below=w.state(pos.move(0,-1,0));
                yield same(below,state)||member(below,"minecraft:enables_bubble_column_push_up")
                        ||member(below,"minecraft:enables_bubble_column_drag_down");
            }
            case "BaseRailBlock","DiodeBlock" -> facts.sturdyRigid(w.state(pos.move(0,-1,0)),1);
            case "BasePressurePlateBlock" -> {
                int below=w.state(pos.move(0,-1,0));
                yield facts.sturdyRigid(below,1)||center(w,pos.move(0,-1,0),1);
            }
            case "RedstoneWireBlock" -> {
                int below=w.state(pos.move(0,-1,0));
                yield facts.sturdy(below,1)||FeatureFacts.block(below).equals("minecraft:hopper");
            }
            case "BaseCoralPlantTypeBlock","LeafLitterBlock" -> facts.sturdy(w.state(pos.move(0,-1,0)),1);
            case "BaseCoralWallFanBlock","AmethystClusterBlock","AbstractCrystalClusterBlock","ShelfMushroomBlock" -> {
                int facing=facing(state),back=facing^1;
                yield facts.sturdy(w.state(step(pos,back)),facing);
            }
            case "WallTorchBlock","LadderBlock","RedstoneWallTorchBlock","TripWireHookBlock" -> {
                int facing=facing(state);
                yield facing>=2&&facts.sturdy(w.state(step(pos,facing^1)),facing);
            }
            case "WallBannerBlock","WallSignBlock" -> facts.solid(w.state(step(pos,facing(state)^1)));
            case "BannerBlock","CakeBlock","CandleCakeBlock","StandingSignBlock" -> facts.solid(w.state(pos.move(0,-1,0)));
            case "CeilingHangingSignBlock" -> sturdyCenter(w,pos.move(0,1,0),0);
            case "BaseTorchBlock" -> center(w,pos.move(0,-1,0),1);
            case "HangingRootsBlock" -> facts.sturdy(w.state(pos.move(0,1,0)),0);
            case "CarpetBlock" -> !ChunkProperties.vanilla26_4_1().air(w.state(pos.move(0,-1,0)));
            case "HangingMossBlock" -> {
                int above=w.state(pos.move(0,1,0));
                yield same(above,state)||FeatureWallAttachments.supports(facts,above,0);
            }
            case "DoorBlock" -> FeatureFacts.property(state,"half","upper")==state
                    ? same(w.state(pos.move(0,-1,0)),state) : facts.sturdy(w.state(pos.move(0,-1,0)),1);
            case "FrogspawnBlock" -> {
                int below=w.state(pos.move(0,-1,0));
                yield (facts.fluid(below)==1||member(below,"minecraft:supports_frogspawn"))&&facts.fluid(w.state(pos))==0;
            }
            case "FarmlandBlock" -> {
                int above=w.state(pos.move(0,1,0));
                yield !facts.solid(above)||member(above,"minecraft:maintains_farmland");
            }
            case "LanternBlock" -> {
                int d=FeatureFacts.property(state,"hanging","true")==state?1:0;
                yield center(w,step(pos,d),d^1);
            }
            case "SporeBlossomBlock" -> center(w,pos.move(0,1,0),0)&&facts.fluid(w.state(pos))!=1;
            case "CocoaBlock" -> member(w.state(step(pos,facing(state))),"minecraft:supports_cocoa");
            case "BigDripleafBlock" -> {
                int below=w.state(pos.move(0,-1,0));
                yield same(below,state)||FeatureFacts.block(below).equals("minecraft:big_dripleaf_stem")
                        ||member(below,"minecraft:supports_big_dripleaf");
            }
            case "BigDripleafStemBlock" -> {
                int below=w.state(pos.move(0,-1,0)),above=w.state(pos.move(0,1,0));
                yield (same(below,state)||member(below,"minecraft:supports_big_dripleaf"))
                        &&(same(above,state)||FeatureFacts.block(above).equals("minecraft:big_dripleaf"));
            }
            case "BambooSaplingBlock","BambooStalkBlock" -> member(w.state(pos.move(0,-1,0)),"minecraft:supports_bamboo");
            case "ChorusFlowerBlock" -> chorusFlower(w,pos);
            case "ChorusPlantBlock" -> chorusPlant(w,pos,state);
            case "VineBlock" -> FeatureWallAttachments.vine(w,pos,state)!=FeatureRegion.AIR;
            case "MultifaceBlock" -> {
                boolean any=false,valid=true;
                for(int d=0;d<6;d++) if(property(state,DIRECTIONS[d],"true")) {
                    any=true;
                    if(!attaches(w,step(pos,d),d^1)) { valid=false;break; }
                }
                yield any&&valid;
            }
            case "GrowingPlantBlock" -> growing(w,pos,state);
            case "SpeleothemBlock" -> {
                int tip=direction(value(state,"vertical_direction")),back=tip^1;
                int behind=w.state(step(pos,back));
                yield facts.sturdy(behind,tip)||same(behind,state)
                        &&value(behind,"vertical_direction").equals(direction(tip));
            }
            case "ScaffoldingBlock" -> scaffoldDistance(w,pos)<7;
            case "FaceAttachedHorizontalDirectionalBlock" -> {
                int toward=switch(value(state,"face")) {
                    case "ceiling" -> 0; case "floor" -> 1; default -> facing(state);
                };
                yield faceAttached(w,pos,toward^1);
            }
            case "BellBlock" -> {
                int toward=switch(value(state,"attachment")) {
                    case "floor" -> 1; case "ceiling" -> 0; default -> facing(state)^1;
                };
                int d=toward^1;
                yield d==1 ? center(w,step(pos,1),0) : faceAttached(w,pos,d);
            }
            case "GrindstoneBlock" -> true;
            case "PistonHeadBlock" -> {
                int facing=facing(state),base=w.state(step(pos,facing^1));
                String piston=property(state,"type","sticky")?"minecraft:sticky_piston":"minecraft:piston";
                yield (FeatureFacts.block(base).equals(piston)&&property(base,"extended","true")
                        ||FeatureFacts.block(base).equals("minecraft:moving_piston"))&&facing(base)==facing;
            }
            case "CandleBlock" -> center(w,pos.move(0,-1,0),1);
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
            case "MushroomBlock" -> sturdyCenter(w,pos.move(0,-1,0),1);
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

    static Pos step(Pos p,int d) {
        int[] v=STEPS[d];return p.move(v[0],v[1],v[2]);
    }
    private static boolean same(int a,int b) { return FeatureFacts.blockId(a)==FeatureFacts.blockId(b); }
    private static boolean property(int state,String key,String value) { return FeatureFacts.property(state,key,value)==state; }
    private static String value(int state,String key) {
        var b=VanillaWorldRegistries.v26_4_1().blockAt(state);
        int[] indices=b.indices(state-b.first());
        for(int i=0;i<b.props().length;i++) {
            var p=b.props()[i];if(p.name().equals(key)) return p.options()[indices[i]];
        }
        throw new IllegalArgumentException("missing block property "+key+" on "+b.name());
    }
    static int facing(int state) { return direction(value(state,"facing")); }
    private boolean sturdyCenter(FeatureRegion w,Pos pos,int face) {
        return StockVerticalFaces.center(facts,w.state(pos),pos,face);
    }
    private boolean center(FeatureRegion w,Pos pos,int face) {
        int state=w.state(pos);
        return !(face==0&&member(state,"minecraft:unstable_bottom_center"))&&StockVerticalFaces.center(facts,state,pos,face);
    }
    private boolean attaches(FeatureRegion w,Pos neighbor,int face) {
        return FeatureWallAttachments.supports(facts,w.state(neighbor),face);
    }
    private boolean faceAttached(FeatureRegion w,Pos p,int d) { return facts.sturdy(w.state(step(p,d)),d^1); }
    private boolean lowerHalf(FeatureRegion w,Pos pos,int state) {
        int below=w.state(pos.move(0,-1,0));
        return same(below,state)&&property(below,"half","lower");
    }
    private boolean doublePlant(FeatureRegion w,Pos pos,int state) {
        return property(state,"half","upper") ? lowerHalf(w,pos,state) : plantSoil(w,pos,state);
    }
    private boolean chorusFlower(FeatureRegion w,Pos p) {
        int below=w.state(step(p,0));
        if(FeatureFacts.block(below).equals("minecraft:chorus_plant")||member(below,"minecraft:supports_chorus_flower")) return true;
        var air=ChunkProperties.vanilla26_4_1();
        if(!air.air(below)) return false;
        boolean one=false;
        for(var v:HORIZONTAL) {
            int n=w.state(p.move(v[0],0,v[2]));
            if(FeatureFacts.block(n).equals("minecraft:chorus_plant")) {
                if(one)return false;one=true;
            } else if(!air.air(n)) return false;
        }
        return one;
    }
    private boolean chorusPlant(FeatureRegion w,Pos p,int state) {
        int below=w.state(step(p,0)),above=w.state(step(p,1));
        var air=ChunkProperties.vanilla26_4_1();
        boolean both=!air.air(above)&&!air.air(below);
        for(var v:HORIZONTAL) {
            Pos n=p.move(v[0],0,v[2]);
            if(same(w.state(n),state)) {
                if(both)return false;
                int under=w.state(step(n,0));
                if(same(under,state)||member(under,"minecraft:supports_chorus_plant")) return true;
            }
        }
        return same(below,state)||member(below,"minecraft:supports_chorus_plant");
    }
    private boolean growing(FeatureRegion w,Pos p,int state) {
        String name=FeatureFacts.block(state).substring("minecraft:".length());
        boolean up=name.startsWith("kelp")||name.startsWith("twisting_vines");
        int grows=up?1:0;
        int attached=w.state(step(p,grows^1));
        if(name.startsWith("kelp")&&member(attached,"minecraft:cannot_support_kelp")) return false;
        String base=name.endsWith("_plant")?name.substring(0,name.length()-6):name;
        String support=FeatureFacts.block(attached);
        return support.equals("minecraft:"+base)||support.equals("minecraft:"+base+"_plant")||facts.sturdy(attached,grows);
    }
    private int scaffoldDistance(FeatureRegion w,Pos p) {
        int below=w.state(step(p,0)),distance=7;
        if(FeatureFacts.block(below).equals("minecraft:scaffolding")) distance=integerProperty(below,"distance",7);
        else if(facts.sturdy(below,1)) return 0;
        for(var v:HORIZONTAL) {
            int n=w.state(p.move(v[0],0,v[2]));
            if(FeatureFacts.block(n).equals("minecraft:scaffolding")) distance=Math.min(distance,integerProperty(n,"distance",7)+1);
        }
        return distance;
    }
    static int integerProperty(int state,String key,int fallback) {
        try { return Integer.parseInt(value(state,key)); } catch(IllegalArgumentException absent) { return fallback; }
    }
    private boolean plantSoil(FeatureRegion w,Pos at,int state) {
        int below=w.state(at.move(0,-1,0));
        return switch(facts.mayPlaceOn(state)) {
            case "VegetationBlock" -> member(below,"minecraft:supports_vegetation");
            case "MushroomBlock" -> facts.solidRender(below);
            case "DryVegetationBlock" -> member(below,"minecraft:supports_dry_vegetation");
            case "AzaleaBlock" -> member(below,"minecraft:supports_azalea");
            case "NetherSproutsBlock" -> member(below,"minecraft:supports_nether_sprouts");
            case "WitherRoseBlock" -> member(below,"minecraft:supports_wither_rose");
            case "SeagrassBlock","TallSeagrassBlock" -> facts.sturdy(below,1)&&!member(below,"minecraft:cannot_support_seagrass");
            case "LilyPadBlock" -> (facts.fluid(below)==1||member(below,"minecraft:supports_lily_pad"))
                    &&facts.fluid(w.state(at.move(0,1,0)))==0;
            case "SmallDripleafBlock" -> {
                if(member(below,"minecraft:supports_small_dripleaf"))yield true;
                int here=w.state(at);
                yield facts.fluid(here)==1&&facts.fluidSource(here)&&member(below,"minecraft:supports_vegetation");
            }
            case "CactusFlowerBlock" -> member(below,"minecraft:support_override_cactus_flower")||StockVerticalFaces.center(facts,below,at.move(0,-1,0),1);
            case "MangrovePropaguleBlock" -> member(below,"minecraft:supports_mangrove_propagule");
            case "CropBlock","PitcherCropBlock" -> member(below,"minecraft:supports_crops");
            case "NetherWartBlock" -> member(below,"minecraft:supports_nether_wart");
            case "NetherFungusBlock","NetherRootsBlock","StemBlock","AttachedStemBlock" -> {
                String name=FeatureFacts.block(state).substring("minecraft:".length());
                if(name.startsWith("attached_")) name=name.substring(9);
                yield member(below,"minecraft:supports_"+name);
            }
            default -> throw new UnsupportedOperationException("feature planting substrate not yet ported: "+facts.mayPlaceOn(state));
        };
    }

    boolean member(int state,String tag) {
        return facts.hasTag("block",tag)&&facts.resolve("block","#"+tag).contains(FeatureFacts.block(state));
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
