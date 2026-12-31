package calcite.runtime;

import calcite.world.WorldgenRandom;
import java.util.UUID;

/** Native FollowParent owns no MOVE/LOOK controls. The lower Stroll
 * selector and both actual path requests share one Navigation lifetime. */
record StockFollowParent(StockPigStroll.State stroll,UUID parent,int recalc,long requests,int eatRemaining,boolean eating) {
    static StockFollowParent initial(WorldgenRandom.Legacy.State random){
        return new StockFollowParent(StockPigStroll.State.initial(random),null,0,0,0,false);
    }
    /** Native young sheep EatBlock owns MOVE/LOOK/JUMP but not the
     * parent goal's flags. CAN_USE and START precede all goal ticks;
     * its later TICK follows the already-started parent's path request. */
    static final class Eat implements StockPigStroll.Priority {
        int remaining;boolean running,started,goalTick;
        final boolean baby;
        final StockSheepTravel.FoodQuery food;
        Eat(StockFollowParent before,boolean baby,StockSheepTravel.FoodQuery food){
            remaining=before.eatRemaining();running=before.eating();this.baby=baby;this.food=food;
        }
        @Override public StockPigStroll.PriorityTurn select(WorldgenRandom.Legacy random){
            if(running&&remaining==0)running=false;
            if(!running&&random.nextInt(baby?25:500)==0){
                var actual=food.at(false);if(actual==null)return null;
                if(actual!=StockSheepEat.Food.NONE){remaining=20;running=true;started=true;}
            }
            return new StockPigStroll.PriorityTurn(running,started);
        }
        StockSheepEat.Food tick(){
            if(!running)return StockSheepEat.Food.NONE;
            remaining=Math.max(0,remaining-1);goalTick=true;
            return remaining==2?food.at(true):StockSheepEat.Food.NONE;
        }
    }
}
