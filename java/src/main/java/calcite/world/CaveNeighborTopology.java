package calcite.world;

import calcite.world.FeatureRegion.Pos;

final class CaveNeighborTopology {
    private static final int DOWN=0,UP=1,WATER=1;
    private static final String DRAG="minecraft:enables_bubble_column_drag_down",PUSH="minecraft:enables_bubble_column_push_up";

    private CaveNeighborTopology() {}

    static boolean handles(String shape) {
        return switch(shape) {
            case "SpeleothemBlock","PotentSulfurBlock","LiquidBlock","FallingBlock","BrushableBlock","ConcretePowderBlock" -> true;
            default -> false;
        };
    }

    static int update(String shape,FeaturePredicates predicates,FeatureRegion world,Pos pos,int state,int direction,int neighbor) {
        var facts=world.facts();
        return switch(shape) {
            case "SpeleothemBlock" -> speleothem(predicates,world,pos,state,direction);
            case "PotentSulfurBlock" -> sulfur(predicates,world,pos,state);
            case "LiquidBlock" -> {
                if(facts.fluidSource(state)||facts.fluidSource(neighbor))world.schedule(true,facts.fluid(state),pos,0);
                if(direction==DOWN&&waterSource(facts,state)&&facts.fluidAmount(state)==8
                        &&(predicates.member(neighbor,DRAG)||predicates.member(neighbor,PUSH)))blockTick(world,pos,state);
                yield state;
            }
            case "FallingBlock","BrushableBlock" -> {
                blockTick(world,pos,state);
                yield state;
            }
            case "ConcretePowderBlock" -> {
                for(int d=UP;d<6;d++) {
                    int side=world.state(NetherDecoration.moved(pos,NetherDecoration.SIDES[d]));
                    if(facts.fluid(side)==WATER&&!facts.sturdy(side,d^1)) {
                        String powder=FeatureFacts.block(state);
                        yield SurfaceAssets.state(powder.substring(0,powder.length()-"_powder".length()));
                    }
                }
                blockTick(world,pos,state);
                yield state;
            }
            default -> throw new IllegalArgumentException("not a cave neighbor shape: "+shape);
        };
    }

    private static int speleothem(FeaturePredicates predicates,FeatureRegion world,Pos pos,int state,int direction) {
        if(value(state,"waterlogged","true"))world.schedule(true,WATER,pos,0);
        if(direction!=UP&&direction!=DOWN)return state;
        int tip=value(state,"vertical_direction","down")?DOWN:UP,base=tip^1;
        int block=FeatureFacts.blockId(state);
        if(tip==DOWN&&world.hasBlockTick(block,pos))return state;
        if(direction==base&&!predicates.survives(world,pos,state)) {
            blockTick(world,pos,state);
            return state;
        }
        int y=tip==UP?1:-1;
        int front=world.state(pos.move(0,y,0));
        String thick;
        if(toward(predicates,front,base)&&FeatureFacts.blockId(front)==block)
            thick=value(state,"thickness","tip_merge")||value(front,"thickness","tip_merge")?"tip_merge":"tip";
        else if(!toward(predicates,front,tip))thick="tip";
        else if(value(front,"thickness","tip")||value(front,"thickness","tip_merge"))thick="frustum";
        else thick=toward(predicates,world.state(pos.move(0,-y,0)),tip)?"middle":"base";
        return FeatureFacts.property(state,"thickness",thick);
    }

    private static boolean toward(FeaturePredicates predicates,int state,int direction) {
        return predicates.member(state,"minecraft:speleothems")
                &&value(state,"vertical_direction",FeaturePredicates.direction(direction));
    }

    private static int sulfur(FeaturePredicates predicates,FeatureRegion world,Pos pos,int state) {
        var facts=world.facts();
        String property="potent_sulfur_state";
        if(!waterSource(facts,world.state(pos.move(0,1,0))))return FeatureFacts.property(state,property,"dry");
        int below=world.state(pos.move(0,-1,0));
        if(facts.fluid(below)==0||facts.fluidSource(below)) {
            if(predicates.member(below,"minecraft:causes_continuous_geyser_eruptions"))
                return FeatureFacts.property(state,property,"continuous");
            if(predicates.member(below,"minecraft:causes_periodic_geyser_eruptions")) {
                if(value(state,property,"erupting"))return state;
                if(!value(state,property,"dormant"))world.resetSulfurCountdown(pos);
                return FeatureFacts.property(state,property,"dormant");
            }
        }
        return FeatureFacts.property(state,property,"wet");
    }

    private static boolean waterSource(FeatureFacts facts,int state) { return facts.fluid(state)==WATER&&facts.fluidSource(state); }
    private static boolean value(int state,String property,String value) { return FeatureFacts.property(state,property,value)==state; }
    private static void blockTick(FeatureRegion world,Pos pos,int state) { world.schedule(false,FeatureFacts.blockId(state),pos,0); }
}
