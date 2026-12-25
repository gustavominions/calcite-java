package calcite.world;

import java.util.random.RandomGenerator;

/** Natural zombie pack finalization with a zero local special multiplier and unenchanted equipment. */
public record StockZombieSpawn(boolean baby,boolean leftHanded,double followBonus,Rider rider,String weapon,String head){
    public enum Rider { NONE, NEARBY_CHICKEN, NEW_CHICKEN }

    public static StockZombieSpawn draw(calcite.game.LocalDifficulty local,Boolean packBaby,boolean halloween,RandomGenerator random){
        if(local.base()!=calcite.game.LocalDifficulty.Base.EASY||local.special()!=0F)
            throw new IllegalArgumentException("only stock Easy zero-special finalization supported");
        return draw(packBaby,halloween,random);
    }

    public static StockZombieSpawn draw(Boolean packBaby,boolean halloween,RandomGenerator random){
        var mob=StockMobSpawn.draw(random);
        random.nextFloat(); // pickup still draws at zero difficulty multiplier
        boolean baby=packBaby==null?random.nextFloat()<.05F:packBaby;
        Rider rider=Rider.NONE;
        if(baby){
            if(random.nextFloat()<.05F)rider=Rider.NEARBY_CHICKEN;
            else if(random.nextFloat()<.05F)rider=Rider.NEW_CHICKEN;
        }
        random.nextFloat(); // doors
        random.nextFloat(); // armor
        String weapon=null,head=null;
        if(random.nextFloat()<.01F){
            weapon=switch(random.nextInt(6)){case 0->"minecraft:iron_sword";case 1->"minecraft:iron_spear";default->"minecraft:iron_shovel";};
            random.nextFloat(); // enchanting is tested when the slot is occupied
        }
        if(halloween&&random.nextFloat()<.25F)
            head=random.nextFloat()<.1F?"minecraft:jack_o_lantern":"minecraft:carved_pumpkin";
        return new StockZombieSpawn(baby,mob.leftHanded(),mob.followBonus(),rider,weapon,head);
    }
}
