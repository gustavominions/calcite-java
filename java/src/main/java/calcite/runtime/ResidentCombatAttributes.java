package calcite.runtime;

import calcite.game.PlayerInventory.Equipment;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.*;
import calcite.wire.StockItemAttributes;
import calcite.world.StockItemData;
import java.util.*;

/** Saved bases, persistent modifiers and stock equipment in the order Living applies them. */
record ResidentCombatAttributes(double follow,double damage,double tempt,Defense beforeGear,Defense equipped,Absorption absorption) {
    record Defense(double armor,double toughness,double resistance,double maxHealth,double burningTime){
        int burning(int ticks){return (int)Math.ceil(ticks*burningTime);}
    }
    double maxHealth(){return equipped.maxHealth();}
    double maxHealthBeforeGear(){return beforeGear.maxHealth();}
    private enum Key {
        FOLLOW("follow_range",0,2048),TEMPT("tempt_range",0,2048),DAMAGE("attack_damage",0,2048),ARMOR("armor",0,30),
        TOUGHNESS("armor_toughness",0,20),RESISTANCE("knockback_resistance",-2,1),HEALTH("max_health",1,1024),ABSORPTION("max_absorption",0,2048),BURNING("burning_time",0,1024);
        final int id;final double min,max;
        Key(String name,double min,double max){id=StockItemAttributes.typeId("minecraft:"+name);this.min=min;this.max=max;}
    }
    private record Modifier(String id,double amount,int op){
        int hash(){
            int split=id.indexOf(':');
            int key=31*id.substring(0,split).hashCode()+id.substring(split+1).hashCode();
            int h=key*0x9e3779b9;return h^(h>>>16);
        }
    }
    // Fastutil's operation maps iterate down the backing table, not in insertion or ID order.
    private static final class Operation {
        Modifier[] rows=new Modifier[32];int size;
        void put(Modifier m){
            int mask=rows.length-1,i=m.hash()&mask;
            while(rows[i]!=null&&!rows[i].id().equals(m.id()))i=(i+1)&mask;
            if(rows[i]!=null){rows[i]=m;return;}
            rows[i]=m;
            if(++size>rows.length*3/4)resize(rows.length*2);
        }
        void resize(int n){
            var old=rows;rows=new Modifier[n];size=0;
            for(int i=old.length-1;i>=0;i--)if(old[i]!=null)put(old[i]);
        }
        void remove(Modifier m){
            int mask=rows.length-1,i=m.hash()&mask;
            while(rows[i]!=null&&!rows[i].id().equals(m.id()))i=(i+1)&mask;
            if(rows[i]==null)return;
            size--;
            for(;;){
                int last=i;i=(i+1)&mask;
                while(rows[i]!=null){
                    int home=rows[i].hash()&mask;
                    if(last<=i?last>=home||home>i:last>=home&&home>i)break;
                    i=(i+1)&mask;
                }
                if(rows[i]==null){rows[last]=null;break;}
                rows[last]=rows[i];
            }
            if(rows.length>32&&size<rows.length*3/16)resize(rows.length/2);
        }
        double apply(double base,int op){
            double value=base;
            for(int i=rows.length-1;i>=0;i--)if(rows[i]!=null){
                double amount=rows[i].amount();
                if(op==0)value+=amount;else if(op==1)value+=base*amount;else value*=1+amount;
            }
            return value;
        }
    }

    private static final class Attribute {
        final Key key;
        double base;
        Operation[] ops;
        HashMap<String,Modifier> byId;
        Attribute(Key key,double base){this.key=key;this.base=base;}
        void put(Modifier mod,boolean equip){
            if(ops==null){ops=new Operation[3];byId=new HashMap<>();}
            var old=byId.put(mod.id(),mod);
            if(equip&&old!=null)ops[old.op()].remove(old);
            if(ops[mod.op()]==null)ops[mod.op()]=new Operation();
            ops[mod.op()].put(mod);
        }
        double value(){
            double x=base;
            if(ops!=null)for(int i=0;i<3;i++)if(ops[i]!=null)x=ops[i].apply(x,i);
            return Double.isNaN(x)||x<key.min?key.min:x>key.max?key.max:x;
        }
    }

