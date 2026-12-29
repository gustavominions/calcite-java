package calcite.world;

import calcite.plugin.TypedItemEntityRegistry;
import calcite.runtime.StockPlayerSlots;
import calcite.wire.NbtCodec.*;
import calcite.wire.ProtocolException;
import calcite.wire.ScalarItemStacks;
import calcite.wire.StockItemMetadata;
import java.util.*;

/** Explicit detached named persistence against a frozen typed item registry.
 * Custom saved stacks are not ScalarItemStacks.Stack and cannot enter a stock
 * inventory or wire owner. Unsupported declaration/component codecs are refused. */
public final class DeclaredItemSave {
    private static final int STOCK=ScalarItemStacks.builtin().itemCount();
    private static final String MAX="minecraft:max_stack_size",MAX_DAMAGE="minecraft:max_damage",
            DAMAGE="minecraft:damage",REPAIR="minecraft:repair_cost",CUSTOM="minecraft:custom_data",
            ENCHANT="minecraft:enchantments",DISPENSE="minecraft:dispense_behavior",
            STORED_ENCHANT="minecraft:stored_enchantments",CUSTOM_NAME="minecraft:custom_name",
            ITEM_NAME="minecraft:item_name",ITEM_MODEL="minecraft:item_model",LORE="minecraft:lore",
            RARITY="minecraft:rarity",MODEL_DATA="minecraft:custom_model_data";
    private static final String ATTACK_ANIMATION="minecraft:attack_animation",INTERACT_ANIMATION="minecraft:interact_animation",
            ATTRIBUTE_MODIFIERS="minecraft:attribute_modifiers",BREAK_SOUND="minecraft:break_sound",
            TOOLTIP_DISPLAY="minecraft:tooltip_display",USE_EFFECTS="minecraft:use_effects",
            UNBREAKABLE="minecraft:unbreakable",WAXED="minecraft:waxed",GLINT="minecraft:enchantment_glint_override",
            DYE="minecraft:dye",BASE_COLOR="minecraft:base_color",DYED_COLOR="minecraft:dyed_color",
            TOOLTIP_STYLE="minecraft:tooltip_style",NOTE_BLOCK_SOUND="minecraft:note_block_sound";
    private static final String BUNDLE="minecraft:bundle_contents",CONTAINER="minecraft:container",CHARGED="minecraft:charged_projectiles",
            REMAINDER="minecraft:use_remainder",SULFUR="minecraft:sulfur_cube_content",POT="minecraft:pot_decorations",
            RECIPES="minecraft:recipes",LOOT="minecraft:container_loot";
    private static final Set<String> COMPONENTS=Set.of(MAX,MAX_DAMAGE,DAMAGE,REPAIR,CUSTOM,ENCHANT,DISPENSE,
            STORED_ENCHANT,CUSTOM_NAME,ITEM_NAME,ITEM_MODEL,LORE,RARITY,MODEL_DATA,
            ATTACK_ANIMATION,INTERACT_ANIMATION,ATTRIBUTE_MODIFIERS,BREAK_SOUND,TOOLTIP_DISPLAY,USE_EFFECTS,
            UNBREAKABLE,WAXED,GLINT,DYE,BASE_COLOR,DYED_COLOR,TOOLTIP_STYLE,NOTE_BLOCK_SOUND,
            BUNDLE,CONTAINER,CHARGED,REMAINDER,SULFUR,POT,RECIPES,LOOT);
    private static boolean supportedComponent(String name){
        return COMPONENTS.contains(name)||StockItemData.namedGameplayComponent(name);
    }
    private static final Set<String> FIELDS=Set.of("Slot","id","count","components");
    private static final Set<String> TEMPLATE_FIELDS=Set.of("id","count","components");
    private static final Set<String> POT_SIDES=Set.of("back","left","right","front");
    private static final CompoundTag EMPTY=new CompoundTag(Map.of());
    private final TypedItemEntityRegistry registry;
    private final Map<Integer,CompoundTag> supportedDefaults;

