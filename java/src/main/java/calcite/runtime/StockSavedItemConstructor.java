package calcite.runtime;

import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.StockItemData;
import java.io.IOException;
import java.util.Set;

/** Exact physical ordinary loose-item geometry/constructor subset.
 * No owner, thrower, custom data, hazard flags or rider is inferred. */
final class StockSavedItemConstructor {
    private static final Set<String> REQUIRED=Set.of("id","UUID","Pos","Motion","Rotation","Health","Age","PickupDelay","Item",
            "fall_distance","Fire","Air","OnGround","Invulnerable","PortalCooldown");
    private static final Set<String> OPTIONAL=Set.of("NoGravity","Silent");
    private static final Set<String> DAMPENING=loadDampening();
    private static Set<String> loadDampening(){
        // Pinned official 26.4.1 item tag dampens_vibrations expands to
        // wool, wool_carpets, wool_slabs and wool_stairs (64 items).
        var names=new java.util.HashSet<String>();
        for(String dye:"white orange magenta light_blue yellow lime pink gray light_gray cyan purple blue brown green red black".split(" "))
            for(String suffix:java.util.List.of("_wool","_carpet","_wool_slab","_wool_stairs"))
                names.add("minecraft:"+dye+suffix);
        return Set.copyOf(names);
    }
    static boolean dampens(CompoundTag stack){
        if(!(stack.children().get("id") instanceof StringTag item))return false;
        String n=item.value();return DAMPENING.contains(n.indexOf(':')<0?"minecraft:"+n:n);
    }
    private StockSavedItemConstructor(){}
    /** An owned item's thrower is immaterial to ground restitution, but
     * removing it for that comparison must not widen RNG, piston or lid admission. */
    static boolean thrownGround(CompoundTag row,Stack stack)throws IOException{
        if(!(row.children().get("Thrower") instanceof IntArrayTag id)||id.value().length!=4)return false;
        var data=new java.util.LinkedHashMap<>(row.children());data.remove("Thrower");
        // ItemEntity.getOwner refers to Thrower, whereas Owner is a
        // pickup-lock UUID. A real canonical lock cannot change the post.
        if(data.containsKey("Owner")){
            if(!(data.remove("Owner") instanceof IntArrayTag pickup)||pickup.value().length!=4)return false;
        }
        return canonical(new CompoundTag(data),stack);
    }
    static boolean canonical(CompoundTag row,Stack stack)throws IOException{return canonical(row,stack,false,false);}
    /** Existing ordinary item only, for an independently proved local
     * cold slime contact; never enables other canonical dry/lid paths. */
    static boolean slimeCold(CompoundTag row,Stack stack)throws IOException{return groundedContactCold(row,stack);}
    /** The shelf lane uses the same ordinary row constraints, plus its
     * own actual static held shape check in LiveItemPhysics. */
    static boolean shelfCold(CompoundTag row,Stack stack)throws IOException{return groundedContactCold(row,stack);}
    private static boolean groundedContactCold(CompoundTag row,Stack stack)throws IOException{
        var f=row.children();if(!(f.get("OnGround") instanceof ByteTag ground)||ground.value()!=0&&ground.value()!=1)return false;
        var data=new java.util.LinkedHashMap<>(f);data.put("OnGround",new ByteTag((byte)0));
        return canonical(new CompoundTag(data),stack,true,false);
    }
    /** An ordinary honey side collision can save a negative-zero horizontal
     * delta. Entity.load canonicalizes it; keep that image fenced to a
     * physically proved honey owner instead of widening dry/escape/lid. */
    static boolean canonicalHoney(CompoundTag row,Stack stack)throws IOException{return canonical(row,stack,true,false);}
    /** Damage of a plain stock item admits a surviving physical Health1..5
     * image and horizontal signed zero only through the actual cactus lane.
     * No containers, bundles, damage resistance or custom component patches. */
    static boolean cactus(CompoundTag row,Stack stack)throws IOException{
        return canonical(row,stack,true,true)&&plainDamage(stack);
    }
    /** Existing registered no-component ordinary stack damage owner:
     * no fire/damage resistance or onDestroyed container contents. */
    static boolean plainDamage(Stack stack){
        var model=calcite.wire.ScalarItemStacks.builtin();
        if(model.effective(stack,calcite.wire.ScalarItemStacks.Component.DAMAGE_RESISTANT)!=null||
                model.effective(stack,calcite.wire.ScalarItemStacks.Component.CONTAINER)!=null||
                model.effective(stack,calcite.wire.ScalarItemStacks.Component.BUNDLE_CONTENTS)!=null)return false;
        return true;
    }
    /** Native actual ItemCodecs defaults proved for these material stacks.
     * No guessed tool/equipment, customized resistance, container or bundle. */
    static boolean plainLavaResistant(Stack stack){
        var model=calcite.wire.ScalarItemStacks.builtin();
        boolean material=switch(StockItemData.name(stack.item())){
            case "minecraft:netherite_ingot","minecraft:netherite_block","minecraft:ancient_debris"->true;
            default->false;
        };
        return material&&stack.patch().isEmpty()&&model.effective(stack,calcite.wire.ScalarItemStacks.Component.DAMAGE_RESISTANT)
                instanceof calcite.wire.StockItemUseData.Resistant resistance&&"minecraft:is_fire".equals(resistance.types().tag())
                &&model.effective(stack,calcite.wire.ScalarItemStacks.Component.CONTAINER)==null
                &&model.effective(stack,calcite.wire.ScalarItemStacks.Component.BUNDLE_CONTENTS)==null;
    }
    private static boolean canonical(CompoundTag row,Stack stack,boolean side,boolean damaged)throws IOException{
        var f=row.children();
        if(!new StringTag("minecraft:item").equals(f.get("id"))||!f.keySet().containsAll(REQUIRED)||
                stack.count()!=1||!stack.patch().isEmpty())return false;
        for(String name:f.keySet())if(!REQUIRED.contains(name)&&!OPTIONAL.contains(name))return false;
        if(!(f.get("UUID") instanceof IntArrayTag uuid)||uuid.value().length!=4||
                !(f.get("Health") instanceof ShortTag health)||health.value()<=0||health.value()>5||!damaged&&health.value()!=5||
                !(f.get("Age") instanceof ShortTag age)||age.value()<0||age.value()>=6000||
                !(f.get("PickupDelay") instanceof ShortTag delay)||delay.value()<0||
                !(f.get("fall_distance") instanceof DoubleTag fall)||!Double.isFinite(fall.value())||fall.value()<0||
                Double.doubleToRawLongBits(fall.value())==Long.MIN_VALUE||!new ShortTag((short)0).equals(f.get("Fire"))||
                !new ShortTag((short)300).equals(f.get("Air"))||!new ByteTag((byte)0).equals(f.get("Invulnerable"))||
                !new IntTag(0).equals(f.get("PortalCooldown"))||!new ByteTag((byte)0).equals(f.get("OnGround")))return false;
        for(String name:OPTIONAL)if(f.containsKey(name)&&!new ByteTag((byte)1).equals(f.get(name)))return false;
        var pos=LiveItemEntities.strictSavedVector(f.get("Pos"));var motion=LiveItemEntities.strictSavedVector(f.get("Motion"));
        if(pos==null||motion==null||Double.doubleToRawLongBits(pos.x())==Long.MIN_VALUE||Double.doubleToRawLongBits(pos.y())==Long.MIN_VALUE||
                Double.doubleToRawLongBits(pos.z())==Long.MIN_VALUE||!side&&(Double.doubleToRawLongBits(motion.x())==Long.MIN_VALUE||
                Double.doubleToRawLongBits(motion.z())==Long.MIN_VALUE)||Double.doubleToRawLongBits(motion.y())==Long.MIN_VALUE||
                Math.abs(motion.x())>.31||Math.abs(motion.y())>.31||Math.abs(motion.z())>.31)return false;
        if(!(f.get("Rotation") instanceof ListTag angles)||angles.elementType()!=5||angles.elements().size()!=2||
                !(angles.elements().get(0) instanceof FloatTag yaw)||!(angles.elements().get(1) instanceof FloatTag pitch)||
                !Float.isFinite(yaw.value())||Math.abs(yaw.value())>=360F||!Float.isFinite(pitch.value())||Math.abs(pitch.value())>90F||
                Float.floatToRawIntBits(yaw.value())==Integer.MIN_VALUE||Float.floatToRawIntBits(pitch.value())==Integer.MIN_VALUE)return false;
        return f.get("Item").equals(StockItemData.toSavedPlay(stack));
    }
}
