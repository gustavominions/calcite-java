package calcite.runtime;

import calcite.game.PlayerInventory.Equipment;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlayEquipmentPackets.Slot;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.*;
import calcite.world.WorldgenRandom;
import java.util.List;
import java.util.ArrayList;

/** Ordinary Mob.dropCustomDeathLoot, followed by getBaseExperienceReward. */
final class ResidentDeathEquipment {
    record Plan(List<Slot> kept,List<Slot> dropped,int reward,long before,WorldgenRandom.Legacy random,WorldgenRandom.Legacy.State witness){
        Plan(List<Slot> kept,List<Slot> dropped,int reward,long before,WorldgenRandom.Legacy random){this(kept,dropped,reward,before,random,null);}
        Plan withWitness(WorldgenRandom.Legacy.State state){return new Plan(kept,dropped,reward,before,random,state);}
    }
    static Plan roll(List<Slot> worn,Tag chances,String species,boolean baby,boolean jockey,boolean credited,long before,WorldgenRandom.Legacy random){
        return roll(worn,chances,species,baby,jockey,credited,0,before,random);
    }
    static Plan roll(List<Slot> worn,Tag chances,String species,boolean baby,boolean jockey,boolean credited,int looting,long before,WorldgenRandom.Legacy random){
        var kept=new ArrayList<Slot>();var dropped=new ArrayList<Slot>();
        boolean monster=species.equals("minecraft:zombie")||species.equals("minecraft:blaze");
        for(var s:worn){
            var item=s.stack();float chance=chance(chances,s.kind());boolean preserve=chance>1F;
            if(chance==0||LiveCombatEnchantments.level(item,"vanishing_curse")>0||(!credited&&!preserve)||!(random.nextFloat()<adjustedChance(chance,looting))){
                kept.add(s);continue;
            }
            if(!preserve){
                var codec=ScalarItemStacks.builtin();
                if(codec.effective(item,Component.MAX_DAMAGE) instanceof NumberValue max&&codec.effective(item,Component.UNBREAKABLE)==null
                        &&codec.effective(item,Component.DAMAGE)!=null){
                    int inner=random.nextInt(Math.max(1,max.value()-3));
                    int wear=Math.clamp(max.value()-random.nextInt(1+inner),0,max.value());
                    var patch=new ArrayList<>(item.patch());
                    patch.removeIf(c->c.component()==Component.DAMAGE);patch.add(new Change(Component.DAMAGE,new NumberValue(wear)));
                    item=new Stack(item.item(),item.count(),patch);
                }
            }
            dropped.add(new Slot(s.kind(),item));
        }
        int reward=0;
        if(credited&&(monster||!baby)){
            if(monster){
                reward=species.equals("minecraft:blaze")?10:baby?12:5;
                for(var s:kept)if(s.kind()!=Equipment.SADDLE&&chance(chances,s.kind())<=1F)reward+=1+random.nextInt(3);
            }else reward=jockey?10:1+random.nextInt(3);
        }
        return new Plan(List.copyOf(kept),List.copyOf(dropped),reward,before,random);
    }
    // Stock equipment_drops uses the killer's main hand. Preservation still uses the base chance.
    static float adjustedChance(float base,int looting){
        return base==0||looting<=0?base:base+(.01F+.01F*(looting-1));
    }
    static float chance(Tag chances,Equipment slot){
        if(chances instanceof CompoundTag c){
            var n=SavedPlayerPosition.number(c.children().get(slot.saveKey()));
            if(n!=null&&n.floatValue()>=0)return n.floatValue();
        }
        return .085F;
    }
    private ResidentDeathEquipment(){}
}
