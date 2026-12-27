package calcite.runtime;

import calcite.game.PlayerStatus;
import java.io.IOException;
import java.util.List;
import java.util.UUID;

/** Per-live-player native record_criteria cache for actual stock vitals.
 * No command, new holder selection, plugin or replay interface. */
final class StockPassiveScoreCriteria {
    // Native order, with armor only when the real ordinary stock
    // equipment/base owner can prove its effective value.
    static final int HEALTH=0,FOOD=1,AIR=2,ARMOR=3,XP=4,LEVEL=5,COUNT=6;
    private static final String[] CRITERIA={"health","food","air","armor","xp","level"};
    static String criterion(int index){return CRITERIA[index];}
    static boolean supported(String criterion){
        return switch(criterion){case "health","food","air","armor","xp","level"->true;default->false;};
    }
    record Sample(int mask,float health,int food,int air,int armor,int xp,int level){
        boolean changed(int index){return (mask&(1<<index))!=0;}
        int value(int index){
            return switch(index){
                case HEALTH->(int)Math.ceil((double)health);
                case FOOD->food;case AIR->air;case ARMOR->armor;case XP->xp;case LEVEL->level;
                default->throw new IllegalArgumentException("unsupported passive criterion");
            };
        }
    }
    private PlayerStatus observed;
    private float health;
    private int food,air,armor,xp,level;
    private boolean armorRefused;

    boolean inspectArmor(PlayerStatus status){return status!=observed||!armorRefused;}
    List<byte[]> observe(StockScoreboardCommands board,UUID id,String name,PlayerStatus status)throws IOException{
        return observe(board,id,name,status,StockPassiveArmor.UNKNOWN);
    }
    List<byte[]> observe(StockScoreboardCommands board,UUID id,String name,PlayerStatus status,int nextArmor)throws IOException{
        // The actual entity metadata's f32 health + absorption, before
        // the native ceil/saturating i32 conversion. Equal rounded scores
        // can still be a changed *raw* observation.
        float nextHealth=status.health()+status.absorption();
        int nextFood=status.food(),nextAir=status.air();
        var experience=status.experience();
        int nextXp=experience.total(),nextLevel=experience.level();
        boolean newBody=status!=observed;
        // Native modifiers have historical remove/replace behavior. Once
        // unsupported equipment/base was observed, later plain gear alone
        // can't prove the unmodeled total on that same actual body.
        boolean nextRefused=nextArmor==StockPassiveArmor.UNKNOWN||(!newBody&&armorRefused);
        int mask;
        if(newBody)mask=(1<<COUNT)-1; // first actual body or replaced status
        else{
            mask=0;
            if(nextHealth!=health)mask|=1<<HEALTH;
            if(nextFood!=food)mask|=1<<FOOD;
            if(nextAir!=air)mask|=1<<AIR;
            if(nextArmor!=armor)mask|=1<<ARMOR;
            if(nextXp!=xp)mask|=1<<XP;
            if(nextLevel!=level)mask|=1<<LEVEL;
        }
        if(nextRefused)mask&=~(1<<ARMOR);
        if(mask==0){armorRefused=nextRefused;return List.of();}
        var packets=board.recordPassive(id,name,new Sample(mask,nextHealth,nextFood,nextAir,nextArmor,nextXp,nextLevel));
        // Native records values even when there is no matching objective.
        // Java's stronger durability fence commits the observation only
        // once the real owner accepts the staged scoreboard cut.
        observed=status;health=nextHealth;food=nextFood;air=nextAir;armor=nextArmor;
        armorRefused=nextRefused;xp=nextXp;level=nextLevel;
        return packets;
    }
}