    public DeclaredItemSave(TypedItemEntityRegistry registry) {
        this.registry=Objects.requireNonNull(registry);
        var supported=new HashMap<Integer,CompoundTag>();
        // Freeze the supported component defaults once for this registry generation.
        // A declaration needing an unbound component codec cannot be used here.
        for(int id=STOCK;id<registry.itemCount();id++){
            try {
                var values=new LinkedHashMap<String,Tag>();
                // Native bind_item_views overlays each declaration on all
                // twelve shared_components. extend_items already supplies
                // max-stack, enchantments, repair-cost and dispense defaults.
                // The remaining eight are canonical native saved values.
                values.put(LORE,new ListTag(0,List.of()));
                values.put(RARITY,new StringTag("common"));
                values.put(ATTACK_ANIMATION,EMPTY);
                values.put(INTERACT_ANIMATION,EMPTY);
                values.put(ATTRIBUTE_MODIFIERS,new ListTag(0,List.of()));
                values.put(BREAK_SOUND,new StringTag("minecraft:entity.item.break"));
                values.put(TOOLTIP_DISPLAY,EMPTY);
                values.put(USE_EFFECTS,EMPTY);
                var tree=new TemplateBudget();
                for(var row:registry.customItem(id).defaults().children().entrySet())
                    values.put(row.getKey(),component(row.getKey(),row.getValue(),tree,0));
                supported.put(id,new CompoundTag(values));
            } catch(ProtocolException unsupported) { /* rejected if a saved stack names this item */ }
        }
        supportedDefaults=Map.copyOf(supported);
    }

    public sealed interface NamedStack permits Stock,Custom {
        int item();
        int count();
        String name();
        /** Only an actual stock item has a stock stack representation. */
        Optional<ScalarItemStacks.Stack> stock();
    }
    private record Stock(ScalarItemStacks.Stack value) implements NamedStack {
        public int item(){return value.item();}
        public int count(){return value.count();}
        public String name(){return StockItemData.name(value.item());}
        public Optional<ScalarItemStacks.Stack> stock(){return Optional.of(value);}
    }
    private record Custom(TypedItemEntityRegistry registry,int item,int count,CompoundTag saved) implements NamedStack {
        public String name(){return registry.itemName(item);}
        public Optional<ScalarItemStacks.Stack> stock(){return Optional.empty();}
    }

    public NamedStack read(CompoundTag input)throws ProtocolException {
        var fields=input.children();
        if(!(fields.get("id") instanceof StringTag name))throw new ProtocolException("saved item requires a named ID");
        int item;
        try {item=registry.itemId(name.value());}
        catch(IllegalArgumentException invalid){throw new ProtocolException("invalid saved item name");}
        if(item<0)throw new ProtocolException("unknown item in this declared registry");
        if(item<STOCK){
            var decoded=StockItemData.fromSavedPlay(input);
            if(decoded.status()!=StockItemData.Read.DecodedStatus.OK||decoded.stack()==null||decoded.stack().item()!=item)
                throw new ProtocolException("unsupported saved stock item");
            StockPlayerSlots.ordinary(decoded.stack());
            return new Stock(decoded.stack());
        }
        var defaults=supportedDefaults.get(item);
        if(defaults==null)throw new ProtocolException("declared item defaults require an unsupported component codec");
        if(!FIELDS.containsAll(fields.keySet()))throw new ProtocolException("unknown saved declared item field");
        Integer count=fields.containsKey("count")?StockItemData.intValue(fields.get("count"),true):Integer.valueOf(1);
        if(count==null||count<1||count>99)throw new ProtocolException("invalid declared saved item count");
        var patch=new LinkedHashMap<String,Tag>();
        var effective=new HashMap<>(defaults.children());
        var seen=new HashSet<String>();
        var tree=new TemplateBudget();
        if(fields.containsKey("components")){
            if(!(fields.get("components") instanceof CompoundTag supplied))throw new ProtocolException("invalid declared item patch");
            for(var row:supplied.children().entrySet()){
                boolean remove=row.getKey().startsWith("!");
                String raw=remove?row.getKey().substring(1):row.getKey();
                String key=raw.indexOf(':')<0?"minecraft:"+raw:raw;
                if(!supportedComponent(key)||!seen.add(key))
                    throw new ProtocolException("unsupported or duplicate declared component "+key);
                if(remove){
                    if(!(row.getValue() instanceof CompoundTag))throw new ProtocolException("invalid component removal");
                    effective.remove(key);
                    if(defaults.children().containsKey(key))patch.put("!"+key,EMPTY);
                }else{
                    Tag value=component(key,row.getValue(),tree,0);
                    effective.put(key,value);
                    // Native against_defaults: values equal to the item's own and
                    // removals of absent defaults are not persisted as patch rows.
                    if(!Objects.equals(defaults.children().get(key),value))patch.put(key,value);
                }
            }
        }
        int allowed=effective.get(MAX) instanceof IntTag n?n.value():1;
        if(count>allowed||allowed>1&&effective.containsKey(MAX_DAMAGE))
            throw new ProtocolException("saved declared item outside ordinary inventory bounds");
        var saved=new HashMap<String,Tag>();
        saved.put("id",new StringTag(registry.itemName(item)));saved.put("count",new IntTag(count));
        if(!patch.isEmpty())saved.put("components",new CompoundTag(patch));
        return new Custom(registry,item,count,new CompoundTag(saved));
    }

