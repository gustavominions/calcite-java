package calcite.world;

import calcite.world.FeatureRegion.Pos;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Stock template edge traversal for stairs, fences, gates, panes and chest joins. */
final class StockTemplateJoins {
    private static final int[] UPDATE_ORDER={4,5,2,3,0,1};
    private static final Comparator<Pos> X=Comparator.comparingInt(Pos::x);
    private static final Comparator<Pos> Y=Comparator.comparingInt(Pos::y);
    private static final Comparator<Pos> Z=Comparator.comparingInt(Pos::z);
    private static final Set<String> NO_JOIN=Set.of("minecraft:barrier","minecraft:carved_pumpkin",
            "minecraft:jack_o_lantern","minecraft:melon","minecraft:pumpkin");
    private final FeatureRegion world;
    private final FeatureFacts facts;
    private final int flags;
    private final List<Pos> positions=new ArrayList<>();
    private final Set<Pos> occupied=new HashSet<>();
    private final Set<String> fences,wooden,walls,copper,shulkers;

    StockTemplateJoins(FeatureRegion world,int flags) {
        this.world=world; this.facts=world.facts(); this.flags=flags&~1;
        fences=tag("fences");wooden=tag("wooden_fences");walls=tag("walls");
        copper=tag("copper_chests");shulkers=tag("shulker_boxes");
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

    private void face(Pos pos,int direction) {
        var other=step(pos,direction);
        int before=world.state(pos),neighbor=world.state(other);
        int placed=update(pos,before,direction,neighbor);
        if(placed!=before) world.set(pos,placed,flags);
        int joined=update(other,neighbor,direction^1,placed);
        if(joined!=neighbor) world.set(other,joined,flags);
    }

    private static boolean handled(String shape) {
        return switch(shape) {
            case "StairBlock","IronBarsBlock","FenceBlock","FenceGateBlock","ChestBlock" -> true;
            default -> false;
        };
    }

    private int update(Pos pos,int state,int direction,int neighbor) {
        String shape=facts.shape(state);
        if(!handled(shape)) return state;
        if(!shape.equals("FenceGateBlock")&&is(state,"waterlogged","true")) world.schedule(true,1,pos,0);
        if(direction<2) return state;
        return switch(shape) {
            case "StairBlock" -> FeatureFacts.property(state,"shape",stairs(pos,state));
            case "IronBarsBlock" -> bool(state,FeaturePredicates.direction(direction),
                    connectsSolid(neighbor,direction^1)||facts.shape(neighbor).equals("IronBarsBlock")
                            ||walls.contains(FeatureFacts.block(neighbor)));
            case "FenceBlock" -> bool(state,FeaturePredicates.direction(direction),
                    connectsSolid(neighbor,direction^1)||sameFence(state,neighbor)||gateAcross(neighbor,direction));
            case "FenceGateBlock" -> alongX(clockwise(facing(state)))!=alongX(direction)?state
                    :bool(state,"in_wall",walls.contains(FeatureFacts.block(neighbor))
                            ||walls.contains(FeatureFacts.block(world.state(step(pos,direction^1)))));
            case "ChestBlock" -> chest(state,direction,neighbor);
            default -> state;
        };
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

    private String stairs(Pos pos,int state) {
        int direction=facing(state),behind=world.state(step(pos,direction));
        if(stairsWithSameHalf(state,behind)) {
            int turn=facing(behind);
            if(alongX(turn)!=alongX(direction)&&takesTurn(pos,state,turn^1))
                return turn==(clockwise(direction)^1)?"outer_left":"outer_right";
        }
        int front=world.state(step(pos,direction^1));
        if(stairsWithSameHalf(state,front)) {
            int turn=facing(front);
            if(alongX(turn)!=alongX(direction)&&takesTurn(pos,state,turn))
                return turn==(clockwise(direction)^1)?"inner_left":"inner_right";
        }
        return "straight";
    }

    private boolean stairsWithSameHalf(int state,int other) {
        return facts.shape(other).equals("StairBlock")&&is(state,"half","top")==is(other,"half","top");
    }

    private boolean takesTurn(Pos pos,int state,int turn) {
        int other=world.state(step(pos,turn));
        return !stairsWithSameHalf(state,other)||facing(state)!=facing(other);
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
