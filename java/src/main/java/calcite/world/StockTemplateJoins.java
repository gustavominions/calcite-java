package calcite.world;

import calcite.world.FeatureRegion.Pos;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.IntUnaryOperator;

/** Stock template edge traversal and construction block shape updates. */
final class StockTemplateJoins {
    private static final int[] UPDATE_ORDER={4,5,2,3,0,1};
    private static final int[] WALL_SIDES={2,5,3,4};
    private static final Comparator<Pos> X=Comparator.comparingInt(Pos::x);
    private static final Comparator<Pos> Y=Comparator.comparingInt(Pos::y);
    private static final Comparator<Pos> Z=Comparator.comparingInt(Pos::z);
    private static final Set<String> NO_JOIN=Set.of("minecraft:barrier","minecraft:carved_pumpkin",
            "minecraft:jack_o_lantern","minecraft:melon","minecraft:pumpkin");
    private final FeatureRegion world;
    private final FeatureFacts facts;
    private final FeaturePredicates predicates;
    private final int flags;
    private final boolean strict;
    private final List<Pos> positions=new ArrayList<>();
    private final Set<Pos> occupied=new HashSet<>();
    private final Set<String> fences,wooden,walls,copper,shulkers,wallPosts;

    StockTemplateJoins(FeatureRegion world,int flags) { this(world,flags,false); }

    static StockTemplateJoins treeEdges(FeatureRegion world) { return new StockTemplateJoins(world,2,true); }

    private StockTemplateJoins(FeatureRegion world,int flags,boolean strict) {
        this.strict=strict;this.world=world; this.facts=world.facts(); this.flags=flags&~1;
        var level=world.level();
        predicates=new FeaturePredicates(facts,new CarverProviders.Bounds(level.minY(),level.height(),world.seaLevel()));
        fences=tag("fences");wooden=tag("wooden_fences");walls=tag("walls");
        copper=tag("copper_chests");shulkers=tag("shulker_boxes");wallPosts=tag("wall_post_override");
    }

    private Set<String> tag(String tag) {
        String name="minecraft:"+tag;
        return facts.hasTag("block",name)?Set.copyOf(facts.resolve("block","#"+name)):Set.of();
    }

    void placed(Pos pos) {
        positions.add(pos);
        occupied.add(pos);
    }

    void finish() {
        var ordered=new ArrayList<>(occupied);
        edges(ordered,X.thenComparing(Y).thenComparing(Z),2);
        edges(ordered,Z.thenComparing(X).thenComparing(Y),0);
        edges(ordered,Y.thenComparing(Z).thenComparing(X),4);
        for(var pos:positions) {
            int before=world.state(pos),state=before;
            if(!handled(facts.shape(state))) continue;
            for(int d:UPDATE_ORDER) state=update(pos,state,d,world.state(step(pos,d)));
            if(state!=before) world.set(pos,state,flags|16);
        }
    }

    private void edges(List<Pos> ordered,Comparator<Pos> order,int negative) {
        ordered.sort(order);
        for(var pos:ordered) {
            if(!occupied.contains(step(pos,negative))) face(pos,negative);
            if(!occupied.contains(step(pos,negative^1))) face(pos,negative^1);
        }
    }

    void face(Pos pos,int direction) {
        var other=step(pos,direction);
        int before=world.state(pos),neighbor=world.state(other);
        int placed=update(pos,before,direction,neighbor);
        if(placed!=before) world.set(pos,placed,flags);
        int joined=update(other,neighbor,direction^1,placed);
        if(joined!=neighbor) world.set(other,joined,flags);
    }

    private static boolean handled(String shape) {
        return PlantNeighborTopology.handles(shape)||CaveNeighborTopology.handles(shape)||CommonNeighborTopology.handles(shape)||switch(shape) {
            case "StairBlock","IronBarsBlock","FenceBlock","FenceGateBlock","ChestBlock","CopperChestBlock","WallBlock","DoorBlock","AbstractBedBlock",
                    "BaseTorchBlock","WallTorchBlock","RedstoneWallTorchBlock","TripWireHookBlock","PistonHeadBlock",
                    "WallBannerBlock","LadderBlock","StandingSignBlock","CeilingHangingSignBlock","WallSignBlock",
                    "WallHangingSignBlock","LanternBlock","FlowerPotBlock","BannerBlock","BasePressurePlateBlock",
                    "CakeBlock","CandleCakeBlock","FaceAttachedHorizontalDirectionalBlock","BellBlock",
                    "RedstoneWireBlock","TripWireBlock","ObserverBlock","ComparatorBlock","RepeaterBlock","NetherPortalBlock","NoteBlock" -> true;
            default -> false;
        };
    }

