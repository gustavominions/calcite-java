package calcite.runtime;

import calcite.game.Aabb;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.world.StockItemData;
import calcite.wire.StockItemUseData;

/** Mob.melee_reaches for the unmounted stock resident. */
record ResidentMeleeReach(double minimum,double maximum) {
    static final ResidentMeleeReach DEFAULT=new ResidentMeleeReach(0,Math.sqrt((double)2.04F)-(double).6F);

    static ResidentMeleeReach from(CompoundTag mob){
        if(mob.children().get("equipment") instanceof CompoundTag gear
                &&gear.children().get("mainhand") instanceof CompoundTag item){
            var range=StockItemData.savedMeleeRange(item);
            if(range!=null)return of(range);
        }
        return DEFAULT;
    }

    static ResidentMeleeReach of(StockItemUseData.Range range){
        return new ResidentMeleeReach(range.minReach()*range.mobFactor(),range.maxReach()*range.mobFactor());
    }

    boolean meets(Aabb body,Aabb target){
        return meets(body,target,maximum)&&(minimum<=0||!meets(body,target,minimum));
    }
    private static boolean meets(Aabb b,Aabb target,double r){
        return b.minX()-r<target.maxX()&&b.maxX()+r>target.minX()
                &&b.minY()<target.maxY()&&b.maxY()>target.minY()
                &&b.minZ()-r<target.maxZ()&&b.maxZ()+r>target.minZ();
    }
}