    /** Loaded absorption is raw until a hurt or an update to its maximum clamps it. */
    static final class Absorption {
        private static final String KEY="minecraft:max_absorption",EFFECT="minecraft:effect.absorption";
        final Attribute cap=new Attribute(Key.ABSORPTION,0);
        final LinkedHashMap<String,Modifier> permanent=new LinkedHashMap<>();
        ArrayList<Modifier> gear;
        boolean made,dirty,write;
        float amount;
        void equip(){
            if(gear==null)return;
            for(var m:gear){
                cap.put(m,true);permanent.remove(m.id());
            }
            gear=null;made=dirty=write=true;
        }
        void effect(int amp){
            boolean changed=!made;
            if(cap.byId!=null){
                var old=cap.byId.remove(EFFECT);
                if(old!=null){cap.ops[old.op()].remove(old);permanent.remove(EFFECT);changed=true;}
            }
            if(amp>=0){
                var m=new Modifier(EFFECT,4.0*(amp+1),0);
                cap.put(m,true);permanent.put(EFFECT,m);changed=true;
            }
            made=true;
            if(changed)dirty=write=true;
        }
        void keep(){
            if(!dirty)return;
            dirty=false;float most=(float)maximum();
            if(amount>most)amount=most;
        }
        double maximum(){return cap.value();}
        float clamp(float value){return value<0?0:Math.min(value,(float)maximum());}
        void save(Map<String,Tag> fields){
            fields.put("AbsorptionAmount",new FloatTag(amount));
            if(!write)return;
            var attr=new LinkedHashMap<String,Tag>();attr.put("id",new StringTag(KEY));attr.put("base",new DoubleTag(cap.base));
            if(!permanent.isEmpty()){
                var mods=new ArrayList<Tag>();
                for(var m:permanent.values())mods.add(new CompoundTag(Map.of("id",new StringTag(m.id()),
                        "amount",new DoubleTag(m.amount()),"operation",new StringTag(switch(m.op()){
                            case 0->"add_value";case 1->"add_multiplied_base";default->"add_multiplied_total";}))));
                attr.put("modifiers",new ListTag(10,mods));
            }
            boolean found=false;var out=new ArrayList<Tag>();
            if(fields.get("attributes") instanceof ListTag rows)for(var raw:rows.elements()){
                if(raw instanceof CompoundTag row&&row.children().get("id") instanceof StringTag id&&canonical(id.value()).equals(KEY)){
                    if(!found)out.add(new CompoundTag(attr));found=true;
                }else out.add(raw);
            }
            if(!found)out.add(new CompoundTag(attr));
            fields.put("attributes",new ListTag(10,out));
        }
    }