    private int update(Pos pos,int state,int direction,int neighbor) {
        String shape=facts.shape(state);
        if(PlantNeighborTopology.handles(shape))return PlantNeighborTopology.update(shape,predicates,world,pos,state,direction,neighbor);
        if(CaveNeighborTopology.handles(shape))return CaveNeighborTopology.update(shape,predicates,world,pos,state,direction,neighbor);
        if(CommonNeighborTopology.handles(shape))return CommonNeighborTopology.update(shape,predicates,world,pos,state,direction,neighbor);
        return switch(shape) {
            case "StairBlock" -> {
                tickWater(pos,state);
                yield direction<2?state:stairs(state,d->world.state(step(pos,d)));
            }
            case "IronBarsBlock" -> {
                tickWater(pos,state);
                yield direction<2?state:bool(state,FeaturePredicates.direction(direction),
                        connectsSolid(neighbor,direction^1)||facts.shape(neighbor).equals("IronBarsBlock")
                                ||walls.contains(FeatureFacts.block(neighbor)));
            }
            case "FenceBlock" -> {
                tickWater(pos,state);
                yield direction<2?state:bool(state,FeaturePredicates.direction(direction),
                        connectsSolid(neighbor,direction^1)||sameFence(state,neighbor)||gateAcross(neighbor,direction));
            }
            case "FenceGateBlock" -> direction<2||alongX(clockwise(facing(state)))!=alongX(direction)?state
                    :bool(state,"in_wall",walls.contains(FeatureFacts.block(neighbor))
                            ||walls.contains(FeatureFacts.block(world.state(step(pos,direction^1)))));
            case "WallBlock" -> wall(pos,state,direction,neighbor);
            case "RedstoneWireBlock","TripWireBlock","ObserverBlock","ComparatorBlock","RepeaterBlock" ->
                    StockTemplateCircuits.update(world,pos,state,direction,neighbor,shape);
            case "ChestBlock","CopperChestBlock" -> {
                tickWater(pos,state);
                int joined=direction<2?state:chest(state,direction,neighbor);
                if(shape.equals("CopperChestBlock")&&!is(joined,"type","single")&&chestSide(joined)==direction
                        &&copper.contains(FeatureFacts.block(neighbor))&&FeatureFacts.property(neighbor,"type","single")>=0) {
                    int other=SurfaceAssets.state(FeatureFacts.block(neighbor));
                    other=FeatureFacts.property(other,"type",is(joined,"type","left")?"left":"right");
                    other=FeatureFacts.property(other,"facing",FeaturePredicates.direction(facing(joined)));
                    yield bool(other,"waterlogged",is(joined,"waterlogged","true"));
                }
                yield joined;
            }
            case "BellBlock" -> bell(pos,state,direction,neighbor);
            case "NetherPortalBlock" -> StockPortalTopology.update(predicates,world,pos,state,direction,neighbor);
            case "NoteBlock" -> StockNoteInstruments.update(world,pos,state,direction);
            case "DoorBlock" -> door(pos,state,direction,neighbor);
            case "AbstractBedBlock" -> bed(state,direction,neighbor);
            case "BaseTorchBlock","FlowerPotBlock","BannerBlock","BasePressurePlateBlock","CakeBlock","CandleCakeBlock" ->
                    supported(pos,state,direction==0);
            case "WallTorchBlock","RedstoneWallTorchBlock","TripWireHookBlock","WallBannerBlock" ->
                    supported(pos,state,(direction^1)==facing(state));
            case "PistonHeadBlock" -> supported(pos,state,is(state,"facing",FeaturePredicates.direction(direction^1)));
            case "LadderBlock","StandingSignBlock","CeilingHangingSignBlock","WallSignBlock","WallHangingSignBlock" -> {
                boolean toward=switch(shape) {
                    case "StandingSignBlock" -> direction==0;
                    case "CeilingHangingSignBlock" -> direction==1;
                    case "WallHangingSignBlock" -> direction>=2&&alongX(direction)==alongX(clockwise(facing(state)));
                    default -> (direction^1)==facing(state);
                };
                int result=supported(pos,state,toward);
                if(result==state) tickWater(pos,state);
                yield result;
            }
            case "LanternBlock" -> {
                tickWater(pos,state);
                yield supported(pos,state,direction==(is(state,"hanging","true")?1:0));
            }
            case "FaceAttachedHorizontalDirectionalBlock" -> {
                int support=is(state,"face","ceiling")?1:is(state,"face","floor")?0:facing(state)^1;
                yield supported(pos,state,direction==support);
            }
            case "BlockBehaviour" -> state;
            default -> {
                if(strict) throw new UnsupportedOperationException("tree neighbor shape not yet ported: "+shape);
                yield state;
            }
        };
    }

