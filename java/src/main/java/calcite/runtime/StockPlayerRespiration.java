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

/** Native equipped oxygen modifier at the ordinary player's base cut.
 * The preceding detected equipment, not the new inventory slot, supplies
 * the air chance. This is transient; the actual inventory is saved normally. */
final class StockPlayerRespiration {
    private static final String KEY="minecraft:respiration",OXYGEN="minecraft:oxygen_bonus",
            MODIFIER="minecraft:enchantment.respiration/head";
    private static final int ID=StockEnchantmentRegistry.builtin().index(KEY);
    private static final int ATTRIBUTE=28;
    private static final Set<String> HELMETS=Set.of("minecraft:leather_helmet","minecraft:copper_helmet","minecraft:chainmail_helmet",
            "minecraft:golden_helmet","minecraft:iron_helmet","minecraft:diamond_helmet","minecraft:netherite_helmet");
    private record Gear(Stack head,int bonus,int damage,List<PlayAttributePackets.Attribute> attrs){}
    private static final Gear EMPTY=new Gear(null,0,0,List.of());
    record Cut(Gear before,Gear after){
        int bonus(){return before.bonus();}
        boolean equipped(){return before.head()!=null||after.head()!=null;}
    }
    private PinnedVanillaRegistrySnapshot registry;
    private boolean verified,known=true;
    private Gear worn=EMPTY,cached;
    private Stack cachedHead;
    private boolean cachedHeadSeen;
    /** The assertion is against current authenticated vanilla data, not a
     * numerical enchantment ID alone or an arbitrary custom component. */
    void bind(PinnedVanillaRegistrySnapshot current)throws IOException{
        if(registry==current)return;
        if(registry!=null&&worn.head()!=null)known=false;
        registry=current;
        verified=verify(current);
    }
    static boolean verify(PinnedVanillaRegistrySnapshot current)throws IOException{
        if(current==null||!current.pristineVerifiedExport()||current.networkId("minecraft:enchantment",KEY).orElse(-1)!=ID)return false;
        var row=current.stockRespirationData().orElse(null);
        if(row==null)return false;
        var c=row.children();
        return Objects.equals(c.get("max_level"),new IntTag(3))
            &&Objects.equals(c.get("slots"),new ListTag(8,List.of(new StringTag("head"))))
            &&Objects.equals(c.get("supported_items"),new StringTag("#minecraft:enchantable/head_armor"))
            &&Objects.equals(c.get("effects"),new CompoundTag(Map.of("minecraft:attributes",new ListTag(10,List.of(
                new CompoundTag(Map.of("amount",new CompoundTag(Map.of("type",new StringTag("minecraft:linear"),
                        "base",new FloatTag(1F),"per_level_above_first",new FloatTag(1F))),
                        "attribute",new StringTag(OXYGEN),"id",new StringTag("minecraft:enchantment.respiration"),
                        "operation",new StringTag("add_value"))))))));
    }
    private Gear gear(StockPlayInventoryOwner inventory){
        var inv=inventory.inventory();
        for(int i=0;i<PlayerInventory.MENU_SLOTS;i++)if(i!=5&&inv.menuSlot(i)!=null)return null;
        for(var slot:Equipment.values())if(slot!=Equipment.HEAD&&inv.worn(slot)!=null)return null;
        var head=inv.worn(Equipment.HEAD);
        if(head==null)return EMPTY;
        if(cachedHeadSeen&&cachedHead==head)return cached;
        cachedHeadSeen=true;cachedHead=head;cached=classify(head);return cached;
    }
    private static Gear classify(Stack head){
        if(head.count()!=1||head.item()>=ScalarItemStacks.builtin().itemCount()||!HELMETS.contains(StockItemData.name(head.item()))||StockEquipmentSlots.preferred(head)!=Equipment.HEAD)return null;
        var items=ScalarItemStacks.builtin();
        var patched=EnumSet.noneOf(Component.class);
        for(var change:head.patch())if(change.value()==null||!patched.add(change.component())||
                change.component()!=Component.DAMAGE&&change.component()!=Component.ENCHANTMENTS)return null;
        if(!(items.effective(head,Component.MAX_DAMAGE) instanceof NumberValue max)||
                !(items.effective(head,Component.DAMAGE) instanceof NumberValue damage)||
                items.effective(head,Component.UNBREAKABLE)!=null||damage.value()<0||damage.value()>=max.value())return null;
        var value=items.effective(head,Component.ENCHANTMENTS);
        int bonus;
        if(value instanceof EnchantmentValue one)bonus=one.empty()?0:one.index()==ID?one.level():-1;
        else if(value instanceof StockItemEnchantments.Levels many)bonus=many.entries().isEmpty()?0:
            many.entries().size()==1?many.entries().getOrDefault(ID,-1):-1;
        else return null;
        if(bonus<0||bonus>3)return null;
        // Real stock item-default armor rows, not a second invented armor
        // calculation. No movement, tick or protection enchantment effects.
        if(!(items.effective(head,Component.ATTRIBUTE_MODIFIERS) instanceof StockItemAttributes.Modifiers mods))return null;
        var seen=new HashSet<Integer>();
        for(var m:mods.entries()){
            int id=m.attribute();
            if(m.slot()!=StockItemAttributes.Slot.HEAD||m.operation()!=StockItemAttributes.Operation.ADD_VALUE||
                    !Double.isFinite(m.amount())||m.amount()<0||!seen.add(id)||id!=1&&id!=2&&id!=20)return null;
        }
        // Only the exact oxygen modifier belongs to this new source.
        // Other equipment attributes use their existing owners.
        return new Gear(head,bonus,damage.value(),bonus>0?List.of(oxygen(bonus)):List.of());
    }
    private static PlayAttributePackets.Attribute oxygen(int bonus){
        return new PlayAttributePackets.Attribute(ATTRIBUTE,0,bonus==0?List.of():List.of(new PlayAttributePackets.Modifier(
                MODIFIER,(double)bonus,PlayAttributePackets.Operation.ADD_VALUE)));
    }
    Cut cut(StockPlayInventoryOwner inventory){
        if(!verified||!known)return null;
        var next=gear(inventory);
        return next==null?null:new Cut(worn,next);
    }
    boolean eligible(StockPlayInventoryOwner inventory){
        return cut(inventory)!=null||bareEligible(inventory);
    }
    boolean bareEligible(StockPlayInventoryOwner inventory){
        return worn.head()==null&&StockPlayerTravel.empty(inventory);
    }
    List<PlayAttributePackets.Attribute> settle(Cut cut,StockPlayInventoryOwner inventory){
        if(cut==null)return List.of();
        if(!known||!worn.equals(cut.before())||!Objects.equals(cut.after(),gear(inventory)))
            throw new IllegalStateException("stale stock worn oxygen cut");
        var before=cut.before();var after=cut.after();
        worn=after;
        // The only admitted patch keys are effective damage and the
        // sole enchantment. NBT component ordering is not stack identity.
        if(before.head()==null?after.head()==null:after.head()!=null&&before.head().item()==after.head().item()
                &&before.damage()==after.damage()&&before.bonus()==after.bonus())return List.of();
        var dirty=new LinkedHashMap<Integer,PlayAttributePackets.Attribute>();
        for(var old:before.attrs())dirty.put(old.networkId(),new PlayAttributePackets.Attribute(old.networkId(),0,List.of()));
        for(var next:after.attrs())dirty.put(next.networkId(),next);
        return List.copyOf(dirty.values());
    }
    void failed(Cut cut,StockPlayInventoryOwner inventory){
        // Once this source has actually held a helmet, do not infer a
        // later previous modifier from a random unsupported body/slot.
        if(worn.head()!=null||cut!=null&&cut.equipped()||!StockPlayerTravel.empty(inventory))known=false;
    }
    void reset(){worn=EMPTY;known=true;}
}