    public CompoundTag write(NamedStack stack)throws ProtocolException {
        Objects.requireNonNull(stack);
        if(stack instanceof Stock stock){
            StockPlayerSlots.ordinary(stock.value());
            return StockItemData.toSavedPlay(stock.value());
        }
        var custom=(Custom)stack;
        if(custom.registry()!=registry)throw new ProtocolException("declared item belongs to another registry");
        return custom.saved();
    }

    // This is a bounded saved template representation, not a live stack.
    // Keep the existing stock tree limits even for explicit named items.
    private static final class TemplateBudget {
        private int nodes=1;
        void take(int depth)throws ProtocolException {
            if(depth>ScalarItemStacks.BUNDLE_DEPTH||++nodes>ScalarItemStacks.STOCK_TREE_NODES)
                throw new ProtocolException("declared item template tree outside bounds");
        }
    }
    private CompoundTag template(Tag supplied,TemplateBudget tree,int depth)throws ProtocolException {
        tree.take(depth);
        Tag value=calcite.command.BlockSavedText.unwrap(supplied);
        Map<String,Tag> fields;
        if(value instanceof StringTag name)fields=Map.of("id",name);
        else if(value instanceof CompoundTag body&&TEMPLATE_FIELDS.containsAll(body.children().keySet()))fields=body.children();
        else throw new ProtocolException("invalid declared item template");
        if(!(fields.get("id") instanceof StringTag name))throw new ProtocolException("declared template requires a named item");
        int id;
        try {id=registry.itemId(name.value());}
        catch(IllegalArgumentException invalid){throw new ProtocolException("invalid declared template name");}
        if(id<0||registry.itemName(id).equals("minecraft:air"))throw new ProtocolException("unknown or empty declared template item");
        Integer count=fields.containsKey("count")?StockItemData.intValue(fields.get("count"),true):Integer.valueOf(1);
        if(count==null||count<1||count>99)throw new ProtocolException("invalid declared template count");
        var saved=new LinkedHashMap<String,Tag>();
        saved.put("id",new StringTag(registry.itemName(id)));
        // ItemStackTemplate is not ItemStack: its count defaults to one,
        // and its patch is not applied to or normalized against the item.
        if(count!=1)saved.put("count",new IntTag(count));
        if(fields.containsKey("components")){
            if(!(fields.get("components") instanceof CompoundTag suppliedPatch))throw new ProtocolException("invalid declared template patch");
            var seen=new HashSet<String>();var patch=new LinkedHashMap<String,Tag>();
            for(var row:suppliedPatch.children().entrySet()){
                boolean remove=row.getKey().startsWith("!");
                String raw=remove?row.getKey().substring(1):row.getKey();
                String key=raw.indexOf(':')<0?"minecraft:"+raw:raw;
                if(!supportedComponent(key)||!seen.add(key))throw new ProtocolException("unsupported or duplicate template component "+key);
                if(remove){
                    if(!(row.getValue() instanceof CompoundTag))throw new ProtocolException("invalid declared template component removal");
                    patch.put("!"+key,EMPTY);
                }else patch.put(key,component(key,row.getValue(),tree,depth));
            }
            if(!patch.isEmpty())saved.put("components",new CompoundTag(patch));
        }
        return new CompoundTag(saved);
    }
    private Tag templates(String name,Tag value,TemplateBudget tree,int depth)throws ProtocolException {
        if(name.equals(REMAINDER)||name.equals(SULFUR))return template(value,tree,depth+1);
        if(name.equals(POT)){
            if(!(value instanceof CompoundTag sides)||!POT_SIDES.containsAll(sides.children().keySet()))
                throw new ProtocolException("invalid declared pot template sides");
            var out=new LinkedHashMap<String,Tag>();
            for(var side:sides.children().entrySet())out.put(side.getKey(),template(side.getValue(),tree,depth+1));
            return new CompoundTag(out);
        }
        if(!(value instanceof ListTag list))throw new ProtocolException("declared item templates require a list");
        if(name.equals(CONTAINER)){
            if(list.elements().size()>ScalarItemStacks.CONTAINER_WIDTH)throw new ProtocolException("declared container outside bounds");
            var slots=new TreeMap<Integer,Tag>();
            for(var raw:list.elements()){
                if(!(raw instanceof CompoundTag row)||!row.children().keySet().equals(Set.of("slot","item")))
                    throw new ProtocolException("invalid declared container template slot");
                Integer slot=StockItemData.intValue(row.children().get("slot"),true);
                if(slot==null||slot<0||slot>=ScalarItemStacks.CONTAINER_WIDTH)
                    throw new ProtocolException("declared container slot outside bounds");
                var child=template(row.children().get("item"),tree,depth+1);
                // Native ItemContainerContents.fromSlots/asSlots: later
                // duplicate slots replace earlier, emitted in slot order.
                slots.put(slot,new CompoundTag(Map.of("slot",new IntTag(slot),"item",child)));
            }
            return new ListTag(slots.isEmpty()?0:10,List.copyOf(slots.values()));
        }
        if(list.elements().size()>ScalarItemStacks.BUNDLE_ENTRIES)
            throw new ProtocolException("declared template list outside bounds");
        var out=new ArrayList<Tag>(list.elements().size());
        for(var child:list.elements())out.add(template(child,tree,depth+1));
        return new ListTag(out.isEmpty()?0:10,out);
    }