    private int supported(Pos pos,int state,boolean towardSupport) {
        return towardSupport&&!predicates.survives(world,pos,state)?FeatureRegion.AIR:state;
    }

    private int door(Pos pos,int state,int direction,int neighbor) {
        boolean lower=is(state,"half","lower");
        if(direction>=2||lower!=(direction==1)) return supported(pos,state,lower&&direction==0);
        return doorHalf(lower,neighbor,facts.shape(neighbor).equals("DoorBlock"));
    }

    static int doorHalf(boolean lower,int neighbor,boolean door){
        if(door&&is(neighbor,"half","lower")!=lower)
            return FeatureFacts.property(neighbor,"half",lower?"lower":"upper");
        return FeatureRegion.AIR;
    }

    private int bell(Pos pos,int state,int direction,int neighbor) {
        int facing=facing(state);
        int support=is(state,"attachment","floor")?0:is(state,"attachment","ceiling")?1:facing;
        boolean both=is(state,"attachment","double_wall");
        if(direction==support&&!both&&!predicates.survives(world,pos,state))return FeatureRegion.AIR;
        if(direction<2||alongX(direction)!=alongX(facing))return state;
        if(both&&!facts.sturdy(neighbor,direction)) {
            int single=FeatureFacts.property(state,"attachment","single_wall");
            return FeatureFacts.property(single,"facing",FeaturePredicates.direction(direction^1));
        }
        if(is(state,"attachment","single_wall")&&direction==(support^1)&&facts.sturdy(neighbor,facing))
            return FeatureFacts.property(state,"attachment","double_wall");
        return state;
    }

    private static int bed(int state,int direction,int neighbor) {
        boolean foot=is(state,"part","foot");
        int toward=foot?facing(state):facing(state)^1;
        if(toward!=direction) return state;
        if(FeatureFacts.blockId(neighbor)==FeatureFacts.blockId(state)&&is(neighbor,"part","foot")!=foot)
            return bool(state,"occupied",is(neighbor,"occupied","true"));
        return FeatureRegion.AIR;
    }

    private void tickWater(Pos pos,int state) {
        if(is(state,"waterlogged","true")) world.schedule(true,1,pos,0);
    }

    private int wall(Pos pos,int state,int direction,int neighbor) {
        tickWater(pos,state);
        if(direction==0) return state;
        Pos abovePos=step(pos,1);
        int above=direction==1?neighbor:world.state(abovePos);
        int cover=StockVerticalFaces.wallMask(facts,above,abovePos);
        int result=state;
        for(int i=0;i<WALL_SIDES.length;i++) {
            int side=WALL_SIDES[i];
            String key=FeaturePredicates.direction(side);
            boolean joined=side==direction
                    ?walls.contains(FeatureFacts.block(neighbor))||connectsSolid(neighbor,direction^1)
                        ||facts.shape(neighbor).equals("IronBarsBlock")||gateAcross(neighbor,direction)
                    :!is(state,key,"none");
            result=FeatureFacts.property(result,key,!joined?"none":(cover&(2<<i))!=0?"tall":"low");
        }
        boolean north=is(result,"north","none"),south=is(result,"south","none");
        boolean east=is(result,"east","none"),west=is(result,"west","none");
        boolean post=facts.shape(above).equals("WallBlock")&&is(above,"up","true")
                ||north&&south&&east&&west||north!=south||east!=west;
        if(!post) {
            boolean tall=is(result,"north","tall")&&is(result,"south","tall")
                    ||is(result,"east","tall")&&is(result,"west","tall");
            post=!tall&&(wallPosts.contains(FeatureFacts.block(above))||(cover&1)!=0);
        }
        return bool(result,"up",post);
    }

