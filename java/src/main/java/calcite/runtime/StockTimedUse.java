package calcite.runtime;

import calcite.game.ItemCooldowns;
import calcite.game.PlayerItemUse;
import calcite.wire.NbtCodec.*;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.Component;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.wire.StockItemOrnaments;
import calcite.world.StockItemData;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

/** Only exact named stock horns and the ordinary spyglass, not an inline
 * instrument, arbitrary item use duration, remainder or component executor. */
final class StockTimedUse {
    private static final ScalarItemStacks ITEMS=ScalarItemStacks.builtin();
    private static final int HORN=StockItemData.id("minecraft:goat_horn"),SPYGLASS=StockItemData.id("minecraft:spyglass"),SHIELD=StockItemData.id("minecraft:shield");
    private static final PlayerItemUse.Timed SCOPE=new PlayerItemUse.Timed(PlayerItemUse.TimedKind.SPYGLASS,1200,
            "minecraft:spyglass","minecraft:item.spyglass.use",1F);
    private static final PlayerItemUse.Timed BLOCK=new PlayerItemUse.Timed(PlayerItemUse.TimedKind.SHIELD,72000,
            "minecraft:shield","minecraft:item.shield.block",1F);
    private static final ScalarItemStacks.Value DEFAULT_SHIELD=ITEMS.effective(new Stack(SHIELD,1,java.util.List.of()),Component.BLOCKS_ATTACKS);
    private final Map<String,PlayerItemUse.Timed> horns;
    private StockTimedUse(Map<String,PlayerItemUse.Timed> horns){this.horns=Map.copyOf(horns);}
    static StockTimedUse load(PinnedVanillaRegistrySnapshot registry)throws IOException{
        if(!registry.pristineVerifiedExport())throw new IOException("stock instruments require pristine held registry");
        var out=new HashMap<String,PlayerItemUse.Timed>();
        for(var e:registry.stockInstrumentData().entrySet()){
            var key=StockItemOrnaments.Named.parse(StockItemOrnaments.Registry.INSTRUMENT,e.getKey());
            var row=e.getValue().children();
            if(key==null||!(row.get("sound_event") instanceof StringTag sound)||
                    !(row.get("range") instanceof FloatTag range)||!(row.get("use_duration") instanceof FloatTag duration)||
                    range.value()!=256F||duration.value()!=7F||row.containsKey("durability_damage")&&
                    !(row.get("durability_damage") instanceof IntTag n&&n.value()==0)||
                    ITEMS.stockSoundId(sound.value())<0)throw new IOException("not the pinned stock instrument "+e.getKey());
            out.put(key.name(),new PlayerItemUse.Timed(PlayerItemUse.TimedKind.HORN,
                    ItemCooldowns.fromSeconds(duration.value()),"minecraft:goat_horn",sound.value(),range.value()/16F));
        }
        if(out.size()!=8)throw new IOException("pinned stock horn table differs");
        return new StockTimedUse(out);
    }
    static boolean shield(Stack stack){
        if(stack==null||stack.item()!=SHIELD||stack.count()!=1||
                !DEFAULT_SHIELD.equals(ITEMS.effective(stack,Component.BLOCKS_ATTACKS))||
                !(ITEMS.effective(stack,Component.MAX_DAMAGE) instanceof ScalarItemStacks.NumberValue max)||max.value()!=336)
            return false;
        for(var change:stack.patch())switch(change.component()){
            case DAMAGE,ENCHANTMENTS,UNBREAKABLE,CUSTOM_NAME,ITEM_NAME,LORE -> {}
            default -> {return false;}
        }
        return true;
    }
    PlayerItemUse.Timed descriptor(String name){return horns.get(name);}
    PlayerItemUse.Timed action(Stack stack){
        if(stack==null||stack.count()!=1)return null;
        if(stack.item()==SHIELD)return shield(stack)?BLOCK:null;
        if(stack.item()!=HORN&&stack.item()!=SPYGLASS)return null;
        // Only named stock instruments on existing held horns; other
        // permitted deviations are presentation-only, never use effects.
        for(var change:stack.patch())if(change.component()!=Component.CUSTOM_NAME&&change.component()!=Component.ITEM_NAME&&
                change.component()!=Component.LORE&&!(stack.item()==HORN&&change.component()==Component.INSTRUMENT&&
                ScalarItemStacks.liveStockHorn("minecraft:goat_horn",stack.count(),change.value())))
            return null;
        if(stack.item()==SPYGLASS)return SCOPE;
        var value=ITEMS.effective(stack,Component.INSTRUMENT);
        return value instanceof StockItemOrnaments.Named named&&named.registry()==StockItemOrnaments.Registry.INSTRUMENT?
                horns.get(named.name()):null;
    }
}