    private Tag component(String name,Tag value,TemplateBudget tree,int depth)throws ProtocolException {
        switch(name){
            case MAX,MAX_DAMAGE,DAMAGE,REPAIR -> {
                Integer number=StockItemData.intValue(value,true);
                if(number==null||number<0||name.equals(MAX)&&(number<1||number>99)
                        ||name.equals(MAX_DAMAGE)&&number<1)
                    throw new ProtocolException("declared numeric component outside bounds");
                return new IntTag(number);
            }
            case CUSTOM -> {
                try {
                    Tag data=value instanceof StringTag text?SnbtInspection.parse(text.value(),true):value;
                    if(data instanceof CompoundTag compound&&!compound.children().containsKey("calcite:item"))
                        return new StockItemMetadata(compound).saved();
                } catch(IllegalArgumentException invalid) { /* same bounded stock metadata subset */ }
                throw new ProtocolException("unsupported or reserved declared custom_data");
            }
            case ENCHANT,STORED_ENCHANT,CUSTOM_NAME,ITEM_NAME,ITEM_MODEL,LORE,RARITY,MODEL_DATA,
                    ATTACK_ANIMATION,INTERACT_ANIMATION,ATTRIBUTE_MODIFIERS,BREAK_SOUND,TOOLTIP_DISPLAY,USE_EFFECTS,
                    UNBREAKABLE,WAXED,GLINT,DYE,BASE_COLOR,DYED_COLOR,TOOLTIP_STYLE,NOTE_BLOCK_SOUND,
                    RECIPES,LOOT -> {
                return StockItemData.namedPersistentComponent(name,value);
            }
            case BUNDLE,CONTAINER,CHARGED,REMAINDER,SULFUR,POT -> {
                return templates(name,value,tree,depth);
            }
            case DISPENSE -> {
                if(value instanceof StringTag text&&(text.value().equals("default")||text.value().equals("minecraft:default")))
                    return new StringTag("minecraft:default");
                throw new ProtocolException("declared dispense behavior is not the supported default");
            }
            default -> {
                if(StockItemData.namedGameplayComponent(name))return StockItemData.namedPersistentComponent(name,value);
                throw new ProtocolException("unsupported declared component "+name);
            }
        }
    }
}
