package calcite.runtime;

import calcite.game.PlayerInventory;
import calcite.game.PlayerInventory.Equipment;
import calcite.wire.NbtCodec.*;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.PlayAttributePackets;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.wire.StockEnchantmentRegistry;
import calcite.wire.StockItemAttributes;
import calcite.wire.StockItemEnchantments;
import calcite.world.StockItemData;
import java.io.IOException;
import java.util.*;

/** Native ordinary aquatic equipment at two cuts of the same turn.
 * Preceding detected helmet supplies oxygen; newly detected feet supply
 * water movement efficiency after base and before body loan. The actual
 * inventory is saved normally, not either transient modifier. */
final class StockPlayerRespiration {
    private enum Aquatic {
        BREATH("respiration","oxygen_bonus","head","head_armor",Equipment.HEAD,28,1F,"helmet"),
        STRIDE("depth_strider","water_movement_efficiency","feet","foot_armor",Equipment.FEET,37,.33333334F,"boots");
        final String key,attribute,slot,tag,modifier;
        final Equipment equipment;
        final int enchantmentId,attributeId;
        final float linear;
        final Set<String> items;
        Aquatic(String key,String attribute,String slot,String tag,Equipment equipment,int attributeId,float linear,String suffix){
            this.key="minecraft:"+key;this.attribute="minecraft:"+attribute;this.slot=slot;this.tag="#minecraft:enchantable/"+tag;
            this.modifier="minecraft:enchantment."+key+"/"+slot;this.equipment=equipment;
            this.enchantmentId=StockEnchantmentRegistry.builtin().index(this.key);this.attributeId=attributeId;this.linear=linear;
            var names=new HashSet<String>();
            for(var material:List.of("leather","copper","chainmail","golden","iron","diamond","netherite"))
                names.add("minecraft:"+material+"_"+suffix);
            items=Set.copyOf(names);
        }
        float amount(int level){return level==0?0F:linear+linear*(level-1);}
        PlayAttributePackets.Attribute packet(int level){
            return new PlayAttributePackets.Attribute(attributeId,0,level==0?List.of():List.of(new PlayAttributePackets.Modifier(
                    modifier,(double)amount(level),PlayAttributePackets.Operation.ADD_VALUE)));
        }
        boolean verify(PinnedVanillaRegistrySnapshot current,CompoundTag row){
            if(row==null||current.networkId("minecraft:enchantment",key).orElse(-1)!=enchantmentId)return false;
            var c=row.children();
            return Objects.equals(c.get("max_level"),new IntTag(3))
                &&Objects.equals(c.get("slots"),new ListTag(8,List.of(new StringTag(slot))))
                &&Objects.equals(c.get("supported_items"),new StringTag(tag))
                &&Objects.equals(c.get("effects"),new CompoundTag(Map.of("minecraft:attributes",new ListTag(10,List.of(
                    new CompoundTag(Map.of("amount",new CompoundTag(Map.of("type",new StringTag("minecraft:linear"),
                            "base",new FloatTag(linear),"per_level_above_first",new FloatTag(linear))),
                            "attribute",new StringTag(attribute),"id",new StringTag(modifier.substring(0,modifier.lastIndexOf('/'))),
                            "operation",new StringTag("add_value"))))))));
        }
    }
    private record Piece(Stack stack,int level,int damage){}
    private static final Piece NONE=new Piece(null,0,0);
    private record Gear(Piece head,Piece feet){
        boolean equipped(){return head.stack()!=null||feet.stack()!=null;}
    }
    private static final Gear EMPTY=new Gear(NONE,NONE);
    record Cut(Gear before,Gear after){
        int bonus(){return before.head().level();}
        float waterEfficiency(){return Aquatic.STRIDE.amount(after.feet().level());}
        boolean equipped(){return before.equipped()||after.equipped();}
    }
    private PinnedVanillaRegistrySnapshot registry;
    private boolean verifiedHead,verifiedFeet,known=true;
    private Gear worn=EMPTY,cached;
    private Stack cachedHead,cachedFeet;
    private boolean cachedSeen;
    void bind(PinnedVanillaRegistrySnapshot current)throws IOException{
        if(registry==current)return;
        if(registry!=null&&worn.equipped())known=false;
        registry=current;cachedSeen=false;
        var data=current==null?Map.<String,CompoundTag>of():current.stockAquaticEnchantmentData();
        verifiedHead=Aquatic.BREATH.verify(current,data.get(Aquatic.BREATH.key));
        verifiedFeet=Aquatic.STRIDE.verify(current,data.get(Aquatic.STRIDE.key));
    }
    static boolean verify(PinnedVanillaRegistrySnapshot current)throws IOException{
        return current!=null&&current.pristineVerifiedExport()&&Aquatic.BREATH.verify(current,current.stockRespirationData().orElse(null));
    }
    static boolean verifyDepthStrider(PinnedVanillaRegistrySnapshot current)throws IOException{
        return current!=null&&current.pristineVerifiedExport()&&Aquatic.STRIDE.verify(current,current.stockAquaticEnchantmentData().get(Aquatic.STRIDE.key));
    }
    private Gear gear(StockPlayInventoryOwner inventory){
        var inv=inventory.inventory();
        for(int i=0;i<PlayerInventory.MENU_SLOTS;i++)if(i!=5&&i!=8&&inv.menuSlot(i)!=null)return null;
        for(var slot:Equipment.values())if(slot!=Equipment.HEAD&&slot!=Equipment.FEET&&inv.worn(slot)!=null)return null;
        var head=inv.worn(Equipment.HEAD);var feet=inv.worn(Equipment.FEET);
        if(head==null&&feet==null)return EMPTY;
        if(cachedSeen&&cachedHead==head&&cachedFeet==feet)return cached;
        cachedSeen=true;cachedHead=head;cachedFeet=feet;
        var h=head==null?NONE:verifiedHead?classify(Aquatic.BREATH,head):null;
        var f=feet==null?NONE:verifiedFeet?classify(Aquatic.STRIDE,feet):null;
        cached=h==null||f==null?null:new Gear(h,f);return cached;
    }
    private static Piece classify(Aquatic kind,Stack stack){
        if(stack.count()!=1||stack.item()>=ScalarItemStacks.builtin().itemCount()||!kind.items.contains(StockItemData.name(stack.item()))||StockEquipmentSlots.preferred(stack)!=kind.equipment)return null;
        var items=ScalarItemStacks.builtin();var patched=EnumSet.noneOf(Component.class);
        for(var change:stack.patch())if(change.value()==null||!patched.add(change.component())||
                change.component()!=Component.DAMAGE&&change.component()!=Component.ENCHANTMENTS)return null;
        if(!(items.effective(stack,Component.MAX_DAMAGE) instanceof NumberValue max)||
                !(items.effective(stack,Component.DAMAGE) instanceof NumberValue damage)||
                items.effective(stack,Component.UNBREAKABLE)!=null||damage.value()<0||damage.value()>=max.value())return null;
        var value=items.effective(stack,Component.ENCHANTMENTS);
        int level;
        if(value instanceof EnchantmentValue one)level=one.empty()?0:one.index()==kind.enchantmentId?one.level():-1;
        else if(value instanceof StockItemEnchantments.Levels many)level=many.entries().isEmpty()?0:
            many.entries().size()==1?many.entries().getOrDefault(kind.enchantmentId,-1):-1;
        else return null;
        if(level<0||level>3)return null;
        // Actual typed stock armor defaults must not introduce movement,
        // special tick or protection effects beyond the selected enchantment.
        if(!(items.effective(stack,Component.ATTRIBUTE_MODIFIERS) instanceof StockItemAttributes.Modifiers mods))return null;
        var seen=new HashSet<Integer>();
        var group=kind==Aquatic.BREATH?StockItemAttributes.Slot.HEAD:StockItemAttributes.Slot.FEET;
        for(var m:mods.entries()){
            int id=m.attribute();
            if(m.slot()!=group||m.operation()!=StockItemAttributes.Operation.ADD_VALUE||
                    !Double.isFinite(m.amount())||m.amount()<0||!seen.add(id)||id!=1&&id!=2&&id!=20)return null;
        }
        return new Piece(stack,level,damage.value());
    }
    Cut cut(StockPlayInventoryOwner inventory){
        if((!verifiedHead&&!verifiedFeet)||!known)return null;
        var next=gear(inventory);return next==null?null:new Cut(worn,next);
    }
    boolean eligible(StockPlayInventoryOwner inventory){return cut(inventory)!=null||bareEligible(inventory);}
    boolean bareEligible(StockPlayInventoryOwner inventory){return !worn.equipped()&&StockPlayerTravel.empty(inventory);}
    private static boolean same(Piece a,Piece b){
        return a.stack()==null?b.stack()==null:b.stack()!=null&&a.stack().item()==b.stack().item()&&a.damage()==b.damage()&&a.level()==b.level();
    }
    List<PlayAttributePackets.Attribute> settle(Cut cut,StockPlayInventoryOwner inventory){
        if(cut==null)return List.of();
        if(!known||!worn.equals(cut.before())||!Objects.equals(cut.after(),gear(inventory)))
            throw new IllegalStateException("stale stock aquatic equipment cut");
        var before=cut.before();var after=cut.after();worn=after;
        boolean feet=!same(before.feet(),after.feet()),head=!same(before.head(),after.head());
        if(!feet&&!head)return List.of();
        // Native equip first removes all old modifiers in slot order
        // (feet before head), then installs all new ones in that order.
        // Only these two proved aquatic modifiers are projected.
        var dirty=new LinkedHashMap<Integer,PlayAttributePackets.Attribute>();
        if(feet&&before.feet().level()>0)dirty.put(Aquatic.STRIDE.attributeId,Aquatic.STRIDE.packet(0));
        if(head&&before.head().level()>0)dirty.put(Aquatic.BREATH.attributeId,Aquatic.BREATH.packet(0));
        if(feet&&after.feet().level()>0)dirty.put(Aquatic.STRIDE.attributeId,Aquatic.STRIDE.packet(after.feet().level()));
        if(head&&after.head().level()>0)dirty.put(Aquatic.BREATH.attributeId,Aquatic.BREATH.packet(after.head().level()));
        return List.copyOf(dirty.values());
    }
    void failed(Cut cut,StockPlayInventoryOwner inventory){
        if(worn.equipped()||cut!=null&&cut.equipped()||!StockPlayerTravel.empty(inventory))known=false;
    }
    void reset(){worn=EMPTY;known=true;}
}
