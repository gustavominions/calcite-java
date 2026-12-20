package calcite.world;

import calcite.world.FeatureRegion.Pos;
import java.util.Arrays;

/** The neighbor shape step of stock template circuits, not their live power simulation. */
final class StockTemplateCircuits {
    private static final int[] SIDES={2,5,3,4};
    // signal_source_classes, excluding BlockBehaviour, in the 26.4.1 block registry
    private static final int[] SOURCES={137,246,306,307,309,310,311,312,313,314,315,316,317,318,319,
            322,323,324,336,352,456,499,500,501,502,503,504,505,506,507,508,509,527,528,529,530,531,532,
            744,945,987,988,997,998,1010,1038,1039,1141,1142,1238,1239,1240,1241,1242,1243,1244,1245};
    private StockTemplateCircuits() {}

    static int update(FeatureRegion world,Pos pos,int state,int d,int neighbor,String shape) {
        return switch(shape) {
            case "RedstoneWireBlock" -> wire(world,pos,state,d,neighbor);
            case "TripWireBlock" -> tripwire(state,d,neighbor);
            case "ObserverBlock" -> {
                if(is(state,"facing",FeaturePredicates.direction(d))&&!is(state,"powered","true"))
                    world.schedule(false,FeatureFacts.blockId(state),pos,0);
                yield state;
            }
            case "RepeaterBlock" -> repeater(world,pos,state,d,neighbor);
            case "ComparatorBlock" -> d==0&&!world.facts().sturdyRigid(neighbor,1)?FeatureRegion.AIR:state;
            default -> state;
        };
    }

    private static int repeater(FeatureRegion world,Pos pos,int state,int d,int neighbor) {
        if(d==0&&!world.facts().sturdyRigid(neighbor,1))return FeatureRegion.AIR;
        boolean eastWest=is(state,"facing","east")||is(state,"facing","west");
        if(d>=2&&(d>=4)==eastWest)return state;
        int side=is(state,"facing","north")?5:is(state,"facing","east")?3:is(state,"facing","south")?4:2;
        boolean right=diodePowers(world,pos,side),left=diodePowers(world,pos,side^1);
        return FeatureFacts.property(state,"locked",Boolean.toString(right||left));
    }

    private static boolean diodePowers(FeatureRegion world,Pos pos,int side) {
        Pos at=step(pos,side);int state=world.state(at);
        if(!is(state,"powered","true")||!is(state,"facing",FeaturePredicates.direction(side)))return false;
        return switch(FeatureFacts.block(state)) {
            case "minecraft:repeater" -> true;
            case "minecraft:comparator" -> world.comparatorOutput(at)>0;
            default -> false;
        };
    }

    private static int tripwire(int state,int d,int neighbor) {
        if(d<2) return state;
        boolean connected=FeatureFacts.block(neighbor).equals("minecraft:tripwire_hook")
                ?is(neighbor,"facing",FeaturePredicates.direction(d^1)):sameBlock(state,neighbor);
        return FeatureFacts.property(state,FeaturePredicates.direction(d),Boolean.toString(connected));
    }

    private static int wire(FeatureRegion world,Pos pos,int state,int d,int neighbor) {
        if(d==0) return holds(world.facts(),neighbor)?state:FeatureRegion.AIR;
        if(d==1) return connections(world,pos,state);
        boolean up=!world.facts().redstoneConductor(world.state(step(pos,1)));
        String side=side(world,pos,d,up);
        boolean was=connected(state,d),cross=true;
        for(int direction:SIDES) cross&=connected(state,direction);
        if((!side.equals("none"))==was&&!cross) return toward(state,d,side);
        for(int direction:SIDES) state=toward(state,direction,"side");
        return connections(world,pos,toward(state,d,side));
    }

    private static int connections(FeatureRegion world,Pos pos,int state) {
        boolean wasDot=true,up=!world.facts().redstoneConductor(world.state(step(pos,1)));
        int result=state;
        for(int direction:SIDES) {
            wasDot&=!connected(state,direction);
            result=toward(result,direction,side(world,pos,direction,up));
        }
        boolean n=connected(result,2),s=connected(result,3),w=connected(result,4),e=connected(result,5);
        if(wasDot&&!n&&!s&&!w&&!e) return result;
        if(!n&&!s) {
            if(!w) result=toward(result,4,"side");
            if(!e) result=toward(result,5,"side");
        }
        if(!e&&!w) {
            if(!n) result=toward(result,2,"side");
            if(!s) result=toward(result,3,"side");
        }
        return result;
    }

    private static String side(FeatureRegion world,Pos pos,int d,boolean up) {
        var facts=world.facts();
        var nextPos=step(pos,d);
        int next=world.state(nextPos);
        if(up&&(facts.shape(next).equals("TrapDoorBlock")||holds(facts,next))
                &&joins(world.state(step(nextPos,1)),-1))
            return facts.sturdy(next,d^1)?"up":"side";
        if(joins(next,d)) return "side";
        if(facts.redstoneConductor(next)||!joins(world.state(step(nextPos,0)),-1)) return "none";
        return "side";
    }

    private static boolean joins(int state,int d) {
        String block=FeatureFacts.block(state);
        return switch(block) {
            case "minecraft:redstone_wire" -> true;
            case "minecraft:repeater" -> d>=0&&(is(state,"facing",FeaturePredicates.direction(d))
                    ||is(state,"facing",FeaturePredicates.direction(d^1)));
            case "minecraft:observer" -> d>=0&&is(state,"facing",FeaturePredicates.direction(d));
            default -> d>=0&&Arrays.binarySearch(SOURCES,FeatureFacts.blockId(state))>=0;
        };
    }

    private static boolean holds(FeatureFacts facts,int state) {
        return !FeatureFacts.block(state).equals("minecraft:moving_piston")
                &&(facts.sturdy(state,1)||FeatureFacts.block(state).equals("minecraft:hopper"));
    }

    private static boolean connected(int state,int d) {
        return !is(state,FeaturePredicates.direction(d),"none");
    }
    private static int toward(int state,int d,String value) {
        return FeatureFacts.property(state,FeaturePredicates.direction(d),value);
    }
    private static boolean is(int state,String property,String value) {
        return FeatureFacts.property(state,property,value)==state;
    }
    private static boolean sameBlock(int a,int b) {
        return FeatureFacts.blockId(a)==FeatureFacts.blockId(b);
    }
    private static Pos step(Pos pos,int d) {
        return NetherDecoration.moved(pos,NetherDecoration.SIDES[d]);
    }
}
