package calcite.runtime;

import calcite.game.PlayerInventory.Equipment;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.world.StockItemData;
import static calcite.runtime.LiveCombatEnchantments.level;

/** Stock damage_protection effects by the enchantment's slot group, not its supported item tag. */
record ResidentProtection(int general,int fire,int projectile,int fall) {
    private static final Equipment[] ARMOR={Equipment.FEET,Equipment.LEGS,Equipment.CHEST,Equipment.HEAD,Equipment.BODY};

    static ResidentProtection read(CompoundTag mob) {
        if(!(mob.children().get("equipment") instanceof CompoundTag gear))return null;
        int general=0,fire=0,projectile=0,fall=0;
        for(var slot:ARMOR) {
            if(!(gear.children().get(slot.saveKey()) instanceof CompoundTag raw))continue;
            var stack=StockItemData.savedMobEnchantmentItem(raw);
            general+=level(stack,"protection");
            fire+=2*level(stack,"fire_protection");
            projectile+=2*level(stack,"projectile_protection");
            fall+=3*level(stack,"feather_falling");
        }
        return (general|fire|projectile|fall)==0?null:new ResidentProtection(general,fire,projectile,fall);
    }

    int points(LiveResidentMobs.HitKind kind) {
        return general+(kind.fireball()||kind==LiveResidentMobs.HitKind.ON_FIRE||kind==LiveResidentMobs.HitKind.HOT_FLOOR?fire:0)
                +(kind.thrown()?projectile:0)+(kind==LiveResidentMobs.HitKind.FALL?fall:0);
    }
}