    static ResidentCombatAttributes read(CompoundTag root,boolean blaze){
        return read(root,blaze?"minecraft:blaze":"minecraft:zombie",20);
    }
    static ResidentCombatAttributes read(CompoundTag root,String species,float defaultHealth){
        boolean blaze=species.equals("minecraft:blaze"),zombie=species.equals("minecraft:zombie");
        var follow=new Attribute(Key.FOLLOW,blaze?48:zombie?35:16);
        var damage=new Attribute(Key.DAMAGE,blaze?6:zombie?3:0);
        var tempt=new Attribute(Key.TEMPT,10);
        var armor=new Attribute(Key.ARMOR,zombie?2:0);var tough=new Attribute(Key.TOUGHNESS,0);
        var resistance=new Attribute(Key.RESISTANCE,0);var health=new Attribute(Key.HEALTH,defaultHealth);
        var burning=new Attribute(Key.BURNING,1);
        var raw=SavedPlayerPosition.number(root.children().get("AbsorptionAmount"));
        Absorption abs=null;
        if(raw!=null&&raw.floatValue()!=0||hasAbsorptionEffect(root)){
            abs=new Absorption();abs.amount=raw==null?0:raw.floatValue();
        }
        var attrs=new HashMap<Integer,Attribute>();
        for(var attr:new Attribute[]{follow,armor,tough,resistance,health,burning})attrs.put(attr.key.id,attr);
        if(blaze||zombie)attrs.put(damage.key.id,damage);
        else attrs.put(tempt.key.id,tempt);
        if(root.children().get("attributes") instanceof ListTag list)for(var entry:list.elements()){
            if(!(entry instanceof CompoundTag row)||!(row.children().get("id") instanceof StringTag id))continue;
            int type=StockItemAttributes.typeId(canonical(id.value()));
            var attr=attrs.get(type);
            if(type==Key.ABSORPTION.id){if(abs==null)abs=new Absorption();attr=abs.cap;}
            if(attr==null)continue;
            var fields=row.children();var base=SavedPlayerPosition.number(fields.get("base"));
            if(base==null&&fields.containsKey("base"))continue;
            attr.base=base==null?0:base.doubleValue();
            if(abs!=null&&attr==abs.cap)abs.made=abs.dirty=true;
            if(fields.get("modifiers") instanceof ListTag mods)for(var obj:mods.elements()){
                if(!(obj instanceof CompoundTag m)||!(m.children().get("id") instanceof StringTag key)
                        ||!(m.children().get("operation") instanceof StringTag op))continue;
                var amount=SavedPlayerPosition.number(m.children().get("amount"));
                String mid=canonical(key.value());if(amount==null||mid.startsWith("..:")||!mid.matches("[a-z0-9_.-]+:[a-z0-9_./-]*"))continue;
                int k=switch(op.value()){case "add_value"->0;case "add_multiplied_base"->1;case "add_multiplied_total"->2;default->-1;};
                if(k>=0){var mod=new Modifier(mid,amount.doubleValue(),k);attr.put(mod,false);if(abs!=null&&attr==abs.cap)abs.permanent.put(mid,mod);}
            }
        }
        var base=new Defense(armor.value(),tough.value(),resistance.value(),health.value(),burning.value());
        if(root.children().get("equipment") instanceof CompoundTag gear)for(var slot:Equipment.values()){
            if(!(gear.children().get(slot.saveKey()) instanceof CompoundTag item))continue;
            var held=StockItemData.savedMobAttributeItem(item);if(held==null)continue;
            var codec=ScalarItemStacks.builtin();
            if(codec.effective(held,Component.MAX_DAMAGE) instanceof NumberValue max
                    &&codec.effective(held,Component.DAMAGE) instanceof NumberValue wear&&wear.value()>=max.value()
                    &&codec.effective(held,Component.UNBREAKABLE)==null)continue;
            if(codec.effective(held,Component.ATTRIBUTE_MODIFIERS) instanceof StockItemAttributes.Modifiers mods)
                for(var m:mods.entries()){
                    if(!matches(m.slot(),slot))continue;
                    var attr=attrs.get(m.attribute());
                    if(m.attribute()==Key.ABSORPTION.id){if(abs==null)abs=new Absorption();attr=abs.cap;}
                    if(attr==null)continue;
                    var mod=new Modifier(m.id(),m.amount(),m.operation().ordinal());
                    if(abs!=null&&attr==abs.cap){
                        if(abs.gear==null)abs.gear=new ArrayList<>();
                        abs.gear.add(mod);
                    }else attr.put(mod,true);
                }
            if(matches(StockItemAttributes.Slot.ARMOR,slot)){
                int lv=LiveCombatEnchantments.level(StockItemData.savedMobEnchantmentItem(item),"fire_protection");
                if(lv>0)burning.put(new Modifier("minecraft:enchantment.fire_protection/"+slot.saveKey(),
                        -.15F+(-.15F)*(lv-1),1),true);
            }
        }
        return new ResidentCombatAttributes(follow.value(),damage.value(),tempt.value(),base,
                new Defense(armor.value(),tough.value(),resistance.value(),health.value(),burning.value()),abs);
    }

    private static boolean hasAbsorptionEffect(CompoundTag root){
        if(root.children().get("active_effects") instanceof ListTag rows)
            for(var raw:rows.elements())if(raw instanceof CompoundTag row&&row.children().get("id") instanceof StringTag id
                    &&canonical(id.value()).equals("minecraft:absorption"))return true;
        return false;
    }
    private static String canonical(String id){
        if(id.startsWith(":"))return "minecraft"+id;
        return id.indexOf(':')<0?"minecraft:"+id:id;
    }
    private static boolean matches(StockItemAttributes.Slot group,Equipment slot){
        return switch(group){
            case ANY->true;case HAND->slot==Equipment.MAINHAND||slot==Equipment.OFFHAND;
            case ARMOR->slot==Equipment.FEET||slot==Equipment.LEGS||slot==Equipment.CHEST||slot==Equipment.HEAD||slot==Equipment.BODY;
            default->group.name().equals(slot.name());
        };
    }
}