    private boolean connectsSolid(int state,int face) {
        String name=FeatureFacts.block(state);
        return !facts.shape(state).equals("LeavesBlock")&&!shulkers.contains(name)&&!name.endsWith("shulker_box")
                &&!name.equals("minecraft:moving_piston")&&!NO_JOIN.contains(name)&&facts.sturdy(state,face);
    }

    private boolean sameFence(int state,int neighbor) {
        String block=FeatureFacts.block(neighbor);
        return fences.contains(block)&&wooden.contains(block)==wooden.contains(FeatureFacts.block(state));
    }

    private boolean gateAcross(int state,int direction) {
        return facts.shape(state).equals("FenceGateBlock")&&alongX(facing(state))==alongX(clockwise(direction^1));
    }

    private int chest(int state,int direction,int neighbor) {
        String block=FeatureFacts.block(state),other=FeatureFacts.block(neighbor);
        boolean connects=copper.contains(block)
                ?copper.contains(other)&&FeatureFacts.property(neighbor,"type","single")>=0:block.equals(other);
        if(connects) {
            if(is(state,"type","single")&&!is(neighbor,"type","single")
                    &&facing(state)==facing(neighbor)&&chestSide(neighbor)==(direction^1))
                return FeatureFacts.property(state,"type",is(neighbor,"type","left")?"right":"left");
        } else if(chestSide(state)==direction) return FeatureFacts.property(state,"type","single");
        return state;
    }

    private static int chestSide(int state) {
        int turn=clockwise(facing(state));
        return is(state,"type","left")?turn:turn^1;
    }

    static boolean stair(int state){return FeatureFacts.block(state).endsWith("_stairs");}

    /** A negative neighbor is outside the caller's owned region; never guess a corner there. */
    static int stairs(int state,IntUnaryOperator neighbor) {
        int direction=facing(state);
        for(int pass=0;pass<2;pass++){
            boolean outer=pass==0;
            int other=neighbor.applyAsInt(outer?direction:direction^1);
            if(other<0)return -1;
            if(!stairsWithSameHalf(state,other))continue;
            int turn=facing(other);
            if(alongX(turn)==alongX(direction))continue;
            int side=neighbor.applyAsInt(outer?turn^1:turn);
            if(side<0)return -1;
            if(stairsWithSameHalf(state,side)&&facing(side)==direction)continue;
            boolean left=turn==(clockwise(direction)^1);
            String corner=outer?(left?"outer_left":"outer_right"):(left?"inner_left":"inner_right");
            return FeatureFacts.property(state,"shape",corner);
        }
        return FeatureFacts.property(state,"shape","straight");
    }

    private static boolean stairsWithSameHalf(int state,int other){
        return stair(other)&&is(state,"half","top")==is(other,"half","top");
    }

    private static Pos step(Pos pos,int d) {
        return NetherDecoration.moved(pos,NetherDecoration.SIDES[d]);
    }
    private static int bool(int state,String key,boolean value) {
        return FeatureFacts.property(state,key,Boolean.toString(value));
    }
    private static boolean is(int state,String key,String value) {
        return FeatureFacts.property(state,key,value)==state;
    }
    private static int facing(int state) {
        for(int d=2;d<6;d++) if(is(state,"facing",FeaturePredicates.direction(d))) return d;
        throw new IllegalArgumentException("missing horizontal facing on "+FeatureFacts.block(state));
    }
    private static boolean alongX(int direction) { return direction>=4; }
    private static int clockwise(int direction) {
        return switch(direction) {
            case 2->5; case 5->3; case 3->4; case 4->2;
            default->throw new IllegalArgumentException("expected horizontal direction");
        };
    }
}
