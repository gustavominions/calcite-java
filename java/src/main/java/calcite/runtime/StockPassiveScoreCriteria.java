package calcite.runtime;

import calcite.game.PlayerStatus;
import java.io.IOException;
import java.util.List;
import java.util.UUID;

/** Per-live-player native record_criteria cache for actual stock vitals.
 * No command, new holder selection, plugin or replay interface. */
final class StockPassiveScoreCriteria {
    // Native order; armor between AIR and XP is not represented by the
    // current total-attribute owner, and must not be approximated.
    static final int HEALTH=0,FOOD=1,AIR=2,XP=3,LEVEL=4,COUNT=5;
    private static final String[] CRITERIA={"health","food","air","xp","level"};
    static String criterion(int index){return CRITERIA[index];}
    static boolean supported(String criterion){
        return switch(criterion){case "health","food","air","xp","level"->true;default->false;};
    }
    record Sample(int mask,float health,int food,int air,int xp,int level){
        boolean changed(int index){return (mask&(1<<index))!=0;}
        int value(int index){
            return switch(index){
                case HEALTH->(int)Math.ceil((double)health);
                case FOOD->food;case AIR->air;case XP->xp;case LEVEL->level;
                default->throw new IllegalArgumentException("unsupported passive criterion");
            };
        }
    }
    private PlayerStatus observed;
    private float health;
    private int food,air,xp,level;

    List<byte[]> observe(StockScoreboardCommands board,UUID id,String name,PlayerStatus status)throws IOException{
        // The actual entity metadata's f32 health + absorption, before
        // the native ceil/saturating i32 conversion. Equal rounded scores
        // can still be a changed *raw* observation.
        float nextHealth=status.health()+status.absorption();
        int nextFood=status.food(),nextAir=status.air();
        var experience=status.experience();
        int nextXp=experience.total(),nextLevel=experience.level();
        int mask;
        if(status!=observed)mask=(1<<COUNT)-1; // first actual body or replaced status
        else{
            mask=0;
            if(nextHealth!=health)mask|=1<<HEALTH;
            if(nextFood!=food)mask|=1<<FOOD;
            if(nextAir!=air)mask|=1<<AIR;
            if(nextXp!=xp)mask|=1<<XP;
            if(nextLevel!=level)mask|=1<<LEVEL;
        }
        if(mask==0)return List.of();
        var packets=board.recordPassive(id,name,new Sample(mask,nextHealth,nextFood,nextAir,nextXp,nextLevel));
        // Native records values even when there is no matching objective.
        // Java's stronger durability fence commits the observation only
        // once the real owner accepts the staged scoreboard cut.
        observed=status;health=nextHealth;food=nextFood;air=nextAir;xp=nextXp;level=nextLevel;
        return packets;
    }
}
