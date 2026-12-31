package calcite.runtime;

import java.util.UUID;
import java.util.function.Function;

/** Ordinary stock non-scaring TemptGoal's full selector pass.
 * Pig food and carrot-on-a-stick goals have separate clocks and equal priority. */
final class ResidentTemptGoal {
    enum Kind { STICK,FOOD }
    record Pass(UUID player,boolean stopped,boolean changed) {}
    private final boolean pig;
    private Kind running;
    private UUID player;
    private int stickCalm,foodCalm;
    ResidentTemptGoal(boolean pig){this.pig=pig;}
    UUID player(){return player;}
    Kind running(){return running;}
    record View(Kind running,UUID player,int foodCalm,int stickCalm){}
    View view(){return new View(running,player,foodCalm,stickCalm);}
    ResidentTemptGoal copy(){
        var goal=new ResidentTemptGoal(pig);goal.restore(this);return goal;
    }
    void restore(ResidentTemptGoal other){
        if(pig!=other.pig)throw new IllegalArgumentException("different stock tempt goals");
        running=other.running;player=other.player;foodCalm=other.foodCalm;stickCalm=other.stickCalm;
    }
    void stop(){
        if(running==Kind.STICK)stickCalm=50;
        else if(running==Kind.FOOD)foodCalm=50;
        player=null;running=null;
    }
    private boolean tryStart(Kind kind,Function<Kind,UUID> nearest){
        if(kind==Kind.STICK&&stickCalm>0){stickCalm--;return false;}
        if(kind==Kind.FOOD&&foodCalm>0){foodCalm--;return false;}
        UUID next=nearest.apply(kind);
        if(next==null)return false;
        running=kind;player=next;return true;
    }
    Pass full(Function<Kind,UUID> nearest){
        UUID before=player;boolean stopped=false;
        // GoalSelector.stop_pass runs first. A non-scaring continuation
        // repeats canUse's nearest query, and can select a different player.
        if(running!=null){
            UUID next=nearest.apply(running);
            if(next==null){stop();stopped=true;}
            else player=next;
        }
        // The associated goal may also be tried in this full start pass,
        // decrementing the new cooldown once. A running equal-priority goal
        // owns both controls so skips the other goal's try (including clock).
        if(running==null&&!(pig&&tryStart(Kind.STICK,nearest)))tryStart(Kind.FOOD,nearest);
        return new Pass(player,stopped,!java.util.Objects.equals(before,player));
    }
}
