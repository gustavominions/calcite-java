package calcite.runtime;

import calcite.game.Vec3;
import calcite.world.WorldgenRandom;

/** Ordinary sheep owns the higher-priority EatBlock on the same actual
 * body RNG/selector as Stroll and Look. A start interrupts the lower
 * MOVE/LOOK goals and stops the real path; it never guesses a failed
 * lower search or restarts an already partially observed body. */
record StockSheepTravel(StockPigStroll.State stroll,int remaining,boolean running) {
    static StockSheepTravel initial(WorldgenRandom.Legacy.State random){
        return new StockSheepTravel(StockPigStroll.State.initial(random),0,false);
    }
    interface FoodQuery { StockSheepEat.Food at(boolean meal); }
    record Turn(StockPigStroll.Turn stroll,int remaining,boolean running,boolean started,
                boolean goalTick,StockSheepEat.Food meal){}
    private static final class Eat implements StockPigStroll.Priority{
        int remaining;boolean running,started,goalTick;
        StockSheepEat.Food meal=StockSheepEat.Food.NONE;
        final FoodQuery food;
        Eat(StockSheepTravel before,FoodQuery food){
            remaining=before.remaining();running=before.running();this.food=food;
        }
        public StockPigStroll.PriorityTurn select(WorldgenRandom.Legacy random){
            if(running&&remaining==0)running=false;
            if(!running&&random.nextInt(500)==0){
                var actual=food.at(false);if(actual==null)return null;
                if(actual!=StockSheepEat.Food.NONE){running=true;started=true;remaining=20;}
            }
            if(running){
                remaining=Math.max(0,remaining-1);goalTick=true;
                if(remaining==2){meal=food.at(true);if(meal==null)return null;}
            }
            return new StockPigStroll.PriorityTurn(running,started);
        }
    }
    static Turn step(StockSheepTravel before,int id,int tick,int noAction,ResidentIdleAmbient.Kind voice,
                     Vec3 at,boolean silent,StockDryStroll.Search search,FoodQuery food){
        var eat=new Eat(before,food);
        var stroll=StockPigStroll.step(before.stroll(),id,tick,noAction,voice,at,silent,1F,search,eat);
        if(stroll==null)return null;
        return new Turn(stroll,eat.remaining,eat.running,eat.started,eat.goalTick,eat.meal);
    }
}
