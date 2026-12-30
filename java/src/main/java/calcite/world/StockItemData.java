package calcite.world;

import calcite.command.BlockSavedText;
import calcite.data.JsonReader.NumberToken;
import calcite.game.MobEffects;
import calcite.game.MobEffects.Details;
import calcite.wire.NbtCodec.*;
import calcite.wire.PacketReader;
import calcite.wire.PacketWriter;
import calcite.wire.PlayContainerPackets.HashedStack;
import calcite.wire.ProtocolException;
import calcite.wire.ScalarItemStacks;
import calcite.wire.StockModelData;
import calcite.wire.StockDispenseName;
import calcite.wire.StockItemTransient;
import calcite.wire.StockAnimalVariant;
import calcite.wire.StockEnchantmentRegistry;
import calcite.wire.StockItemEnchantments;
import calcite.wire.StockPotionContents;
import calcite.wire.StockItemLabel;
import calcite.wire.StockItemMetadata;
import calcite.wire.StockItemTuning;
import calcite.wire.StockItemUtility;
import calcite.wire.StockItemOrnaments;
import calcite.wire.StockItemOrnaments.Registry;
import calcite.wire.StockItemContents;
import calcite.wire.StockItemAttributes;
import calcite.wire.StockItemSign;
import calcite.wire.StockItemEffectsData;
import calcite.wire.StockItemUseData;
import calcite.wire.StockItemEquipmentData;
import calcite.wire.StockItemCombatData;
import calcite.wire.StockItemWorldData;
import calcite.wire.StockItemBlockFilter;
import calcite.wire.StockItemLock;
import calcite.wire.StockBookCodec;
import calcite.wire.ScalarItemStacks.*;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.zip.CRC32C;

/** Stock scalar item conversion and client-visible hashes. Never use a client hash as item authority. */
public final class StockItemData {
    private static final ScalarItemStacks REGISTRY = ScalarItemStacks.builtin();
    private static final StockEnchantmentRegistry ENCHANTMENTS = StockEnchantmentRegistry.builtin();
    private static final Map<String, Integer> ITEMS = items();
    private static final Map<String, Component> COMPONENTS = components();
    private static final Set<String> WIRE_ONLY = Set.of(
            "minecraft:creative_slot_lock", "minecraft:additional_trade_cost", "minecraft:map_post_processing");

    private StockItemData() {}

    static Value defaultComponent(int item,String key) {
        var type=COMPONENTS.get(key);
        return type==null?null:REGISTRY.item(item).defaults().get(type);
    }

    /** Whether a saved stack is enabled by the world's feature flags. Empty stacks are enabled. */
    public static boolean isItemEnabled(Tag stack, int enabledFeatures) {
        if (!(stack instanceof CompoundTag compound)) return true;
        var fields = compound.children();
        if (fields.get("count") instanceof IntTag count && count.value() <= 0) return true;
        if (fields.get("id") instanceof StringTag id && id.value().equals("minecraft:air")) return true;
        // Every stock item in this version requires the vanilla feature set.
        return (enabledFeatures & LevelData.VANILLA_FEATURES) != 0;
    }

    public record Read(DecodedStatus status, Stack stack, String diagnostic, boolean partial) {
        public enum DecodedStatus { OK, INVALID, UNSUPPORTED }
        public static Read ok(Stack stack) { return new Read(DecodedStatus.OK, stack, null, false); }
        public static Read invalid(String why, boolean partial) { return new Read(DecodedStatus.INVALID, null, why, partial); }
        public static Read unsupported(String why) { return new Read(DecodedStatus.UNSUPPORTED, null, why, false); }
    }

    public static Read fromSaved(CompoundTag input) { return fromSaved(input, false); }

    /** Read-only stock projections; neither admits a patched stack to the live inventory codec. */
    private static final Set<String> MELEE_COMPONENTS=Set.of("minecraft:attack_range");
    private static final Set<String> MOB_ATTRIBUTE_COMPONENTS=Set.of("minecraft:attribute_modifiers",
            "minecraft:damage","minecraft:max_damage","minecraft:unbreakable");

    public static StockItemUseData.Range savedMeleeRange(CompoundTag item) {
        var stack=savedMobComponents(item,MELEE_COMPONENTS);
        return stack!=null&&REGISTRY.effective(stack,Component.ATTACK_RANGE) instanceof StockItemUseData.Range r?r:null;
    }

    public static Stack savedMobAttributeItem(CompoundTag item) {
        return savedMobComponents(item,MOB_ATTRIBUTE_COMPONENTS);
    }

    private static final Set<String> MOB_ENCHANTMENTS=Set.of("minecraft:enchantments");
    public static Stack savedMobEnchantmentItem(CompoundTag item) {
        return savedMobComponents(item,MOB_ENCHANTMENTS);
    }

    private static Stack savedMobComponents(CompoundTag item,Set<String> accepted) {
        var fields=item.children();var project=new LinkedHashMap<String,Object>();
        if(fields.containsKey("id"))project.put("id",fields.get("id"));
        if(fields.containsKey("count"))project.put("count",fields.get("count"));
        if(fields.containsKey("components")){
            if(!(fields.get("components") instanceof CompoundTag patch))return null;
            var included=new LinkedHashMap<String,Tag>();var seen=new HashSet<String>();
            for(var entry:patch.children().entrySet()){
                var key=entry.getKey();boolean removed=key.startsWith("!");
                String name=whole(removed?key.substring(1):key);
                if(!accepted.contains(name))continue;
                if(!seen.add(name))return null;
                included.put(removed?"!"+name:name,entry.getValue());
            }
            if(!included.isEmpty())project.put("components",new CompoundTag(included));
        }
        var read=fromFields(project,true,true,new StockTree(true),0);
        return read.partial()?null:read.stack();
    }

    /** The live inventory accepts the stock book and presentation projection. */
    public static Read fromSavedPlay(CompoundTag input) { return fromSaved(input, true, true); }

    /** Already-owned stock persistence only. Guest, command and other supplied
     * NBT keep fromSavedPlay's original conservative projection, recursively. */
    public static Read fromOwnedStockPlay(CompoundTag input) {
        var root=new LinkedHashMap<String,Object>();root.putAll(input.children());
        return fromFields(root,true,true,new StockTree(false,true,true),0);
    }

    static Read fromSaved(CompoundTag input, boolean detached) {
        return fromSaved(input, detached, false);
    }

    private static Read fromSaved(CompoundTag input, boolean detached, boolean savedCosmetics) {
        var root = new LinkedHashMap<String, Object>();
        root.putAll(input.children());
        return fromFields(root, true, detached, new StockTree(false, savedCosmetics), 0);
    }

    // Detached data pack format: original JsonOps reads only present, typed component entries.
    /** Read a pinned data-pack stack with the same bounded component projection as saved stock. */
    public static Read fromDataPack(Map<?, ?> input) { return fromFields(input, false, true, new StockTree(false), 0); }

    /** Only the component-bearing stew result from the pinned ordinary recipe bundle. */
    public static Read fromPinnedStewResult(Map<?, ?> input) {
        if (!"minecraft:suspicious_stew".equals(input.get("id"))
                || !input.keySet().stream().allMatch(Set.of("id", "count", "components")::contains)
                || !(input.get("components") instanceof Map<?,?> patch)
                || !patch.keySet().equals(Set.of("minecraft:suspicious_stew_effects")))
            return Read.unsupported("not a pinned stock stew result");
        return fromFields(input, false, true, new StockTree(false, true), 0);
    }

    static Read fromOracleFields(Map<?, ?> input, boolean nbt) {
        return fromFields(input, nbt, true, new StockTree(true), 0);
    }

    private static final class StockTree {
        private final boolean extended, savedCosmetics, ownedOrnaments;
        private int nodes;
        StockTree(boolean extended) { this(extended, false); }
        StockTree(boolean extended, boolean savedCosmetics) {this(extended,savedCosmetics,false);}
        StockTree(boolean extended, boolean savedCosmetics,boolean ownedOrnaments) {
            this.extended = extended;
            this.savedCosmetics = savedCosmetics;
            this.ownedOrnaments=ownedOrnaments;
        }
        boolean take(int depth) {
            return depth <= ScalarItemStacks.BUNDLE_DEPTH && ++nodes <= ScalarItemStacks.STOCK_TREE_NODES;
        }
    }

    private static Read fromFields(Map<?, ?> root, boolean nbt, boolean detached, StockTree tree, int depth) {
        if (!tree.take(depth)) return Read.unsupported("stock stacked bundle tree exceeds bounds");
        Object rawId = root.get("id");
        if (rawId == null) return Read.invalid("No key id in MapLike[" + displayMap(root, nbt) + "]", false);
        String entry = rawId instanceof StringTag s ? s.value() : rawId instanceof String s ? s : null;
        if (entry == null) return Read.invalid(nbt ? "Not a string" : "Not a string: " + display(rawId, false), false);
        String itemName = whole(entry);
        if (!itemName.matches("[a-z0-9_.-]+:[a-z0-9_./-]+")) return Read.unsupported("item identifier grammar outside stock subset");
        Integer item = ITEMS.get(itemName);
        if (item == null) return Read.invalid("Unknown registry key in ResourceKey[minecraft:root / minecraft:item]: " + itemName, false);
        if (item == 0) return Read.invalid("Item must not be minecraft:air", false);
        Object rawCount = root.get("count");
        if (rawCount == null && root.containsKey("count")) return Read.unsupported("explicit null stock count");
        int count = 1;
        if (rawCount != null) {
            var value = intValue(rawCount, nbt);
            if (value == null) return Read.invalid(nbt ? "Not a number"
                    : "Not a number: " + display(rawCount, false), true);
            count = value;
        }
        if (count < 1 || count > 99) return Read.invalid("Value must be within range [1;99]: " + count, true);
        Object rawPatch = root.get("components");
        if (rawPatch == null) {
            return root.containsKey("components") ? Read.unsupported("explicit null stock component patch")
                    : Read.ok(new Stack(item, count, List.of()));
        }
        Map<?, ?> patch = rawPatch instanceof CompoundTag tag ? tag.children() : rawPatch instanceof Map<?, ?> m ? m : null;
        if (patch == null) return tree.extended
                ? Read.invalid((nbt ? "Not a map: " : "Not a JSON object: ") + display(rawPatch, nbt), true)
                : Read.unsupported("component patch is not a supported map");
        if (patch.size() > (tree.extended ? ScalarItemStacks.DETACHED_PATCH_BUDGET : ScalarItemStacks.PATCH_BUDGET)) return Read.unsupported("stock component patch exceeds implementation bound");
        var changes = new ArrayList<Change>();
        var seen = EnumSet.noneOf(Component.class);
        var savedKeys = new LinkedHashSet<String>();
        var failed = new LinkedHashMap<String,Object>();
        String diagnostic = null;
        for (var e : patch.entrySet()) {
            if (!(e.getKey() instanceof String key)) return Read.unsupported("component map key");
            boolean remove = key.startsWith("!");
            String rawName = remove ? key.substring(1) : key;
            String canonical = tree.extended ? BlockEntitySaveOracle.parseId(rawName).id() : whole(rawName);
            Object value = e.getValue();
            if (tree.extended) {
                String bad = null;
                if (canonical == null || StockItemUtility.componentId(canonical) == -1)
                    bad = "No component with type: '" + canonical + "'";
                else if (WIRE_ONLY.contains(canonical)) bad = "'" + canonical + "' is not a persistent component";
                if (bad != null) {
                    failed.put(key, value);
                    diagnostic = StockItemText.prepend(diagnostic, bad + "; " + bad);
                    continue;
                }
            }
            Component type = COMPONENTS.get(canonical);
            boolean livePot = tree.savedCosmetics && type == Component.POT_DECORATIONS;
            boolean liveStew = tree.savedCosmetics && type == Component.SUSPICIOUS_STEW_EFFECTS;
            boolean liveStatue=tree.savedCosmetics&&type==Component.BLOCK_STATE;
            boolean liveBannerTooltip=tree.savedCosmetics&&type==Component.TOOLTIP_DISPLAY;
            boolean liveExplorerTarget=tree.savedCosmetics&&type==Component.MAP_DECORATIONS;
            boolean liveShulkerLoot=tree.savedCosmetics&&type==Component.CONTAINER_LOOT;
            boolean liveHeadSound=tree.savedCosmetics&&type==Component.NOTE_BLOCK_SOUND;
            boolean liveCooldown=tree.savedCosmetics&&type==Component.USE_COOLDOWN;
            boolean liveTrim=tree.ownedOrnaments&&type==Component.TRIM;
            boolean liveHorn=tree.ownedOrnaments&&type==Component.INSTRUMENT;
            if (type == null || !detached && detachedOnly(type)
                    || !tree.extended && oracleOnly(type) && !(livePot || liveStew || liveStatue || liveBannerTooltip || liveShulkerLoot || liveHeadSound || liveExplorerTarget || liveCooldown || liveTrim || liveHorn || tree.savedCosmetics
                            && (type.savedCosmetic() || type == Component.LOCK)))
                return Read.unsupported("stock item component is outside the scalar subset");
            if (!tree.extended && !seen.add(type)) return Read.unsupported("ambiguous duplicate stock component");
            if(liveTrim&&remove)return Read.unsupported("cannot remove live stock trim component");
            if(liveHorn&&remove)return Read.unsupported("cannot remove live stock instrument component");
            if(liveCooldown&&remove)return Read.unsupported("cannot remove live direct cooldown component");
            if(liveStatue&&remove)return Read.unsupported("cannot remove live statue pose");
            if(liveBannerTooltip&&remove)return Read.unsupported("cannot remove live banner tooltip");
            if(liveExplorerTarget&&remove)return Read.unsupported("cannot remove live exploration target component");
            if(liveShulkerLoot&&remove)return Read.unsupported("cannot remove live shulker loot table");
            if(liveHeadSound&&remove)return Read.unsupported("cannot remove live head sound");
            if (liveStew && (remove || count != 1 || !itemName.equals("minecraft:suspicious_stew")))
                return Read.unsupported("invalid live stew result patch");
            Value typed = null;
            String why = null;
            if (livePot) {
                if (remove || !itemName.equals("minecraft:decorated_pot"))
                    return Read.unsupported("invalid live decorated pot patch");
                typed = readStockPot(value, tree, depth);
                if (typed == null) return Read.unsupported("only plain stock sherds belong to a live decorated pot");
            } else if (remove || type == Component.UNBREAKABLE || type == Component.WAXED
                    || type == Component.GLIDER || type == Component.INTANGIBLE_PROJECTILE) {
                if (value instanceof CompoundTag || value instanceof Map<?, ?>) {
                    if (!remove) typed = UnitValue.INSTANCE;
                } else why = (nbt ? "Not a map: " : "Not a JSON object: ") + display(value, nbt);
            } else if (type == Component.CUSTOM_NAME) {
                if (detached) {
                    var label = readPassiveCustomName(value, nbt, tree.extended || tree.savedCosmetics);
                    if (label == null) return Read.unsupported(tree.extended || tree.savedCosmetics
                            ? "item label outside the passive literal subset" : "only bounded plain stock item labels are supported");
                    typed = label.value(); why = label.error();
                } else {
                    String text = literal(value);
                    if (text == null) return Read.unsupported("only bounded plain stock item labels are supported");
                    typed = new ItemLiteral(text);
                }
            } else if (type == Component.LORE && tree.extended) {
                List<?> entries=nbt && value instanceof Tag raw ? ChunkSidecarNbt.elements(raw) : StockItemText.elements(value,nbt);
                if (entries==null) {
                    if (nbt && value instanceof StringTag) why=StockItemText.notList(value,true);
                    else return Read.unsupported("lore outside the passive literal list subset");
                } else {
                    if (entries.size()>StockItemLabel.MAX_LORE_LINES) {
                        failed.put(key, value);
                        diagnostic = StockItemText.prepend(diagnostic, "List is too long: " + entries.size()
                                + ", expected range [0-" + StockItemLabel.MAX_LORE_LINES + "]");
                        continue;
                    }
                    var lore=readPassiveLore(entries,nbt);
                    if (lore==null) return Read.unsupported("lore line outside the passive literal subset");
                    typed=lore.value(); why=lore.error();
                }
            } else if (type == Component.LORE) {
                List<?> entries = detached ? StockItemText.elements(value, nbt)
                        : value instanceof ListTag tag ? tag.elements() : value instanceof List<?> list ? list : null;
                if (entries == null || entries.size() > ScalarItemStacks.ITEM_LORE_LINES)
                    return Read.unsupported("only bounded lists of plain stock item lore are supported");
                var lines = new ArrayList<String>(entries.size());
                for (Object lineValue : entries) {
                    if (detached) {
                        var line = StockItemText.read(lineValue, nbt);
                        if (line == null || line.text() != null && !line.text().siblings().isEmpty())
                            return Read.unsupported("lore line outside the plain literal subset");
                        if (line.error() != null) why = StockItemText.prepend(why,line.error());
                        else lines.add(line.text().text());
                    } else {
                        String text = literal(lineValue);
                        if (text == null) return Read.unsupported("lore line outside the plain literal subset");
                        lines.add(text);
                    }
                }
                typed = new ItemLore(lines);
            } else if (type == Component.LOCK) {
                var fields = record(value);
                if(tree.extended && fields!=null) {
                    Tag raw=nbt && value instanceof Tag t?t:metadataJson(value,0);
                    if(raw instanceof CompoundTag compound) {
                        var parsed=BlockSavedItems.lock(compound,depth,ignored->null);
                        why=parsed.error();
                        if(why!=null && !nbt && fields.containsKey("components")) {
                            int missed=why.lastIndexOf(" missed input: ");
                            if(missed>=0) why=why.substring(0,missed)+" missed input: "+display(fields.get("components"),false);
                        }
                        if(parsed.value() instanceof CompoundTag normalized) fields=normalized.children();
                    }
                }
                var lock = fields == null ? null : StockItemLock.fromFields(fields);
                if (lock == null) return Read.unsupported("lock predicate outside the detached literal subset");
                typed = lock;
            } else if (type == Component.PROFILE) {
                var profile = parseDisplayProfile(value, nbt, tree.extended||tree.savedCosmetics&&itemName.equals("minecraft:player_head"));
                if (profile != null) typed = profile;
                else if (tree.extended) {
                    var parsed = StockDisplayFields.read(value, nbt);
                    if (parsed == null) return Read.unsupported("outside the detached display fields");
                    typed = parsed.value();
                    why = parsed.error();
                } else return Read.unsupported("only stock item display name and UUID are supported");
            } else if (type == Component.CONTAINER) {
                List<?> entries = value instanceof ListTag tag ? tag.elements() : value instanceof List<?> list ? list : null;
                if (entries == null || entries.size() > ScalarItemStacks.CONTAINER_WIDTH) {
                    return Read.unsupported("stock container template count outside bounds");
                }
                int width = 0;
                var occupied = new LinkedHashMap<Integer, Stack>();
                for (Object child : entries) {
                    Map<?, ?> fields = child instanceof CompoundTag tag ? tag.children() : child instanceof Map<?, ?> map ? map : null;
                    if (fields == null) return Read.unsupported("stock container slot needs a record");
                    Object slotValue = fields.get("slot");
                    Integer slot = slotValue == null ? null : intValue(slotValue, nbt);
                    Object rawItem = fields.get("item");
                    Map<?, ?> itemFields = rawItem instanceof CompoundTag tag ? tag.children()
                            : rawItem instanceof Map<?, ?> map ? map : null;
                    if (tree.extended && slot != null && (slot < 0 || slot >= ScalarItemStacks.CONTAINER_WIDTH)) {
                        why = StockItemText.prepend(why, "Value " + slot + " outside of range [0:255]");
                        continue;
                    }
                    if (slot == null || slot < 0 || slot >= ScalarItemStacks.CONTAINER_WIDTH || !tree.extended && itemFields == null)
                        return Read.unsupported("stock container slot outside bounds or no supported template");
                    var decoded = tree.extended ? readTemplate(rawItem, nbt, tree, depth)
                            : fromFields(itemFields, nbt, detached, tree, depth + 1);
                    if (decoded == null || decoded.status() == Read.DecodedStatus.UNSUPPORTED)
                        return Read.unsupported("container has a child outside the stock template subset");
                    if (decoded.status() == Read.DecodedStatus.INVALID) {
                        if (!tree.extended) return Read.unsupported("container has a child outside the stock template subset");
                        why = StockItemText.prepend(why, decoded.diagnostic());
                        continue;
                    }
                    if (decoded.stack() == null) return Read.unsupported("empty stock container template");
                    occupied.put(slot, decoded.stack()); // native fromSlots keeps the later duplicate
                    width = Math.max(width, slot + 1);
                }
                typed = new ContainerValue(width, occupied);
            } else if (type == Component.BUNDLE_CONTENTS) {
                List<?> entries = value instanceof ListTag tag ? tag.elements() : value instanceof List<?> list ? list : null;
                if (entries == null || entries.size() > ScalarItemStacks.BUNDLE_ENTRIES) {
                    return Read.unsupported("stock bundle template count outside bounds");
                }
                var contents = new ArrayList<Stack>(entries.size());
                for (Object child : entries) {
                    Map<?, ?> fields = child instanceof CompoundTag tag ? tag.children() : child instanceof Map<?, ?> map ? map : null;
                    if (!tree.extended && fields == null) return Read.unsupported("stock bundle child is not a supported item template");
                    var decoded = tree.extended ? readTemplate(child, nbt, tree, depth) : fromFields(fields, nbt, detached, tree, depth + 1);
                    if (decoded == null || decoded.status() == Read.DecodedStatus.UNSUPPORTED || !tree.extended && decoded.stack() == null)
                        return Read.unsupported("bundle has a child outside the stock template subset");
                    if (decoded.status() == Read.DecodedStatus.INVALID) why = StockItemText.prepend(why, decoded.diagnostic());
                    else if (decoded.stack() == null) return Read.unsupported("empty stock bundle template");
                    else contents.add(decoded.stack());
                }
                typed = new BundleValue(contents);
            } else if (type.enchantments()) {
                var enchantments = readEnchantments(value, nbt, tree.extended);
                if (enchantments == null) return Read.unsupported("stock enchantment map outside bounds or registry");
                typed = enchantments.value();
                why = enchantments.error();
            } else if (type == Component.ITEM_NAME) {
                var label=readPassiveItemName(value,nbt,tree.extended);
                if (label==null) return Read.unsupported("item name outside the passive stock subset");
                typed=label.value(); why=label.error();
            } else if (type == Component.ITEM_MODEL) {
                String id = string(value);
                if (id == null || !ScalarItemStacks.stockModelId(whole(id)))
                    return Read.unsupported("item model requires a stock identifier shape");
                typed = new ItemModel(whole(id));
            } else if (type == Component.RARITY) {
                String rarity = string(value);
                if (rarity == null) {
                    if (!tree.extended) return Read.unsupported("item rarity requires a stock enum name");
                    why = nbt ? "Not a string" : "Not a string: " + display(value, false);
                } else {
                    typed = ItemRarity.fromSaved(rarity);
                    if (typed == null) why = "Unknown element name: " + rarity;
                }
            } else if (type == Component.DYE || type == Component.BASE_COLOR) {
                String color = string(value);
                if (color == null) why = nbt ? "Not a string" : "Not a string: " + display(value, false);
                else {
                    typed = DyeColor.fromSaved(color);
                    if (typed == null) why = "Unknown element name: " + color;
                }
            } else if (type == Component.CUSTOM_MODEL_DATA) {
                typed = readModelData(value, nbt, tree.savedCosmetics);
                if (typed == null) return Read.unsupported("malformed or oversized model data channel");
            } else if (type == Component.CUSTOM_DATA || type == Component.BUCKET_ENTITY_DATA) {
                typed = readMetadata(value,nbt);
                if (typed==null) {
                    if (tree.extended && type==Component.CUSTOM_DATA && nbt && value instanceof Tag tag)
                        why=customDataDiagnostic(tag);
                    if (why==null) return Read.unsupported("stock item metadata outside the bounded compound subset");
                }
            } else if (type == Component.BLOCK_STATE) {
                var fields=record(value);
                if (fields==null) return Read.unsupported("stock item block properties require a string map");
                var properties=new LinkedHashMap<String,String>();
                for (var property:fields.entrySet()) {
                    if (!(property.getKey() instanceof String name))
                        return Read.unsupported("stock item block property key");
                    String propertyValue=string(property.getValue());
                    if (propertyValue==null) {
                        String error=nbt?"Not a string":"Not a string: "+display(property.getValue(),false);
                        why=StockItemText.prepend(why,error+" missed input: "
                                +displayMap(Collections.singletonMap(name,property.getValue()),nbt));
                    } else properties.put(name,propertyValue);
                }
                try { typed=new StockItemMetadata.Properties(properties); }
                catch (IllegalArgumentException outside) { return Read.unsupported("stock item block properties outside bounds"); }
                if(liveStatue&&!ScalarItemStacks.liveBlockState(itemName,typed))
                    return Read.unsupported("live block state must be a pinned statue or hive property");
            } else if (type == Component.TOOLTIP_STYLE || type == Component.NOTE_BLOCK_SOUND) {
                typed = PresentationId.parse(string(value));
                if (typed == null) return Read.unsupported("invalid stock presentation identifier");
            } else if (type.variant() != null) {
                String variant = string(value);
                if (variant == null) why = nbt ? "Not a string" : "Not a string: " + display(value, false);
                else {
                    typed = type.variant().fromSaved(variant);
                    if (typed == null) why = type.variant().registry() == null ? "Unknown element name: " + variant
                            : "Failed to get element " + whole(variant) + " from registry minecraft:" + type.variant().registry();
                }
            } else if (type == Component.USE_EFFECTS) {
                var fields = record(value);
                if (fields == null || !fields.keySet().stream()
                        .allMatch(Set.of("can_sprint", "interact_vibrations", "speed_multiplier")::contains))
                    return Read.unsupported("item use effects outside the stock record subset");
                Boolean sprint = booleanField(fields, "can_sprint", nbt, false);
                Boolean vibration = booleanField(fields, "interact_vibrations", nbt, true);
                Object rawSpeed = fields.get("speed_multiplier");
                Float speed = fields.containsKey("speed_multiplier") ? floatValue(rawSpeed, nbt) : Float.valueOf(0.2F);
                if (sprint == null || vibration == null) return Read.unsupported("stock use effects require flag values");
                if (speed == null) why = numberError(rawSpeed, nbt);
                else if (!(speed >= 0 && speed <= 1)) why = "Value " + speed + " outside of range [0.0:1.0]";
                else typed = new StockItemTuning.UseEffects(sprint, vibration, speed);
            } else if (type == Component.MINIMUM_ATTACK_CHARGE) {
                Float charge = floatValue(value, nbt);
                if (charge == null) why = numberError(value, nbt);
                else if (!(charge >= 0 && charge <= 1)) why = "Value must be within range [0.0;1.0]: " + charge;
                else typed = new StockItemTuning.Charge(charge);
            } else if (type == Component.DAMAGE_TYPE) {
                String name = string(value);
                if (name == null) why = nbt ? "Not a string" : "Not a string: " + display(value, false);
                else {
                    typed = StockItemTuning.DamageType.parse(name);
                    if (typed == null) why = "Failed to get element " + whole(name) + " from registry minecraft:damage_type";
                }
            } else if (type == Component.BLOCK_TRANSFORMER) {
                String name = string(value);
                if (name == null) why = stringError(value, nbt);
                else {
                    var parsed = BlockEntitySaveOracle.parseId(name);
                    typed = StockItemTuning.Transformer.parse(parsed.id());
                    if (typed == null) why = parsed.id() == null ? parsed.error()
                            : "Failed to get element " + parsed.id() + " from registry minecraft:block_transformer";
                }
            } else if (type.blockFilter()) {
                var selection = readStoredBlockFilter(value,nbt);
                if (selection == null) return Read.unsupported("block selector outside the passive stock subset");
                typed = selection.value();
                why = selection.error();
            } else if (type.worldData()) {
                var decoded = readWorldData(type, value, nbt);
                if (decoded == null) return Read.unsupported("world data outside the passive stock subset");
                typed = decoded.value();
                why = decoded.error();
            } else if (type.combatData()) {
                typed = readCombatData(type, value, nbt);
                if (typed == null) return Read.unsupported("stored combat data outside the passive stock subset");
            } else if (type.equipmentData()) {
                var equipment = readEquipment(type, value, nbt);
                if (equipment == null) return Read.unsupported("equipment data outside the passive stock subset");
                typed = equipment.value();
                why = equipment.error();
            } else if (type.useData()) {
                var use = readUseData(type, value, nbt);
                if (use == null) return Read.unsupported("item use metadata outside the passive stock subset");
                typed = use.value();
                why = use.error();
            } else if (type.effectsData()) {
                var effects = readEffectData(type, value, nbt);
                if (effects == null) return Read.unsupported("effect data outside the passive stock component subset");
                typed = effects.value();
                why = effects.error();
            } else if (type.signText()) {
                var sign = readSign(value, nbt);
                if (sign == null) return Read.unsupported("sign side outside the passive stock text subset");
                typed = sign.value();
                why = sign.error();
            } else if (type.attributeData()) {
                var attributes = readAttributes(type, value, nbt);
                if (attributes == null) return Read.unsupported("attribute data outside the passive stock component subset");
                typed = attributes.value();
                why = attributes.error();
            } else if (type.stockContents()) {
                var content = readContents(type, value, nbt, tree, depth);
                if (content == null) return Read.unsupported("item contents outside the bounded stock component subset");
                typed = content.value();
                why = content.error();
            } else if (type.ornament()) {
                var ornament = readOrnament(type, value, nbt);
                if (ornament == null) return Read.unsupported("ornament outside the bounded stock component subset");
                typed = ornament.value();
                if (tree.savedCosmetics && typed instanceof StockItemOrnaments.Banner banner && !banner.namedLayers())
                    return Read.unsupported("live inventory only carries named stock banner patterns");
                why = ornament.error();
            } else if (type.utility()) {
                var utility = readUtility(type, value, nbt);
                if (utility == null) return Read.unsupported("utility data outside the bounded stock component subset");
                typed = utility.value();
                why = utility.error();
            } else if (type == Component.MAP_ID) {
                Integer id = intValue(value, nbt);
                if (id == null) why = nbt ? "Not a number" : "Not a number: " + display(value, false);
                else typed = new NumberValue(id);
            } else if (type == Component.DYED_COLOR) {
                var color = readDyedColor(value, nbt, tree.extended);
                typed = color.value();
                why = color.error();
                if (typed == null && why == null) return Read.unsupported("dyed color requires a stock integer or RGB vector");
            } else if (type == Component.BREAK_SOUND) {
                String sound = string(value);
                int id = sound == null ? -1 : REGISTRY.stockBreakSoundId(whole(sound));
                if (id < 0) return Read.unsupported("break sound requires a named stock sound");
                typed = new BreakSound(id);
            } else if (type == Component.WRITABLE_BOOK || type == Component.WRITTEN_BOOK) {
                var book = StockBooks.read(value, nbt, type == Component.WRITTEN_BOOK);
                if (book == null && tree.extended && type == Component.WRITTEN_BOOK) book = StockBooks.readStyled(value, nbt);
                if (book == null) return Read.unsupported("book outside the passive stock text subset");
                typed = book.book();
                why = book.error();
            } else if (type == Component.BEES) {
                typed = readHive(value, nbt);
                if (typed == null && (tree.extended||tree.savedCosmetics)) {
                    var hive = readStoredHive(value, nbt);
                    if (hive != null) {
                        typed = hive.value();
                        why = hive.error();
                    }
                }
                if (typed == null && why == null) return Read.unsupported("bee data outside the passive stock subset");
                if(tree.savedCosmetics&&!ScalarItemStacks.liveStoredBees(itemName,typed))
                    return Read.unsupported("live bees must belong to a stock hive");
            } else if (type == Component.FIREWORK_EXPLOSION || type == Component.FIREWORKS) {
                typed = type == Component.FIREWORK_EXPLOSION ? parseExplosion(value, nbt, tree.extended) : parseFireworks(value, nbt, tree.extended);
                if (typed == null && tree.extended && type == Component.FIREWORK_EXPLOSION)
                    why = fireworkExplosionError(value, nbt);
                if (typed == null && why == null) return Read.unsupported("unsupported stock firework component");
                if (tree.savedCosmetics && itemName.equals("minecraft:firework_rocket")
                        && Fireworks.STOCK_ROCKET.equals(typed)) continue;
            } else if (type == Component.POTION_CONTENTS) {
                typed = parsePotion(value, nbt, tree.extended);
                if (typed == null) {
                    why = tree.extended ? potionDiagnostic(value, nbt) : null;
                    if (why == null) return Read.unsupported("only bounded stock custom potion effects are projected");
                }
            } else if (type == Component.OMINOUS_BOTTLE_AMPLIFIER) {
                Integer amplifier = intValue(value, nbt);
                if (amplifier == null) why = numberError(value, nbt);
                else if (amplifier < 0 || amplifier > 4) why = "Value must be within range [0;4]: " + amplifier;
                else typed = new NumberValue(amplifier);
            } else if (type == Component.POTION_DURATION_SCALE) {
                Float scale = floatValue(value, nbt);
                if (scale == null) why = numberError(value, nbt);
                else if (scale < 0 || !Float.isFinite(scale)) why = "Value must be non-negative: " + scale;
                else typed = new DurationScale(scale);
            } else if (type == Component.SUSPICIOUS_STEW_EFFECTS) {
                var stew = parseStew(value, nbt);
                if (stew == null || liveStew && !stew.pinnedRecipe())
                    return Read.unsupported("only bounded stock stew effects are projected");
                typed = stew;
            } else if (type == Component.FOOD) {
                typed = parseFood(value, nbt);
                if (typed == null) return Read.unsupported("food requires stock nutrition, saturation and optional always-eat flag");
            } else if (type == Component.GLINT_OVERRIDE) {
                Double number = nbt && value != null ? nbtNumber(value) : null;
                if (nbt && number != null) typed = new FlagValue(number != 0);
                else if (!nbt && value instanceof Boolean b) typed = new FlagValue(b);
                else if (tree.extended) why = booleanError(value, nbt);
                else return Read.unsupported("stock boolean must have native source type");
            } else {
                Integer number = intValue(value, nbt);
                if (number == null) return Read.unsupported("stock number must have native source type");
                why = switch (type) {
                    case MAX_STACK_SIZE -> number < 1 || number > 99 ? "Value must be within range [1;99]: " + number : null;
                    case MAX_DAMAGE -> number < 1 ? "Value must be positive: " + number : null;
                    case DAMAGE, REPAIR_COST -> number < 0 ? "Value must be non-negative: " + number : null;
                    default -> throw new IllegalStateException("unclassified scalar component");
                };
                typed = new NumberValue(number);
            }
            if (tree.extended) {
                if ((why == null || typed != null) && !savedKeys.add(remove ? "!" + canonical : canonical))
                    why = "Duplicate entry for key: '" + (remove ? "!" : "") + canonical + "'";
                if (why != null) {
                    failed.put(key, value);
                    diagnostic = StockItemText.prepend(diagnostic, why);
                    continue;
                }
            }
            if(liveTrim&&!ScalarItemStacks.liveStockTrim(itemName,count,typed))
                return Read.unsupported("live trim must have two named stock holders on one stock armor item");
            if(liveHorn&&!ScalarItemStacks.liveStockHorn(itemName,count,typed))
                return Read.unsupported("live instrument must be a named stock holder on one goat horn");
            if(liveCooldown&&!ScalarItemStacks.liveDirectCooldown(itemName,typed))
                return Read.unsupported("live cooldown must belong to an admitted direct stock use");
            if(liveExplorerTarget&&!ScalarItemStacks.liveExplorerTarget(itemName,typed))
                return Read.unsupported("live map decoration must be a stock exploration target");
            if(liveHeadSound&&!ScalarItemStacks.liveHeadSound(itemName,typed))
                return Read.unsupported("live note block sound must belong to a player head");
            if(liveShulkerLoot&&!ScalarItemStacks.liveShulkerLoot(itemName,typed))
                return Read.unsupported("live container loot table must belong to a stock shulker");
            if(liveBannerTooltip&&!ScalarItemStacks.liveBannerTooltip(itemName,typed))
                return Read.unsupported("live tooltip must belong to a stock banner");
            if (why != null) {
                if (diagnostic != null) return Read.unsupported("multiple invalid scalar component fields");
                diagnostic = why + " missed input: " + displayMap(Collections.singletonMap(key, value), nbt);
            } else changes.add(new Change(type, typed));
        }
        if (diagnostic != null) {
            if (tree.extended) diagnostic += " missed input: " + displayMap(failed, nbt);
            return Read.invalid(diagnostic, true);
        }
        if (nbt) orderSavedComponents(changes);
        return Read.ok(new Stack(item, count, changes));
    }

    /** Restore the component order used when vanilla constructs bucket and ominous banner stacks. */
    private static void orderSavedComponents(List<Change> changes) {
        var bucketOrder = List.of(Component.CUSTOM_NAME, Component.BUCKET_ENTITY_DATA, Component.SALMON_SIZE,
                Component.TROPICAL_FISH_PATTERN, Component.TROPICAL_FISH_BASE_COLOR,
                Component.TROPICAL_FISH_PATTERN_COLOR, Component.SULFUR_CUBE_CONTENT);
        if (changes.stream().anyMatch(c -> c.component() == Component.BUCKET_ENTITY_DATA)
                && changes.stream().allMatch(c -> c.value() != null && bucketOrder.contains(c.component()))) {
            changes.sort(java.util.Comparator.comparingInt(c -> bucketOrder.indexOf(c.component())));
            return;
        }
        var bannerOrder = List.of(Component.BANNER_PATTERNS, Component.TOOLTIP_DISPLAY, Component.ITEM_NAME, Component.RARITY);
        if (changes.size() != bannerOrder.size()
                || !changes.stream().allMatch(c -> c.value() != null && bannerOrder.contains(c.component()))) return;
        boolean ominous = changes.stream().anyMatch(c -> c.component() == Component.ITEM_NAME
                && c.value() instanceof ItemName name && name.translated()
                && name.text().equals("block.minecraft.ominous_banner"));
        if (ominous) changes.sort(java.util.Comparator.comparingInt(c -> bannerOrder.indexOf(c.component())));
    }

    private static boolean oracleOnly(Component type) {
        return type == Component.LOCK || type.variant() != null || type.inertMetadata() || type.brewData() || type.tuning() || type.utility() || type.ornament() || type.stockContents() || type.attributeData() || type.signText() || type.effectsData() || type.useData() || type.equipmentData() || type.combatData() || type.worldData() || type.blockFilter() || type == Component.CUSTOM_MODEL_DATA
                || type == Component.NOTE_BLOCK_SOUND || type == Component.TOOLTIP_STYLE;
    }

    private static boolean detachedOnly(Component type) {
        if (oracleOnly(type)) return true;
        return switch (type) {
            case FOOD, POTION_CONTENTS, BEES, WRITABLE_BOOK, WRITTEN_BOOK, ITEM_NAME, ITEM_MODEL, RARITY, BREAK_SOUND, DYE, DYED_COLOR, BASE_COLOR, MAP_ID, FIREWORK_EXPLOSION, FIREWORKS -> true;
            default -> false;
        };
    }

    private record ColorInput(DyedColor value, String error) {}

    private static DyedColor readDyedColor(Object raw, boolean nbt) {
        return readDyedColor(raw, nbt, false).value();
    }

    private static ColorInput readDyedColor(Object raw, boolean nbt, boolean extended) {
        Integer number = intValue(raw, nbt);
        if (number != null) return new ColorInput(new DyedColor(number), null);
        List<?> channels = raw instanceof ListTag list ? list.elements()
                : extended && raw instanceof Tag tag ? ChunkSidecarNbt.elements(tag)
                : raw instanceof List<?> list ? list : null;
        if (channels == null) return new ColorInput(null, extended
                ? colorEitherError(raw, nbt, StockItemText.notList(raw, nbt)) : null);
        if (channels.size() > 256) return new ColorInput(null, null);
        String error = null;
        int seen = 0;
        int rgb = 0xff000000;
        for (Object part : channels) {
            Float channel = floatValue(part, nbt);
            if (channel == null) {
                error = StockItemText.prepend(error, numberError(part, nbt));
                continue;
            }
            float scaled = channel * 255.0f;
            if (!Float.isFinite(scaled) || Math.abs(scaled) > 65535.0f) return new ColorInput(null, null);
            if (seen < 3) rgb |= ((int) Math.floor(scaled) & 255) << (16 - seen * 8);
            seen++;
        }
        if (seen != 3) {
            final String wrongSize = "Input is not a list of 3 elements";
            error = error == null ? wrongSize : error + "; " + wrongSize;
        }
        if (error != null) return new ColorInput(null, extended ? seen < 3
                ? colorEitherError(raw, nbt, error) : error : null);
        return new ColorInput(new DyedColor(rgb), null);
    }

    private static String colorEitherError(Object raw, boolean nbt, String error) {
        return "Failed to parse either. First: " + numberError(raw, nbt) + "; Second: " + error;
    }

    private static Utility readPassiveCustomName(Object value, boolean nbt, boolean styledAllowed) {
        var plain=StockItemText.read(value,nbt);
        if (plain!=null) return new Utility(plain.text(),plain.error());
        if (!styledAllowed) return null;
        var styled=StockItemText.styled(value,nbt);
        return styled==null?null:new Utility(styled.error()==null?new StockItemLabel(styled.tag()):null,styled.error());
    }

    private static Utility readPassiveItemName(Object value, boolean nbt, boolean styledAllowed) {
        var plain=readItemName(value);
        if (plain!=null) return new Utility(plain,null);
        if (!styledAllowed) return null;
        var styled=StockItemText.styled(value,nbt);
        return styled==null?null:new Utility(styled.error()==null?new StockItemLabel(styled.tag()):null,styled.error());
    }

    private static Utility readPassiveLore(List<?> entries, boolean nbt) {
        var lines=new ArrayList<StockItemLabel>(entries.size());
        String why=null;
        for (Object line:entries) {
            var plain=StockItemText.read(line,nbt);
            if (plain!=null) {
                if (plain.error()!=null) why=StockItemText.prepend(why,plain.error());
                else lines.add(new StockItemLabel(plain.text().saved()));
                continue;
            }
            var styled=StockItemText.styled(line,nbt);
            if (styled==null) return null;
            if (styled.error()!=null) why=StockItemText.prepend(why,styled.error());
            else lines.add(new StockItemLabel(styled.tag()));
        }
        return new Utility(lines.isEmpty()?ItemLore.EMPTY:new StockItemLabel.Lore(lines),why);
    }

    /**
     * Item-independent saved codecs for the explicitly bound named inventory.
     * Reuses the stock persistent parsers, not a substitute stock item, whose
     * default patch and authority would differ. Partial/unsupported reads fail.
     */
    // Persist only the existing bounded stock data codecs. A saved named
    // item cannot become a live stock stack or invoke any of these effects.
    private static final Set<Component> NAMED_GAMEPLAY_COMPONENTS=Set.of(
            Component.USE_COOLDOWN,Component.DAMAGE_RESISTANT,Component.WEAPON,Component.ATTACK_RANGE,
            Component.ENCHANTABLE,Component.REPAIRABLE,Component.PIERCING_WEAPON,Component.VILLAGER_FOOD,
            Component.TOOL,Component.EQUIPPABLE,Component.MOB_VISIBILITY,Component.BLOCKS_ATTACKS,Component.KINETIC_WEAPON,
            Component.CONSUMABLE,Component.DEATH_PROTECTION,
            Component.MINIMUM_ATTACK_CHARGE,Component.DAMAGE_TYPE,Component.BLOCK_TRANSFORMER,
            Component.GLIDER,Component.INTANGIBLE_PROJECTILE,Component.COMPOSTABLE,Component.COOKING_FUEL,Component.BREWING_FUEL,
            Component.FOOD,Component.POTION_CONTENTS,Component.POTION_DURATION_SCALE,Component.SUSPICIOUS_STEW_EFFECTS,
            Component.OMINOUS_BOTTLE_AMPLIFIER,Component.CAN_BREAK,Component.CAN_PLACE_ON);
    private static final Set<Component> NAMED_REMAINING_COMPONENTS=Set.of(
            Component.PROFILE,Component.LOCK,Component.BEES,Component.WRITABLE_BOOK,Component.WRITTEN_BOOK,
            Component.MAP_ID,Component.FIREWORK_EXPLOSION,Component.FIREWORKS,Component.BUCKET_ENTITY_DATA,
            Component.BLOCK_STATE,Component.LODESTONE_TRACKER,Component.DEBUG_STICK_STATE,Component.TRIM,
            Component.PROVIDES_TRIM_MATERIAL,Component.INSTRUMENT,Component.JUKEBOX_PLAYABLE,Component.BANNER_PATTERNS,
            Component.PROVIDES_BANNER_PATTERNS,Component.MAP_DECORATIONS,Component.SIGN_TEXT_FRONT,Component.SIGN_TEXT_BACK,
            Component.ENTITY_DATA,Component.BLOCK_ENTITY_DATA);
    static boolean namedAdditionalComponent(String name){
        Component type=COMPONENTS.get(name);
        return type!=null&&(type.variant()!=null||NAMED_GAMEPLAY_COMPONENTS.contains(type)||NAMED_REMAINING_COMPONENTS.contains(type));
    }

    // Native ItemPredicate saved representation, never evaluated here.
    // The existing strict stock saved predicate owner normalizes the
    // bounded literal/exact subset. A non-empty partial predicate, which
    // that owner cannot fully retain, must not be silently dropped.
    private static Utility namedSavedLock(Tag input) {
        if(!(input instanceof CompoundTag map)||!Set.of("items","count","components","predicates").containsAll(map.children().keySet()))return null;
        if(map.children().containsKey("predicates")&&!(map.children().get("predicates") instanceof CompoundTag empty&&empty.children().isEmpty()))return null;
        if(map.children().get("count") instanceof CompoundTag range&&!Set.of("min","max").containsAll(range.children().keySet()))return null;
        // Retain the bounded saved metadata gate before recursing through
        // any exact component values. No account/registry lookup or effect.
        new StockItemMetadata(map);
        if(reservedNamedMarker(map))return null;
        Set<String> tags=Set.of();
        if(map.children().get("items") instanceof StringTag filter&&filter.value().startsWith("#")){
            String id=BlockEntitySaveOracle.parseId(filter.value().substring(1)).id();
            if(id==null)return null;
            new StockItemUseData.References(StockItemUseData.Registry.ITEMS,id,List.of());
            tags=Set.of(id);
        }
        Set<String> known=tags;
        try {
            var parsed=BlockSavedItems.lock(map,registry->registry.equals("minecraft:item_tag")?known:null);
            if(parsed.error()!=null||!(parsed.value() instanceof CompoundTag normal))return null;
            return new Utility(StockItemLock.fromFields(normal.children()),null);
        }catch(UnsupportedOperationException unsupported){return null;}
    }
    private static boolean reservedNamedMarker(Tag t){
        if(t instanceof CompoundTag c){
            if(c.children().containsKey("calcite:item"))return true;
            for(Tag child:c.children().values())if(reservedNamedMarker(child))return true;
        }else if(t instanceof ListTag list){
            for(Tag child:list.elements())if(reservedNamedMarker(child))return true;
        }
        return false;
    }

    static Tag namedPersistentComponent(String name,Tag input)throws ProtocolException {
        var type=COMPONENTS.get(name);
        Utility decoded=null;
        try {
            if(type!=null&&type.variant()!=null){
                String variant=string(input);
                if(variant!=null)decoded=new Utility(type.variant().fromSaved(variant),null);
            }else if (type!=null) switch(type) {
                case ENCHANTMENTS,STORED_ENCHANTMENTS -> {
                    var enchantments=readEnchantments(input,true,true);
                    if(enchantments!=null) decoded=new Utility(enchantments.value(),enchantments.error());
                }
                case CUSTOM_NAME -> decoded=readPassiveCustomName(input,true,true);
                case ITEM_NAME -> decoded=readPassiveItemName(input,true,true);
                case ITEM_MODEL -> {
                    String id=string(input);
                    if(id!=null&&ScalarItemStacks.stockModelId(whole(id))) decoded=new Utility(new ItemModel(whole(id)),null);
                }
                case RARITY -> {
                    String rarity=string(input);
                    if(rarity!=null) decoded=new Utility(ItemRarity.fromSaved(rarity),null);
                }
                case LORE -> {
                    var entries=ChunkSidecarNbt.elements(input);
                    if(entries!=null&&entries.size()<=StockItemLabel.MAX_LORE_LINES) decoded=readPassiveLore(entries,true);
                }
                case CUSTOM_MODEL_DATA -> decoded=new Utility(readModelData(input,true,true),null);
                // Bounded item-independent saved values only: no live stack
                // or custom component/wire admission follows from these.
                case ATTACK_ANIMATION,INTERACT_ANIMATION,ATTRIBUTE_MODIFIERS -> decoded=readAttributes(type,input,true);
                case TOOLTIP_DISPLAY -> {
                    if(input instanceof CompoundTag fields&&Set.of("split_lines","hide_tooltip","hidden_components").containsAll(fields.children().keySet()))
                        decoded=readUtility(type,input,true);
                }
                case USE_EFFECTS -> {
                    var fields=record(input);
                    if(fields!=null&&Set.of("can_sprint","interact_vibrations","speed_multiplier").containsAll(fields.keySet())) {
                        Boolean sprint=booleanField(fields,"can_sprint",true,false);
                        Boolean vibration=booleanField(fields,"interact_vibrations",true,true);
                        Float speed=fields.containsKey("speed_multiplier")?floatValue(fields.get("speed_multiplier"),true):Float.valueOf(0.2F);
                        if(sprint!=null&&vibration!=null&&speed!=null&&speed>=0&&speed<=1)
                            decoded=new Utility(new StockItemTuning.UseEffects(sprint,vibration,speed),null);
                    }
                }
                case BREAK_SOUND -> {
                    String sound=string(input);
                    int id=sound==null?-1:REGISTRY.stockBreakSoundId(whole(sound));
                    if(id>=0) decoded=new Utility(new BreakSound(id),null);
                }
                case TOOLTIP_STYLE,NOTE_BLOCK_SOUND -> decoded=new Utility(PresentationId.parse(string(input)),null);
                case DYE,BASE_COLOR -> {
                    String nameValue=string(input);
                    if(nameValue!=null) decoded=new Utility(DyeColor.fromSaved(nameValue),null);
                }
                case DYED_COLOR -> {
                    var color=readDyedColor(input,true,true);
                    if(color!=null) decoded=new Utility(color.value(),color.error());
                }
                case UNBREAKABLE,WAXED -> {
                    if(input instanceof CompoundTag) decoded=new Utility(UnitValue.INSTANCE,null);
                }
                case GLINT_OVERRIDE -> {
                    Double value=nbtNumber(input);
                    if(value!=null) decoded=new Utility(new FlagValue(value!=0),null);
                }
                // These two descriptors contain no child stack or loot/recipe
                // execution; their persistent codecs are item-independent.
                case RECIPES,CONTAINER_LOOT -> decoded=readContents(type,input,true,new StockTree(true),0);
                case USE_COOLDOWN,DAMAGE_RESISTANT,WEAPON,ATTACK_RANGE,ENCHANTABLE,REPAIRABLE,PIERCING_WEAPON,VILLAGER_FOOD ->
                        decoded=readUseData(type,input,true);
                case TOOL,EQUIPPABLE,MOB_VISIBILITY -> decoded=readEquipment(type,input,true);
                case BLOCKS_ATTACKS,KINETIC_WEAPON -> decoded=new Utility(readCombatData(type,input,true),null);
                case CONSUMABLE,DEATH_PROTECTION -> decoded=readEffectData(type,input,true);
                case MINIMUM_ATTACK_CHARGE -> {
                    Float charge=floatValue(input,true);
                    if(charge!=null&&charge>=0&&charge<=1)decoded=new Utility(new StockItemTuning.Charge(charge),null);
                }
                case DAMAGE_TYPE -> {
                    String value=string(input);
                    if(value!=null)decoded=new Utility(StockItemTuning.DamageType.parse(value),null);
                }
                case BLOCK_TRANSFORMER -> {
                    String value=documentId(input);
                    if(value!=null)decoded=new Utility(StockItemTuning.Transformer.parse(value),null);
                }
                case GLIDER,INTANGIBLE_PROJECTILE -> {
                    if(input instanceof CompoundTag)decoded=new Utility(UnitValue.INSTANCE,null);
                }
                case COMPOSTABLE,COOKING_FUEL,BREWING_FUEL -> decoded=readWorldData(type,input,true);
                case FOOD -> decoded=new Utility(parseFood(input,true),null);
                case POTION_CONTENTS -> decoded=new Utility(parsePotion(input,true,true),null);
                case POTION_DURATION_SCALE -> {
                    Float scale=floatValue(input,true);
                    if(scale!=null&&scale>=0&&Float.isFinite(scale))decoded=new Utility(new DurationScale(scale),null);
                }
                case SUSPICIOUS_STEW_EFFECTS -> decoded=new Utility(parseStew(input,true),null);
                case OMINOUS_BOTTLE_AMPLIFIER -> {
                    Integer amplifier=intValue(input,true);
                    if(amplifier!=null&&amplifier>=0&&amplifier<=4)decoded=new Utility(new NumberValue(amplifier),null);
                }
                case CAN_BREAK,CAN_PLACE_ON -> decoded=readStoredBlockFilter(input,true);
                case PROFILE -> {
                    var profile=parseDisplayProfile(input,true,true);
                    if(profile!=null)decoded=new Utility(profile,null);
                    else {
                        var read=StockDisplayFields.read(input,true);
                        if(read!=null)decoded=new Utility(read.value(),read.error());
                    }
                }
                case LOCK -> decoded=namedSavedLock(input);
                case BEES -> {
                    var hive=readHive(input,true);
                    if(hive!=null)decoded=new Utility(hive,null);
                    else decoded=readStoredHive(input,true);
                }
                case WRITABLE_BOOK,WRITTEN_BOOK -> {
                    var read=StockBooks.read(input,true,type==Component.WRITTEN_BOOK);
                    if(read==null&&type==Component.WRITTEN_BOOK)read=StockBooks.readStyled(input,true);
                    if(read!=null)decoded=new Utility(read.book(),read.error());
                }
                case MAP_ID -> {
                    Integer id=intValue(input,true);
                    if(id!=null)decoded=new Utility(new NumberValue(id),null);
                }
                case FIREWORK_EXPLOSION -> decoded=new Utility(parseExplosion(input,true,false),null);
                case FIREWORKS -> decoded=new Utility(parseFireworks(input,true,false),null);
                case BUCKET_ENTITY_DATA -> {
                    var data=readMetadata(input,true);
                    if(data!=null&&!reservedNamedMarker(data.saved()))decoded=new Utility(data,null);
                }
                case BLOCK_STATE -> {
                    var fields=record(input);
                    if(fields!=null){
                        var props=new LinkedHashMap<String,String>();
                        for(var entry:fields.entrySet()){
                            String value=string(entry.getValue());
                            if(!(entry.getKey() instanceof String key)||value==null){props=null;break;}
                            props.put(key,value);
                        }
                        if(props!=null)decoded=new Utility(new StockItemMetadata.Properties(props),null);
                    }
                }
                case LODESTONE_TRACKER,DEBUG_STICK_STATE -> decoded=readUtility(type,input,true);
                case TRIM,PROVIDES_TRIM_MATERIAL,INSTRUMENT,JUKEBOX_PLAYABLE,BANNER_PATTERNS,PROVIDES_BANNER_PATTERNS,MAP_DECORATIONS ->
                        decoded=readOrnament(type,input,true);
                case SIGN_TEXT_FRONT,SIGN_TEXT_BACK -> decoded=readSign(input,true);
                case ENTITY_DATA,BLOCK_ENTITY_DATA -> decoded=readWorldData(type,input,true);
                default -> { }
            }
            if(decoded!=null&&decoded.error()==null&&decoded.value()!=null){
                Tag saved=savedComponent(decoded.value(),true);
                if(type==Component.LOCK||type==Component.ENTITY_DATA||type==Component.BLOCK_ENTITY_DATA||type==Component.BEES){
                    if(reservedNamedMarker(saved))throw new ProtocolException("reserved named carrier marker");
                }
                return saved;
            }
        } catch(IllegalArgumentException|UnsupportedOperationException unsupported) { /* same bounded detached codec subset */ }
        throw new ProtocolException("unsupported or invalid declared component "+name);
    }

    private record EnchantmentInput(Value value, String error) {}

    private static EnchantmentInput readEnchantments(Object value, boolean nbt, boolean extended) {
        var entries = record(value);
        if (entries == null) return extended ? new EnchantmentInput(null,
                (nbt ? "Not a map: " : "Not a JSON object: ") + display(value, nbt)) : null;
        if (entries.size() > ENCHANTMENTS.size()) return null;
        var levels = new LinkedHashMap<Integer, Integer>();
        var failed = new LinkedHashMap<String, Object>();
        String errors = null;
        for (var entry : entries.entrySet()) {
            if (!(entry.getKey() instanceof String key)) return null;
            Object rawLevel = entry.getValue();
            Integer level = intValue(rawLevel, nbt);
            String keyError = null;
            String name = whole(key);
            if (extended) {
                var parsed = BlockEntitySaveOracle.parseId(key);
                name = parsed.id();
                if (name == null) keyError = "Not a valid resource location: " + key + " " + parsed.error();
            }
            int id = name == null ? -1 : ENCHANTMENTS.index(name);
            if (id < 0 && keyError == null)
                keyError = "Failed to get element " + name + " from registry minecraft:enchantment";
            String levelError = level == null ? numberError(rawLevel, nbt) : level < 1 || level > 255
                    ? "Value " + level + " outside of range [1:255]" : null;
            String error = levelError == null ? keyError : keyError == null ? levelError : levelError + "; " + keyError;
            if (error == null) {
                if (!extended || !levels.containsKey(id)) {
                    levels.put(id, level);
                    continue;
                }
                error = "Duplicate entry for key: '" + name + "'";
            }
            if (!extended) return null;
            failed.put(key, rawLevel);
            errors = StockItemText.prepend(errors, error);
        }
        if (errors != null) return new EnchantmentInput(null, errors + " missed input: " + displayMap(failed, nbt));
        return new EnchantmentInput(ScalarItemStacks.enchantments(new StockItemEnchantments.Levels(levels)), null);
    }

    private static StockModelData readModelData(Object value, boolean nbt, boolean savedCosmetics) {
        var fields = record(value);
        if (fields == null || savedCosmetics && !Set.of("floats","flags","strings","colors").containsAll(fields.keySet()))
            return null;
        var floats = new ArrayList<Float>();
        var flags = new ArrayList<Boolean>();
        var strings = new ArrayList<String>();
        var colors = new ArrayList<Integer>();
        for (String channel : List.of("floats", "flags", "strings", "colors")) {
            if (!fields.containsKey(channel)) continue;
            Object raw = fields.get(channel);
            List<?> entries = raw instanceof Tag t ? ChunkSidecarNbt.elements(t) : raw instanceof List<?> list ? list : null;
            if (entries == null || entries.size() > StockModelData.MAX_ENTRIES) return null;
            for (Object entry : entries) {
                if (entry == null) return null;
                switch (channel) {
                    case "floats" -> {
                        Float f = floatValue(entry, nbt);
                        if (f == null || !Float.isFinite(f)) return null;
                        floats.add(f);
                    }
                    case "flags" -> {
                        if (nbt) {
                            var num = nbtNumber(entry);
                            if (num == null) return null;
                            flags.add(num != 0);
                        } else if (entry instanceof Boolean b) flags.add(b);
                        else return null;
                    }
                    case "strings" -> {
                        String str = string(entry);
                        if (str == null || str.length() > StockModelData.MAX_STRING) return null;
                        strings.add(str);
                    }
                    case "colors" -> {
                        var rgb = readDyedColor(entry, nbt);
                        if (rgb == null) return null;
                        colors.add(rgb.rgb());
                    }
                }
            }
        }
        return new StockModelData(floats, flags, strings, colors);
    }

    private record Utility(Value value, String error) {}

    private static Utility readStoredBlockFilter(Object raw,boolean nbt) {
        var entries = StockItemText.elements(raw,nbt);
        if (entries == null) {
            if (record(raw) == null) return null;
            entries = List.of(raw);
        }
        if (entries.isEmpty()) return new Utility(null,"Failed to parse either. First: List must have contents; Second: "
                + (nbt ? "Not a map: " : "Not a JSON object: ") + display(raw,nbt));
        if (entries.size() > StockItemBlockFilter.LIMIT) return null;
        var selectors = new ArrayList<StockItemBlockFilter.Selector>(entries.size());
        try {
            for (Object entry : entries) {
                var fields = record(entry);
                if (fields == null || !fields.keySet().stream().allMatch(Set.of("blocks","state")::contains)) return null;
                StockItemUseData.References refs = null;
                if (fields.containsKey("blocks")) {
                    Object rawBlocks = fields.get("blocks");
                    var names = StockItemText.elements(rawBlocks,nbt);
                    if (names != null) {
                        String invalid = null;
                        for (Object name : names) {
                            String text = string(name);
                            if (text == null) return null;
                            var id = BlockEntitySaveOracle.parseId(text);
                            if (id.error() != null)
                                invalid = StockItemText.prepend(invalid,"Not a valid resource location: " + text + " " + id.error());
                        }
                        if (invalid != null && entries.size() == 1) return new Utility(null,invalid);
                        if (invalid != null) return null;
                    }
                    refs = useReferences(rawBlocks,nbt,StockItemUseData.Registry.BLOCKS);
                    if (refs == null) return null;
                }
                Map<String,StockItemBlockFilter.Matcher> state = null;
                if (fields.containsKey("state")) {
                    var props = record(fields.get("state"));
                    if (props == null || props.size() > StockItemBlockFilter.LIMIT) return null;
                    state = new LinkedHashMap<>();
                    for (var e : props.entrySet()) {
                        if (!(e.getKey() instanceof String key)) return null;
                        String exact = string(e.getValue());
                        if (exact != null) state.put(key,new StockItemBlockFilter.Match(exact));
                        else {
                            var range = record(e.getValue());
                            if (range == null || !range.keySet().stream().allMatch(Set.of("min","max")::contains)) return null;
                            String min = string(range.get("min")), max = string(range.get("max"));
                            if (min == null && range.containsKey("min") || max == null && range.containsKey("max")) return null;
                            state.put(key,new StockItemBlockFilter.Range(min,max));
                        }
                    }
                }
                selectors.add(new StockItemBlockFilter.Selector(refs,state));
            }
            return new Utility(new StockItemBlockFilter(selectors),null);
        } catch (IllegalArgumentException outside) { return null; }
    }

    private static Utility readWorldData(Component type,Object raw,boolean nbt) {
        if (type == Component.ENTITY_DATA || type == Component.BLOCK_ENTITY_DATA)
            return readTypedWorld(raw,nbt,type == Component.BLOCK_ENTITY_DATA);
        var fields = record(raw);
        if (fields == null) return null;
        var kind = switch (type) {
            case COMPOSTABLE -> StockItemWorldData.FuelKind.COMPOST;
            case COOKING_FUEL -> StockItemWorldData.FuelKind.COOKING;
            case BREWING_FUEL -> StockItemWorldData.FuelKind.BREWING;
            default -> throw new IllegalStateException();
        };
        var keys = kind == StockItemWorldData.FuelKind.COMPOST ? Set.of(kind.amount()) : Set.of(kind.amount(),"speed_multiplier");
        if (!fields.keySet().equals(keys)) return null;
        Tag amount = resolvableWorld(fields.get(kind.amount()),nbt,false);
        Tag speed = fields.containsKey("speed_multiplier") ? resolvableWorld(fields.get("speed_multiplier"),nbt,true) : null;
        if (amount == null || fields.containsKey("speed_multiplier") && speed == null) return null;
        return new Utility(new StockItemWorldData.Fuel(kind,amount,speed),null);
    }

    private static Tag resolvableWorld(Object raw,boolean nbt,boolean floating) {
        if (raw == null) return null;
        String id = documentId(raw);
        if (id != null) return new StringTag(id);
        if (floating) {
            Float x = floatValue(raw,nbt);
            return x == null || !Float.isFinite(x) ? null : new FloatTag(x);
        }
        Integer x = intValue(raw,nbt);
        return x == null ? null : new IntTag(x);
    }

    private static Utility readTypedWorld(Object raw,boolean nbt,boolean block) {
        var data = readMetadata(raw,nbt);
        if (data == null) return null;
        var source = data.saved().children();
        Tag id = source.get("id");
        if (id == null) return new Utility(null,"Expected 'id' field in " + display(raw,nbt));
        if (!(id instanceof StringTag name)) return new Utility(null,"Not a string");
        var idValue = BlockEntitySaveOracle.parseId(name.value()).id();
        if (idValue == null) return null;
        if (StockItemWorldData.Typed.typeId(block,idValue) < 0)
            return new Utility(null,unknownRegistry(block ? "block_entity_type" : "entity_type", idValue));
        var fields = new HashMap<String,Tag>(16);
        source.forEach(fields::put);
        fields.remove("id");
        try { return new Utility(new StockItemWorldData.Typed(block,idValue,new CompoundTag(fields)), null); }
        catch (IllegalArgumentException outside) { return null; }
    }

    private static Utility readStoredHive(Object raw,boolean nbt) {
        var occupants = StockItemText.elements(raw,nbt);
        if (occupants == null || occupants.size() > ScalarItemStacks.HIVE_OCCUPANTS) return null;
        if (occupants.isEmpty()) return new Utility(HiveOccupants.EMPTY,null);
        var contents = new ArrayList<StockItemWorldData.Occupant>(occupants.size());
        for (Object value : occupants) {
            var fields = record(value);
            if (fields == null || !fields.keySet().equals(Set.of("entity_data","ticks_in_hive","min_ticks_in_hive"))) return null;
            var decoded = readTypedWorld(fields.get("entity_data"),nbt,false);
            if (decoded == null) return null;
            if (decoded.error() != null) return new Utility(null,decoded.error());
            var bee = (StockItemWorldData.Typed)decoded.value();
            if (!bee.name().equals("minecraft:bee")) return null;
            Integer ticks = combatInt(fields,"ticks_in_hive",nbt,0), minimum = combatInt(fields,"min_ticks_in_hive",nbt,0);
            if (ticks == null || minimum == null) return null;
            contents.add(new StockItemWorldData.Occupant(bee,ticks,minimum));
        }
        return new Utility(new StockItemWorldData.Hive(contents),null);
    }

    private static Value readCombatData(Component type, Object raw, boolean nbt) {
        var map = record(raw);
        if (map == null) return null;
        try {
            if (type == Component.KINETIC_WEAPON) {
                if (!map.keySet().stream().allMatch(Set.of("contact_cooldown_ticks","delay_ticks","dismount_conditions",
                        "knockback_conditions","damage_conditions","forward_movement","damage_multiplier","sound","hit_sound")::contains)) return null;
                Integer cooldown = combatInt(map,"contact_cooldown_ticks",nbt,10);
                Integer delay = combatInt(map,"delay_ticks",nbt,0);
                var dismount = combatCondition(map.get("dismount_conditions"),nbt);
                var knockback = combatCondition(map.get("knockback_conditions"),nbt);
                var damage = combatCondition(map.get("damage_conditions"),nbt);
                Float forward = effectFloat(map,"forward_movement",nbt,0F);
                Float multiplier = effectFloat(map,"damage_multiplier",nbt,1F);
                String sound = stockEffectsSound(map.get("sound")), hit = stockEffectsSound(map.get("hit_sound"));
                if (cooldown == null || delay == null || forward == null || multiplier == null
                        || map.containsKey("dismount_conditions") && dismount == null
                        || map.containsKey("knockback_conditions") && knockback == null || map.containsKey("damage_conditions") && damage == null
                        || map.containsKey("sound") && sound == null || map.containsKey("hit_sound") && hit == null) return null;
                return new StockItemCombatData.Kinetic(cooldown,delay,dismount,knockback,damage,forward,multiplier,sound,hit);
            }
            if (!map.keySet().stream().allMatch(Set.of("block_delay_seconds","disable_cooldown_scale","damage_reductions",
                    "item_damage","bypassed_by","block_sound","disabled_sound")::contains)) return null;
            Float delay = effectFloat(map,"block_delay_seconds",nbt,0F);
            Float cooldown = effectFloat(map,"disable_cooldown_scale",nbt,1F);
            var bypass = map.containsKey("bypassed_by") ? useReferences(map.get("bypassed_by"),nbt,StockItemUseData.Registry.DAMAGE) : null;
            String blockSound = stockEffectsSound(map.get("block_sound")), disabled = stockEffectsSound(map.get("disabled_sound"));
            if (delay == null || cooldown == null || map.containsKey("bypassed_by") && bypass == null
                    || map.containsKey("block_sound") && blockSound == null || map.containsKey("disabled_sound") && disabled == null) return null;
            var reductions = new ArrayList<StockItemCombatData.Reduction>();
            if (map.containsKey("damage_reductions")) {
                var entries = StockItemText.elements(map.get("damage_reductions"),nbt);
                if (entries == null || entries.size() > StockItemCombatData.LIMIT) return null;
                for (Object entry : entries) {
                    var fields = record(entry);
                    if (fields == null || !fields.keySet().stream().allMatch(Set.of("horizontal_blocking_angle","type","base","factor")::contains)
                            || !fields.containsKey("base") || !fields.containsKey("factor")) return null;
                    Float angle = effectFloat(fields,"horizontal_blocking_angle",nbt,90F);
                    Float base = effectFloat(fields,"base",nbt,0F), factor = effectFloat(fields,"factor",nbt,1F);
                    var refs = fields.containsKey("type") ? useReferences(fields.get("type"),nbt,StockItemUseData.Registry.DAMAGE) : null;
                    if (angle == null || base == null || factor == null || fields.containsKey("type") && refs == null) return null;
                    reductions.add(new StockItemCombatData.Reduction(angle,refs,base,factor));
                }
            } else reductions.add(StockItemCombatData.Reduction.DEFAULT);
            var damage = StockItemCombatData.ItemDamage.DEFAULT;
            if (map.containsKey("item_damage")) {
                var fields = record(map.get("item_damage"));
                if (fields == null || !fields.keySet().equals(Set.of("threshold","base","factor"))) return null;
                Float threshold = effectFloat(fields,"threshold",nbt,1F);
                Float base = effectFloat(fields,"base",nbt,0F), factor = effectFloat(fields,"factor",nbt,1F);
                if (threshold == null || base == null || factor == null) return null;
                damage = new StockItemCombatData.ItemDamage(threshold,base,factor);
            }
            return new StockItemCombatData.Shield(delay,cooldown,reductions,damage,bypass,blockSound,disabled);
        } catch (IllegalArgumentException outside) { return null; }
    }

    private static Integer combatInt(Map<?,?> fields,String key,boolean nbt,int fallback) {
        if (!fields.containsKey(key)) return fallback;
        Object raw = fields.get(key);
        return raw == null ? null : intValue(raw,nbt);
    }

    private static StockItemCombatData.Condition combatCondition(Object raw,boolean nbt) {
        var fields = record(raw);
        if (fields == null || !fields.containsKey("max_duration_ticks")
                || !fields.keySet().stream().allMatch(Set.of("max_duration_ticks","min_speed","min_relative_speed")::contains)) return null;
        Integer ticks = combatInt(fields,"max_duration_ticks",nbt,0);
        Float speed = effectFloat(fields,"min_speed",nbt,0F);
        Float relative = effectFloat(fields,"min_relative_speed",nbt,0F);
        return ticks == null || speed == null || relative == null ? null : new StockItemCombatData.Condition(ticks,speed,relative);
    }

    private static final Set<String> EQUIPMENT_FLAGS = Set.of("correct_for_drops","can_destroy_blocks_in_creative",
            "dispensable","swappable","damage_on_hurt","equip_on_interact","can_be_sheared");

    private static Utility readEquipment(Component type, Object raw, boolean nbt) {
        var map = record(raw);
        if (map == null) return null;
        try {
            return switch (type) {
                case TOOL -> {
                    if (!map.keySet().stream().allMatch(Set.of("rules","default_mining_speed","damage_per_block","can_destroy_blocks_in_creative")::contains)) yield null;
                    if (!map.containsKey("rules")) yield new Utility(null,"No key rules in MapLike[" + display(raw,nbt) + "]");
                    var entries = StockItemText.elements(map.get("rules"),nbt);
                    if (entries == null || entries.size() > StockItemEquipmentData.RULES) yield null;
                    var rules = new ArrayList<StockItemEquipmentData.Rule>(entries.size());
                    for (Object entry : entries) {
                        var fields = record(entry);
                        if (fields == null || !fields.keySet().stream().allMatch(Set.of("blocks","speed","correct_for_drops")::contains)) yield null;
                        var blocks = useReferences(fields.get("blocks"),nbt,StockItemUseData.Registry.BLOCKS);
                        Object rawSpeed = fields.get("speed"), rawDrops = fields.get("correct_for_drops");
                        Float speed = rawSpeed == null ? null : floatValue(rawSpeed,nbt);
                        Boolean drops = rawDrops == null ? null : booleanField(fields,"correct_for_drops",nbt,true);
                        if (blocks == null || fields.containsKey("speed") && speed == null
                                || fields.containsKey("correct_for_drops") && drops == null) yield null;
                        rules.add(new StockItemEquipmentData.Rule(blocks,speed,drops));
                    }
                    Float speed = effectFloat(map,"default_mining_speed",nbt,1F);
                    Object damageRaw = map.get("damage_per_block");
                    Integer damage = damageRaw != null ? intValue(damageRaw,nbt) : map.containsKey("damage_per_block") ? null : Integer.valueOf(1);
                    Boolean creative = booleanField(map,"can_destroy_blocks_in_creative",nbt,true);
                    yield speed == null || damage == null || creative == null ? null
                            : new Utility(new StockItemEquipmentData.Tool(rules,speed,damage,creative),null);
                }
                case EQUIPPABLE -> {
                    if (!map.keySet().stream().allMatch(Set.of("slot","equip_sound","asset_id","camera_overlay","allowed_entities",
                            "dispensable","swappable","damage_on_hurt","equip_on_interact","can_be_sheared","shearing_sound")::contains)) yield null;
                    if (!map.containsKey("slot")) yield new Utility(null,"No key slot in MapLike[" + display(raw,nbt) + "]");
                    String name = string(map.get("slot"));
                    if (name == null) yield null;
                    var slot = StockItemEquipmentData.slot(name);
                    if (slot == null) yield new Utility(null,"Unknown element name: " + name);
                    String equip = stockEffectsSound(map.get("equip_sound")), shear = stockEffectsSound(map.get("shearing_sound"));
                    String asset = documentId(map.get("asset_id")), overlay = documentId(map.get("camera_overlay"));
                    var entities = map.containsKey("allowed_entities") ? useReferences(map.get("allowed_entities"),nbt,StockItemUseData.Registry.ENTITIES) : null;
                    if (equip == null && map.containsKey("equip_sound") || shear == null && map.containsKey("shearing_sound")
                            || asset == null && map.containsKey("asset_id") || overlay == null && map.containsKey("camera_overlay")
                            || entities == null && map.containsKey("allowed_entities")) yield null;
                    Boolean dispensable = booleanField(map,"dispensable",nbt,true);
                    Boolean swappable = booleanField(map,"swappable",nbt,true);
                    Boolean damage = booleanField(map,"damage_on_hurt",nbt,true);
                    Boolean equipOnInteract = booleanField(map,"equip_on_interact",nbt,false);
                    Boolean sheared = booleanField(map,"can_be_sheared",nbt,false);
                    if (dispensable == null || swappable == null || damage == null || equipOnInteract == null || sheared == null) yield null;
                    yield new Utility(new StockItemEquipmentData.Equippable(slot,equip,asset,overlay,entities,dispensable,swappable,damage,
                            equipOnInteract,sheared,shear),null);
                }
                case MOB_VISIBILITY -> {
                    if (!map.keySet().equals(Set.of("targeting_entity_types","visibility"))) yield null;
                    var entities = useReferences(map.get("targeting_entity_types"),nbt,StockItemUseData.Registry.ENTITIES);
                    Float visibility = effectFloat(map,"visibility",nbt,0F);
                    yield entities == null || visibility == null ? null
                            : new Utility(new StockItemEquipmentData.Visibility(entities,visibility),null);
                }
                default -> null;
            };
        } catch (IllegalArgumentException outside) { return null; }
    }

    private static Utility readUseData(Component type, Object raw, boolean nbt) {
        var map = record(raw);
        if (map == null) return null;
        try {
            return switch (type) {
                case USE_COOLDOWN -> {
                    if (!map.containsKey("seconds") || !map.keySet().stream().allMatch(Set.of("seconds","cooldown_group")::contains)) yield null;
                    Float seconds = effectFloat(map, "seconds", nbt, 0F);
                    String group = map.containsKey("cooldown_group") ? documentId(map.get("cooldown_group")) : null;
                    yield seconds == null || map.containsKey("cooldown_group") && group == null ? null
                            : new Utility(new StockItemUseData.Cooldown(seconds, group), null);
                }
                case WEAPON -> {
                    if (!map.keySet().stream().allMatch(Set.of("item_damage_per_attack","disable_blocking_for_seconds")::contains)) yield null;
                    Object damageRaw = map.get("item_damage_per_attack");
                    Integer damage = damageRaw == null ? (map.containsKey("item_damage_per_attack") ? null : 1) : intValue(damageRaw, nbt);
                    Float disable = effectFloat(map, "disable_blocking_for_seconds", nbt, 0F);
                    yield damage == null || disable == null ? null : new Utility(new StockItemUseData.Weapon(damage,disable), null);
                }
                case ATTACK_RANGE -> {
                    var keys = List.of("min_reach", "max_reach", "min_creative_reach", "max_creative_reach", "hitbox_margin", "mob_factor");
                    if (!keys.containsAll(map.keySet())) yield null;
                    var fallback = new float[]{0F,3F,0F,5F,0.3F,1F};
                    var limits = new float[]{64F,64F,64F,64F,1F,2F};
                    var fields = new float[6];
                    String error = null;
                    for (int i = 0; i < fields.length; i++) {
                        String key = keys.get(i);
                        Float value = effectFloat(map, key, nbt, fallback[i]);
                        if (value == null) {
                            error = StockItemText.prepend(error, numberError(map.get(key), nbt));
                            continue;
                        }
                        float max = limits[i];
                        if (!(value >= 0 && value <= max)) {
                            String why = i == 5 ? "Value " + value + " outside of range [0.0:" + max + "]"
                                    : "Value must be within range [0.0;" + max + "]: " + value;
                            error = StockItemText.prepend(error, why);
                        } else fields[i] = value;
                    }
                    yield error != null ? new Utility(null, error) : new Utility(new StockItemUseData.Range(
                            fields[0],fields[1],fields[2],fields[3],fields[4],fields[5]), null);
                }
                case ENCHANTABLE, VILLAGER_FOOD -> {
                    String key = type == Component.ENCHANTABLE ? "value" : "nutrition";
                    Object value = map.get(key);
                    if (!map.keySet().equals(Set.of(key)) || value == null) yield null;
                    Integer n = intValue(value, nbt);
                    yield n == null ? null : n < 1 ? new Utility(null,"Value must be positive: " + n)
                            : new Utility(type == Component.ENCHANTABLE ? new StockItemUseData.Enchantable(n)
                            : new StockItemUseData.VillagerFood(n), null);
                }
                case DAMAGE_RESISTANT, REPAIRABLE -> {
                    boolean repair = type == Component.REPAIRABLE;
                    String key = repair ? "items" : "types";
                    if (!map.keySet().equals(Set.of(key))) yield null;
                    var registry = repair ? StockItemUseData.Registry.ITEMS : StockItemUseData.Registry.DAMAGE;
                    var refs = useReferences(map.get(key), nbt, registry);
                    yield refs == null ? null : new Utility(repair ? new StockItemUseData.Repairable(refs)
                            : new StockItemUseData.Resistant(refs), null);
                }
                case PIERCING_WEAPON -> {
                    if (!map.keySet().stream().allMatch(Set.of("deals_knockback","dismounts","sound","hit_sound")::contains)) yield null;
                    Boolean knockback = booleanField(map,"deals_knockback",nbt,true);
                    Boolean dismount = booleanField(map,"dismounts",nbt,false);
                    String sound = stockEffectsSound(map.get("sound")), hit = stockEffectsSound(map.get("hit_sound"));
                    if (knockback == null || dismount == null || map.containsKey("sound") && sound == null
                            || map.containsKey("hit_sound") && hit == null) yield null;
                    yield new Utility(new StockItemUseData.Piercing(knockback,dismount,sound,hit), null);
                }
                default -> null;
            };
        } catch (IllegalArgumentException outside) { return null; }
    }

    private static String documentId(Object value) {
        String key = string(value);
        String id = key == null ? null : BlockEntitySaveOracle.parseId(key).id();
        return id != null && ScalarItemStacks.stockModelId(id) ? id : null;
    }

    private static StockItemUseData.References useReferences(Object raw, boolean nbt, StockItemUseData.Registry registry) {
        String one = string(raw);
        if (one != null && one.startsWith("#")) {
            var id = BlockEntitySaveOracle.parseId(one.substring(1)).id();
            return id == null ? null : new StockItemUseData.References(registry, id, List.of());
        }
        List<?> list = one == null ? StockItemText.elements(raw,nbt) : List.of(raw);
        if (list == null || list.size() > 32) return null;
        var names = new ArrayList<String>(list.size());
        for (Object element : list) {
            String name = documentId(element);
            if (name == null || StockItemUseData.referenceId(REGISTRY, registry, name) < 0) return null;
            names.add(name);
        }
        return new StockItemUseData.References(registry, null, names);
    }

    private static int hashUseData(StockItemUseData.Descriptor descriptor) {
        var fields = new ArrayList<HashEntry>();
        descriptor.saved().children().forEach((key, val) -> {
            int hash = descriptor instanceof StockItemUseData.Piercing && val instanceof ByteTag b
                    ? hash(new FlagValue(b.value() != 0)) : hashMetadata(val);
            fields.add(new HashEntry(hashString(key),hash));
        });
        return hashMap(fields);
    }

    private static final Set<String> EFFECT_FLAGS = Set.of("has_consume_particles", "directional_particles", "ambient",
            "show_particles", "show_icon");

    private static Utility readEffectData(Component type, Object raw, boolean nbt) {
        var map = record(raw);
        if (map == null) return null;
        boolean protection = type == Component.DEATH_PROTECTION;
        var supported = protection ? Set.of("death_effects") : Set.of("consume_seconds","animation","sound","has_consume_particles","on_consume_effects");
        if (!map.keySet().stream().allMatch(supported::contains)) return null;
        String key = protection ? "death_effects" : "on_consume_effects";
        List<?> entries = map.containsKey(key) ? StockItemText.elements(map.get(key), nbt) : List.of();
        if (entries == null || entries.size() > StockItemEffectsData.LIMIT) return null;
        var effects = new ArrayList<StockItemEffectsData.Effect>(entries.size());
        String errors = null;
        for (Object entry : entries) {
            var fields = record(entry);
            String name = fields == null ? null : string(fields.get("type"));
            String id = name == null ? null : BlockEntitySaveOracle.parseId(name).id();
            if (id == null) return null;
            var effectType = id.startsWith("minecraft:") ? StockItemEffectsData.named(StockItemEffectsData.Type.values(), id.substring(10)) : null;
            if (effectType == null) {
                errors = StockItemText.prepend(errors, unknownRegistry("consume_effect_type", id));
                continue;
            }
            var effect = readEffectDescriptor(effectType, fields, nbt);
            if (effect == null) return null;
            effects.add(effect);
        }
        if (errors != null) return new Utility(null, errors);
        if (protection) return new Utility(new StockItemEffectsData.Protection(effects), null);
        Float seconds = effectFloat(map, "consume_seconds", nbt, 1.6F);
        var animation = map.containsKey("animation") ? StockItemEffectsData.named(StockItemEffectsData.Animation.values(),
                string(map.get("animation"))) : StockItemEffectsData.Animation.EAT;
        String sound = map.containsKey("sound") ? stockEffectsSound(map.get("sound")) : null;
        Boolean particles = booleanField(map, "has_consume_particles", nbt, true);
        if (seconds == null || animation == null || map.containsKey("sound") && sound == null || particles == null) return null;
        if (!(seconds >= 0 && Float.isFinite(seconds))) return new Utility(null,"Value must be non-negative: " + seconds);
        return new Utility(new StockItemEffectsData.Consumable(seconds, animation, sound, particles, effects), null);
    }

    private static StockItemEffectsData.Effect readEffectDescriptor(StockItemEffectsData.Type type, Map<?,?> fields, boolean nbt) {
        return switch (type) {
            case APPLY_EFFECTS -> {
                if (!fields.keySet().stream().allMatch(Set.of("type","effects","probability")::contains)) yield null;
                var entries = StockItemText.elements(fields.get("effects"), nbt);
                if (entries == null || entries.size() > StockItemEffectsData.LIMIT) yield null;
                var effects = new ArrayList<StockItemEffectsData.Instance>(entries.size());
                for (Object entry : entries) {
                    var current = record(entry);
                    String id = current == null ? null : string(current.get("id"));
                    var kind = id == null ? null : MobEffects.find(id).orElse(null);
                    if (kind == null) yield null;
                    var chain = new ArrayList<Details>();
                    while (current != null) {
                        if (chain.size() == ScalarItemStacks.EFFECT_STAGES) yield null;
                        var d = effectDetails(current, nbt, chain.isEmpty());
                        if (d == null) yield null;
                        chain.add(d);
                        if (!current.containsKey("hidden_effect")) break;
                        current = record(current.get("hidden_effect"));
                        if (current == null) yield null;
                    }
                    effects.add(new StockItemEffectsData.Instance(kind, chain));
                }
                Float probability = effectFloat(fields, "probability", nbt, 1F);
                yield probability != null && probability >= 0 && probability <= 1
                        ? new StockItemEffectsData.Apply(effects, probability) : null;
            }
            case REMOVE_EFFECTS -> {
                if (!fields.keySet().equals(Set.of("type","effects"))) yield null;
                Object raw = fields.get("effects");
                String single = string(raw);
                List<?> entries = single == null ? StockItemText.elements(raw, nbt) : List.of(raw);
                if (entries == null || entries.size() > StockItemEffectsData.LIMIT) yield null;
                var names = new ArrayList<MobEffects.Kind>(entries.size());
                for (Object entry : entries) {
                    String name = string(entry);
                    var kind = name == null ? null : MobEffects.find(name).orElse(null);
                    if (kind == null) yield null;
                    names.add(kind);
                }
                yield new StockItemEffectsData.Remove(names);
            }
            case CLEAR_ALL_EFFECTS -> fields.keySet().equals(Set.of("type")) ? StockItemEffectsData.Clear.INSTANCE : null;
            case TELEPORT_RANDOMLY -> {
                if (!fields.keySet().stream().allMatch(Set.of("type","diameter","directional_particles")::contains)) yield null;
                Float diameter = effectFloat(fields, "diameter", nbt, 16F);
                Boolean particles = booleanField(fields, "directional_particles", nbt, true);
                yield diameter != null && diameter > 0 && Float.isFinite(diameter) && particles != null
                        ? new StockItemEffectsData.Teleport(diameter, particles) : null;
            }
            case PLAY_SOUND -> {
                if (!fields.keySet().equals(Set.of("type","sound"))) yield null;
                String id = stockEffectsSound(fields.get("sound"));
                yield id == null ? null : new StockItemEffectsData.Sound(id);
            }
        };
    }

    private static Float effectFloat(Map<?,?> fields, String key, boolean nbt, float fallback) {
        if (!fields.containsKey(key)) return fallback;
        Object value = fields.get(key);
        return value == null ? null : floatValue(value, nbt);
    }

    private static String stockEffectsSound(Object value) {
        String name = string(value);
        if (name == null) return null;
        String id = BlockEntitySaveOracle.parseId(name).id();
        return id != null && REGISTRY.stockSoundId(id) >= 0 ? id : null;
    }

    private static int hashEffectData(Tag value) { return hashFlagData(value, EFFECT_FLAGS); }

    private static int hashFlagData(Tag value, Set<String> flags) {
        if (value instanceof CompoundTag map) {
            var fields = new ArrayList<HashEntry>();
            map.children().forEach((key, child) -> fields.add(new HashEntry(hashString(key),
                    flags.contains(key) && child instanceof ByteTag flag ? hash(new FlagValue(flag.value() != 0))
                            : hashFlagData(child, flags))));
            return hashMap(fields);
        }
        if (value instanceof ListTag list) {
            var digest = new CRC32C();
            digest.update(4);
            for (Tag child : list.elements()) littleInt(digest, hashFlagData(child, flags));
            digest.update(5);
            return (int)digest.getValue();
        }
        return hashMetadata(value);
    }

    private static Utility readSign(Object raw, boolean nbt) {
        var fields = record(raw);
        if (fields == null || !fields.keySet().stream().allMatch(Set.of("messages","filtered_messages","color","has_glowing_text")::contains))
            return null;
        Object value = fields.get("messages");
        if (!fields.containsKey("messages")) return new Utility(null, "No key messages in MapLike[" + display(raw,nbt) + "]");
        List<?> messages = StockItemText.elements(value, nbt);
        if (messages == null) return new Utility(null, StockItemText.notList(value, nbt));
        if (messages.size() != StockItemSign.LINES)
            return new Utility(null, "List is too " + (messages.size() < 4 ? "short" : "long") + ": "
                    + messages.size() + ", expected range [4-4]");
        var lines = signLines(messages, nbt);
        if (lines == null) return null;
        List<StockItemLabel> filteredLines = null;
        if (fields.containsKey("filtered_messages")) {
            var filtered = StockItemText.elements(fields.get("filtered_messages"), nbt);
            if (filtered != null && filtered.size() == StockItemSign.LINES) {
                filteredLines = signLines(filtered, nbt);
                if (filteredLines == null) return null;
            }
        }
        String color = fields.containsKey("color") ? string(fields.get("color")) : "black";
        if (color == null) return null;
        DyeColor dye = DyeColor.fromSaved(color);
        if (dye == null) return new Utility(null,"Unknown element name: " + color);
        Boolean glow = booleanField(fields, "has_glowing_text", nbt, false);
        return glow == null ? null : new Utility(new StockItemSign(lines,filteredLines,dye,glow), null);
    }

    private static List<StockItemLabel> signLines(List<?> lines, boolean nbt) {
        var parsed = new ArrayList<StockItemLabel>(StockItemSign.LINES);
        for (Object line : lines) {
            var label = passiveLabel(line, nbt);
            if (label == null) return null;
            parsed.add(label);
        }
        return parsed;
    }

    private static Utility readAttributes(Component type, Object raw, boolean nbt) {
        if (type != Component.ATTRIBUTE_MODIFIERS) {
            var fields = record(raw);
            if (fields == null || !fields.keySet().stream().allMatch(Set.of("type","duration")::contains)) return null;
            var swing = fields.containsKey("type") ? StockItemAttributes.named(StockItemAttributes.Swing.values(),
                    string(fields.get("type"))) : StockItemAttributes.Swing.WHACK;
            if (swing == null) {
                String name = string(fields.get("type"));
                return name == null ? null : new Utility(null, "Unknown element name: " + name);
            }
            Object durationRaw = fields.get("duration");
            Integer duration = durationRaw != null ? intValue(durationRaw, nbt)
                    : fields.containsKey("duration") ? null : Integer.valueOf(6);
            if (duration == null) return new Utility(null, numberError(durationRaw, nbt));
            if (duration < 0) return new Utility(null, "Value must be non-negative: " + duration);
            return new Utility(new StockItemAttributes.Animation(swing, duration), null);
        }
        List<?> entries = raw instanceof ListTag list ? list.elements() : raw instanceof List<?> list ? list : null;
        if (entries == null || entries.size() > StockItemAttributes.LIMIT) return null;
        var modifiers = new ArrayList<StockItemAttributes.Modifier>(entries.size());
        String errors = null;
        for (Object entry : entries) {
            var map = record(entry);
            if (map == null || !map.keySet().stream().allMatch(Set.of("type","id","amount","operation","slot","display")::contains)) return null;
            String attr = string(map.get("type")), rawId = string(map.get("id"));
            String id = rawId == null ? null : BlockEntitySaveOracle.parseId(rawId).id();
            Double amount = ornamentDouble(map.get("amount"), nbt);
            var operation = StockItemAttributes.named(StockItemAttributes.Operation.values(), string(map.get("operation")));
            var slot = map.containsKey("slot") ? StockItemAttributes.named(StockItemAttributes.Slot.values(),
                    string(map.get("slot"))) : StockItemAttributes.Slot.ANY;
            if (attr == null || id == null || amount == null || !ScalarItemStacks.stockModelId(id)
                    || !Double.isFinite(amount) || operation == null || slot == null) return null;
            var parsed = BlockEntitySaveOracle.parseId(attr).id();
            if (parsed == null) return null;
            int attribute = StockItemAttributes.typeId(parsed);
            var display = StockItemAttributes.Display.DEFAULT;
            StockItemLabel label = null;
            if (map.containsKey("display")) {
                var data = record(map.get("display"));
                if (data == null) return null;
                display = StockItemAttributes.named(StockItemAttributes.Display.values(), string(data.get("type")));
                if (display == null) return null;
                if (display == StockItemAttributes.Display.OVERRIDE) {
                    if (!data.keySet().equals(Set.of("type","value"))) return null;
                    label = passiveLabel(data.get("value"), nbt);
                    if (label == null) return null;
                } else if (!data.keySet().equals(Set.of("type"))) return null;
            }
            if (attribute < 0) errors = StockItemText.prepend(errors, unknownRegistry("attribute", parsed));
            else modifiers.add(new StockItemAttributes.Modifier(attribute, id, amount, operation, slot, display, label));
        }
        return errors == null ? new Utility(new StockItemAttributes.Modifiers(modifiers), null) : new Utility(null, errors);
    }

    static StockItemLabel passiveLabel(Object value, boolean nbt) {
        if (value == null) return null;
        var literal = StockItemText.read(value, nbt);
        if (literal != null && literal.error() == null) return new StockItemLabel(literal.text().saved());
        var styled = StockItemText.styled(value, nbt);
        return styled == null || styled.error() != null ? null : new StockItemLabel(styled.tag());
    }

    private static Read readTemplate(Object raw, boolean nbt, StockTree tree, int depth) {
        if(nbt && raw instanceof Tag tag) raw=calcite.command.BlockSavedText.unwrap(tag);
        var fields = record(raw);
        String simple = string(raw);
        if (simple != null) return fromFields(Map.of("id", raw), nbt, true, tree, depth + 1);
        if (fields == null) return null;
        var decoded = fromFields(fields, nbt, true, tree, depth + 1);
        if (decoded.status() == Read.DecodedStatus.INVALID && !decoded.partial()) {
            String simpleError = nbt ? "Not a string" : "Not a string: " + display(raw, false);
            return Read.invalid("Failed to parse either. First: " + decoded.diagnostic() + "; Second: " + simpleError, true);
        }
        return decoded;
    }

    private static StockItemContents.Pot readStockPot(Object raw, StockTree tree, int depth) {
        var fields = record(raw);
        if (fields == null || fields.size() != 4) return null;
        var sides = new Stack[4];
        for (int i = 0; i < sides.length; i++) {
            var side = fields.get(StockItemContents.Pot.SIDES.get(i));
            var template = record(side);
            String name = template == null ? string(side) : template.size() == 1 ? string(template.get("id")) : null;
            if (name == null || !tree.take(depth + 1)) return null;
            String key = whole(name);
            Integer id = ITEMS.get(key);
            if (id == null || !StockItemContents.Pot.stockSherd(key)) return null;
            sides[i] = new Stack(id, 1, List.of());
        }
        return new StockItemContents.Pot(sides[0], sides[1], sides[2], sides[3]);
    }

    private static Utility readContents(Component type, Object raw, boolean nbt, StockTree tree, int depth) {
        return switch (type) {
            case USE_REMAINDER, SULFUR_CUBE_CONTENT -> {
                var decoded = readTemplate(raw, nbt, tree, depth);
                yield decoded == null || decoded.status() == Read.DecodedStatus.UNSUPPORTED ? null
                        : decoded.status() == Read.DecodedStatus.INVALID ? new Utility(null, decoded.diagnostic())
                        : new Utility(new StockItemContents.Template(decoded.stack()), null);
            }
            case CHARGED_PROJECTILES -> {
                List<?> entries = raw instanceof ListTag list ? list.elements() : raw instanceof List<?> list ? list : null;
                if (entries == null || entries.size() > ScalarItemStacks.BUNDLE_ENTRIES) yield null;
                var contents = new ArrayList<Stack>(entries.size());
                String error = null;
                for (Object entry : entries) {
                    var decoded = readTemplate(entry, nbt, tree, depth);
                    if (decoded == null || decoded.status() == Read.DecodedStatus.UNSUPPORTED) yield null;
                    if (decoded.status() == Read.DecodedStatus.INVALID) error = StockItemText.prepend(error, decoded.diagnostic());
                    else contents.add(decoded.stack());
                }
                yield error == null ? new Utility(new StockItemContents.Projectiles(contents), null) : new Utility(null, error);
            }
            case POT_DECORATIONS -> {
                var fields = record(raw);
                if (fields == null) yield new Utility(null, (nbt ? "Not a map: " : "Not a JSON object: ") + display(raw, nbt));
                if (!StockItemContents.Pot.SIDES.containsAll(fields.keySet())) yield null;
                var sides = new Stack[4];
                String error = null;
                for (int i = 0; i < sides.length; i++) {
                    String direction = StockItemContents.Pot.SIDES.get(i);
                    if (!fields.containsKey(direction)) continue;
                    var decoded = readTemplate(fields.get(direction), nbt, tree, depth);
                    if (decoded == null || decoded.status() == Read.DecodedStatus.UNSUPPORTED) yield null;
                    if (decoded.status() == Read.DecodedStatus.INVALID) error = StockItemText.prepend(error, decoded.diagnostic());
                    else sides[i] = decoded.stack();
                }
                yield error == null ? new Utility(new StockItemContents.Pot(sides[0], sides[1], sides[2], sides[3]), null) : new Utility(null, error);
            }
            case RECIPES -> {
                List<?> entries = raw instanceof ListTag list ? list.elements() : raw instanceof List<?> list ? list : null;
                if (entries == null || entries.size() > StockItemContents.RECIPE_LIMIT) yield null;
                var ids = new ArrayList<String>(entries.size());
                for (Object entry : entries) {
                    String key = string(entry);
                    String id = key == null ? null : BlockEntitySaveOracle.parseId(key).id();
                    if (id == null || !ScalarItemStacks.stockModelId(id)) yield null;
                    ids.add(id);
                }
                yield new Utility(new StockItemContents.Recipes(ids), null);
            }
            case CONTAINER_LOOT -> {
                var fields = record(raw);
                if (fields == null || !fields.keySet().stream().allMatch(Set.of("loot_table","seed")::contains)) yield null;
                String key = string(fields.get("loot_table"));
                String id = key == null ? null : BlockEntitySaveOracle.parseId(key).id();
                if (id == null || !ScalarItemStacks.stockModelId(id)) yield null;
                long seed = 0;
                if (fields.containsKey("seed")) {
                    Object value = fields.get("seed");
                    if (nbt && value instanceof Tag tag) {
                        Number number = BlockEntitySaveOracle.number(tag);
                        if (number == null) yield null;
                        seed = number.longValue();
                    } else if (!nbt && value instanceof NumberToken n) seed = new BigDecimal(n.text()).longValue();
                    else yield null;
                }
                yield new Utility(new StockItemContents.Loot(id, seed), null);
            }
            default -> null;
        };
    }

    private static Utility readOrnament(Component type, Object raw, boolean nbt) {
        try {
            return switch (type) {
                case TRIM -> {
                    var map = record(raw);
                    if (map == null || !map.keySet().equals(Set.of("material","pattern"))) yield null;
                    var material = ornamentEntry(Registry.MATERIAL, map.get("material"), nbt);
                    var pattern = ornamentEntry(Registry.PATTERN, map.get("pattern"), nbt);
                    yield material == null || pattern == null ? null : new Utility(new StockItemOrnaments.Trim(material, pattern), null);
                }
                case PROVIDES_TRIM_MATERIAL, INSTRUMENT, JUKEBOX_PLAYABLE -> {
                    var registry = switch (type) {
                        case PROVIDES_TRIM_MATERIAL -> Registry.MATERIAL;
                        case INSTRUMENT -> Registry.INSTRUMENT;
                        default -> Registry.SONG;
                    };
                    var entry = ornamentEntry(registry, raw, nbt);
                    yield entry == null ? null : new Utility(entry, null);
                }
                case PROVIDES_BANNER_PATTERNS -> {
                    var patterns = useReferences(raw, nbt, StockItemUseData.Registry.BANNERS);
                    yield patterns == null ? null : new Utility(new StockItemOrnaments.BannerOptions(patterns), null);
                }
                case BANNER_PATTERNS -> {
                    List<?> entries = raw instanceof ListTag list ? list.elements() : raw instanceof List<?> list ? list : null;
                    if (entries == null || entries.size() > StockItemOrnaments.LIMIT) yield null;
                    var layers = new ArrayList<StockItemOrnaments.Layer>(entries.size());
                    for (Object entry : entries) {
                        var fields = record(entry);
                        if (fields == null || !fields.keySet().equals(Set.of("pattern","color"))) yield null;
                        var pattern = ornamentEntry(Registry.BANNER, fields.get("pattern"), nbt);
                        String name = string(fields.get("color"));
                        var color = name == null ? null : DyeColor.fromSaved(name);
                        if (pattern == null || color == null) yield null;
                        layers.add(new StockItemOrnaments.Layer(pattern, color));
                    }
                    yield new Utility(new StockItemOrnaments.Banner(layers), null);
                }
                case MAP_DECORATIONS -> {
                    var map = record(raw);
                    if (map == null || map.size() > StockItemOrnaments.LIMIT) yield null;
                    var marks = new LinkedHashMap<String,StockItemOrnaments.Mark>();
                    var failed = new LinkedHashMap<String,Object>();
                    String errors = null;
                    for (var entry : map.entrySet()) {
                        if (!(entry.getKey() instanceof String label) || !ScalarItemStacks.itemLiteralAllowed(label)) yield null;
                        var fields = record(entry.getValue());
                        if (fields == null || !fields.keySet().equals(Set.of("type","x","z","rotation"))) yield null;
                        String name = string(fields.get("type"));
                        Double x = ornamentDouble(fields.get("x"), nbt), z = ornamentDouble(fields.get("z"), nbt);
                        Object rawRotation = fields.get("rotation");
                        Float rotation = rawRotation == null ? null : floatValue(rawRotation, nbt);
                        if (name == null || x == null || z == null || rotation == null) yield null;
                        var id = BlockEntitySaveOracle.parseId(name).id();
                        if (id == null) yield null;
                        if (!StockItemOrnaments.mapMarkType(id)) {
                            failed.put(label, entry.getValue());
                            errors = StockItemText.prepend(errors, unknownRegistry("map_decoration_type", id));
                        } else marks.put(label, new StockItemOrnaments.Mark(id, x, z, rotation));
                    }
                    yield errors == null ? new Utility(new StockItemOrnaments.MapMarks(marks), null)
                            : new Utility(null, errors + " missed input: " + displayMap(failed, nbt));
                }
                default -> null;
            };
        } catch (IllegalArgumentException outside) { return null; }
    }

    private static Double ornamentDouble(Object value, boolean nbt) {
        if (value == null) return null;
        return nbt ? nbtNumber(value) : value instanceof NumberToken token ? Double.valueOf(token.text()) : null;
    }

    private static StockItemOrnaments.Entry ornamentEntry(Registry registry, Object raw, boolean nbt) {
        String name = string(raw);
        if (name != null) return StockItemOrnaments.Named.parse(registry, BlockEntitySaveOracle.parseId(name).id());
        var map = record(raw);
        if (map == null) return null;
        if (registry == Registry.BANNER) {
            if (!map.keySet().equals(Set.of("asset_id","translation_key"))) return null;
            String asset = string(map.get("asset_id"));
            String key = string(map.get("translation_key"));
            return asset == null || key == null ? null : new StockItemOrnaments.BannerPattern(whole(asset), key);
        }
        var label = passiveLabel(map.get("description"), nbt);
        if (label == null) return null;
        return switch (registry) {
            case MATERIAL -> {
                String id = string(map.get("palette_id"));
                yield id == null || !map.keySet().equals(Set.of("palette_id","description")) ? null
                        : new StockItemOrnaments.Material(whole(id), label);
            }
            case PATTERN -> {
                String asset = string(map.get("asset_id"));
                Boolean decal = booleanField(map,"decal",nbt,false);
                yield asset == null || decal == null || !map.keySet().stream().allMatch(Set.of("asset_id","description","decal")::contains) ? null
                        : new StockItemOrnaments.Pattern(whole(asset), label, decal);
            }
            case INSTRUMENT -> {
                if (!map.keySet().stream().allMatch(Set.of("sound_event","use_duration","range","durability_damage","description")::contains)) yield null;
                String sound = string(map.get("sound_event"));
                Object rawDuration = map.get("use_duration"), rawRange = map.get("range"), rawDamage = map.get("durability_damage");
                Float duration = rawDuration == null ? null : floatValue(rawDuration, nbt);
                Float range = rawRange == null ? null : floatValue(rawRange, nbt);
                Integer damage = rawDamage == null ? (map.containsKey("durability_damage") ? null : 0) : intValue(rawDamage, nbt);
                yield sound == null || REGISTRY.stockSoundId(whole(sound)) < 0 || duration == null || range == null || damage == null
                        ? null : new StockItemOrnaments.Instrument(whole(sound), duration, range, damage, label);
            }
            default -> null;
        };
    }

    private static int hashModifier(StockItemAttributes.Modifier modifier) {
        var fields = new ArrayList<HashEntry>();
        modifier.saved().children().forEach((key, val) -> {
            if (!key.equals("display") || modifier.override() == null)
                fields.add(new HashEntry(hashString(key), hashMetadata(val)));
            else {
                var display = new ArrayList<HashEntry>();
                display.add(new HashEntry(hashString("type"), hashString("override")));
                display.add(new HashEntry(hashString("value"), hashLabel(modifier.override().saved())));
                fields.add(new HashEntry(hashString("display"), hashMap(display)));
            }
        });
        return hashMap(fields);
    }

    private static int hashOrnament(StockItemOrnaments.Entry entry) {
        if (!(entry.saved() instanceof CompoundTag compound)) return hashMetadata(entry.saved());
        var fields = new ArrayList<HashEntry>();
        compound.children().forEach((key, val) -> fields.add(new HashEntry(hashString(key),
                key.equals("description") ? hashLabel(val) : key.equals("decal") && val instanceof ByteTag b
                        ? hash(new FlagValue(b.value() != 0)) : hashMetadata(val))));
        return hashMap(fields);
    }

    private static Utility readUtility(Component type, Object value, boolean nbt) {
        if (type == Component.DISPENSE_BEHAVIOR) {
            var descriptor = StockDispenseName.parse(documentId(value));
            return descriptor == null ? null : new Utility(descriptor, null);
        }
        var fields = record(value);
        if (fields == null && type == Component.TOOLTIP_DISPLAY)
            return new Utility(null, (nbt ? "Not a map: " : "Not a JSON object: ") + display(value, nbt));
        if (fields == null || fields.size() > StockItemUtility.MAX_ENTRIES) return null;
        if (type == Component.DEBUG_STICK_STATE) {
            var entries = new LinkedHashMap<String,String>();
            String error = null;
            for (var e : fields.entrySet()) {
                if (!(e.getKey() instanceof String name) || !ScalarItemStacks.stockModelId(whole(name))) return null;
                String id = whole(name);
                String property = string(e.getValue());
                int status = VanillaWorldRegistries.v26_4_1().blockPropertyStatus(id, property);
                String why = null;
                if (status < 0) {
                    why = unknownRegistry("block", id);
                    why += "; " + why;
                } else if (property == null) why = nbt ? "Not a string" : "Not a string: " + display(e.getValue(), false);
                else if (status == 0) why = "No property on " + id + " with name: " + property;
                else entries.put(id, property);
                if (why != null) {
                    if (error != null) return null;
                    String keyFrame = nbt ? "{\"" + name + "\":" + display(e.getValue(), true) + "}"
                            : displayMap(Collections.singletonMap(name, e.getValue()), false);
                    error = why + " missed input: " + keyFrame;
                }
            }
            return error == null ? new Utility(new StockItemUtility.DebugProperties(entries), null) : new Utility(null, error);
        }
        if (type == Component.TOOLTIP_DISPLAY) {
            Boolean split = booleanField(fields,"split_lines",nbt,true);
            Boolean hidden = booleanField(fields,"hide_tooltip",nbt,false);
            var errors = new ArrayList<String>();
            if (split == null) errors.add(booleanError(fields.get("split_lines"), nbt));
            if (hidden == null) errors.add(booleanError(fields.get("hide_tooltip"), nbt));
            var ids = new ArrayList<Integer>();
            Object raw = fields.get("hidden_components");
            if (raw != null) {
                List<?> entries = raw instanceof Tag tag ? ChunkSidecarNbt.elements(tag)
                        : raw instanceof List<?> list ? list : null;
                if (entries == null) errors.add(StockItemText.notList(raw, nbt));
                else {
                    if (entries.size() > StockItemUtility.Tooltip.MAX_HIDDEN) return null;
                    String entryErrors = null;
                    for (Object entry : entries) {
                        String name = string(entry);
                        if (name == null) entryErrors = StockItemText.prepend(entryErrors, stringError(entry, nbt));
                        else {
                            var named = BlockEntitySaveOracle.parseId(name);
                            if (named.id() == null) entryErrors = StockItemText.prepend(entryErrors, named.error());
                            else {
                                int id = StockItemUtility.componentId(named.id());
                                if (id >= 0) ids.add(id);
                                else entryErrors = StockItemText.prepend(entryErrors, unknownRegistry("data_component_type", named.id()));
                            }
                        }
                    }
                    if (entryErrors != null) errors.add(entryErrors);
                }
            }
            if (!errors.isEmpty()) return new Utility(null, String.join("; ", errors));
            return new Utility(new StockItemUtility.Tooltip(split, hidden, ids), null);
        }
        if (!fields.keySet().stream().allMatch(Set.of("target","tracked")::contains)) return null;
        Boolean tracked = booleanField(fields,"tracked",nbt,true);
        if (tracked == null) return null;
        StockItemUtility.Target target = null;
        if (fields.containsKey("target")) {
            var location = record(fields.get("target"));
            if (location == null || !location.keySet().equals(Set.of("dimension","pos"))) return null;
            String id = string(location.get("dimension"));
            if (id == null || !ScalarItemStacks.stockModelId(whole(id))) return null;
            Object raw = location.get("pos");
            int[] pos;
            if (raw instanceof IntArrayTag ints) pos = ints.value();
            else if (raw instanceof ListTag || raw instanceof List<?>) {
                List<?> values = raw instanceof ListTag list ? list.elements() : (List<?>)raw;
                if (values.size() != 3) return new Utility(null,"Input is not a list of 3 ints");
                pos = new int[3];
                for (int i = 0; i < 3; i++) {
                    var coordinate = values.get(i) == null ? null : intValue(values.get(i), nbt);
                    if (coordinate == null) return null;
                    pos[i] = coordinate;
                }
            } else return null;
            if (pos.length != 3) return new Utility(null,"Input is not a list of 3 ints");
            target = new StockItemUtility.Target(whole(id), new calcite.game.BlockPos(pos[0],pos[1],pos[2]));
        }
        return new Utility(new StockItemUtility.Lodestone(target,tracked),null);
    }

    private static String unknownRegistry(String registry,String id) {
        return "Unknown registry key in ResourceKey[minecraft:root / minecraft:" + registry + "]: " + id;
    }

    private static StockItemMetadata readMetadata(Object value,boolean nbt) {
        try {
            String snbt=string(value);
            Tag data=snbt!=null?SnbtInspection.parse(snbt,true):nbt && value instanceof Tag tag?tag:metadataJson(value,0);
            return data instanceof CompoundTag compound?new StockItemMetadata(compound):null;
        } catch (IllegalArgumentException outside) { return null; }
    }

    static String customDataDiagnostic(Tag tag) {
        if (tag instanceof CompoundTag) return null;
        String second="Not a string";
        if (tag instanceof StringTag text) {
            if (text.value().length()>StockItemMetadata.UNITS) return null;
            try {
                Tag parsed=SnbtInspection.parse(text.value(),false);
                if (parsed instanceof CompoundTag) return null;
                second="Expected compound tag, got "+NbtInspection.print(parsed);
            } catch (NbtInspection.Error invalid) {
                second=invalid.getMessage();
            }
        }
        return "Failed to parse either. First: Not a compound tag: "+NbtInspection.print(tag)+"; Second: "+second;
    }

    private static Tag metadataJson(Object value,int depth) {
        if (depth>8) return null;
        if (value instanceof String text) return new StringTag(text);
        if (value instanceof Boolean flag) return new ByteTag((byte)(flag?1:0));
        if (value instanceof NumberToken number) {
            var decimal=new BigDecimal(number.text());
            try {
                long n=decimal.longValueExact();
                if (n>=Byte.MIN_VALUE&&n<=Byte.MAX_VALUE) return new ByteTag((byte)n);
                if (n>=Short.MIN_VALUE&&n<=Short.MAX_VALUE) return new ShortTag((short)n);
                if (n>=Integer.MIN_VALUE&&n<=Integer.MAX_VALUE) return new IntTag((int)n);
                return new LongTag(n);
            } catch (ArithmeticException nonIntegral) {
                double d=decimal.doubleValue();
                return (double)(float)d==d?new FloatTag((float)d):new DoubleTag(d);
            }
        }
        if (value instanceof Map<?,?> map && map.size()<=StockItemMetadata.CHILDREN) {
            var fields=new HashMap<String,Tag>();
            for (var field:map.entrySet()) {
                if (!(field.getKey() instanceof String key)) return null;
                Tag child=metadataJson(field.getValue(),depth+1);if (child==null) return null;
                fields.put(key,child);
            }
            return new CompoundTag(fields);
        }
        if (value instanceof List<?> list && list.size()<=StockItemMetadata.CHILDREN) {
            var entries=new ArrayList<Tag>();
            for (Object entry:list) {
                Tag child=metadataJson(entry,depth+1);if (child==null) return null;
                entries.add(child);
            }
            return BlockSavedText.list(entries);
        }
        return null;
    }

    private static ItemName readItemName(Object value) {
        var text = string(value);
        var compound = record(value);
        boolean translated = false;
        if (text == null && compound != null && compound.size() == 1) {
            text = string(compound.get("text"));
            if (text == null) {
                text = string(compound.get("translate"));
                translated = true;
            }
        }
        if (text == null) return null;
        var name = new ItemName(text, translated);
        return ScalarItemStacks.itemNameAllowed(name) ? name : null;
    }

    /** Unnamed root as used by ItemStack.CODEC; this is not validateStrict or a creative grant. */
    public static CompoundTag toSaved(Stack raw) throws ProtocolException { return toSaved(raw, false); }

    /** Persistent codecs validate ranges even when the network stream accepted the value. */
    public static String encodingError(Stack stack) {
        if(stack==null)return null;
        if(stack.count()<1 || stack.count()>99)return "Value must be within range [1;99]: "+stack.count();
        for(var change:stack.patch()) if(change.value()!=null) {
            String error=encodingError(change.component(),change.value());
            if(error!=null)return error;
        }
        return null;
    }

    public static String encodingError(Component component,Value value) {
        if(value instanceof NumberValue n) {
            int x=n.value();
            return switch(component) {
                case DAMAGE,REPAIR_COST -> x<0?"Value must be non-negative: "+x:null;
                case MAX_STACK_SIZE -> x<1||x>99?"Value must be within range [1;99]: "+x:null;
                case MAX_DAMAGE -> x<1?"Value must be positive: "+x:null;
                default -> null;
            };
        }
        if(value instanceof StockItemContents.Template t)return encodingError(t.stack());
        if(value instanceof StockItemContents.Projectiles p) {
            for(var stack:p.stacks()){String e=encodingError(stack);if(e!=null)return e;}
        }
        if(value instanceof BundleValue b) {
            for(var stack:b.contents()){String e=encodingError(stack);if(e!=null)return e;}
        }
        if(value instanceof ContainerValue c) {
            for(var stack:c.occupied().values()){String e=encodingError(stack);if(e!=null)return e;}
        }
        if(value instanceof StockItemContents.Pot p) {
            for(int i=0;i<4;i++){String e=encodingError(p.side(i));if(e!=null)return e;}
        }
        return null;
    }

    public static CompoundTag toSavedPlay(Stack raw) throws ProtocolException {
        Stack stack = normalizePlay(raw);
        return stack == null ? null : saved(stack, false, false);
    }

    static CompoundTag toSaved(Stack raw, boolean detached) throws ProtocolException {
        Stack stack = normalize(raw, detached);
        return stack == null ? null : saved(stack, false, detached);
    }

    private static CompoundTag saved(Stack stack, boolean template, boolean detached) {
        var all = new HashMap<String, Tag>();
        if (!template || stack.count() != 1) all.put("count", new IntTag(stack.count()));
        all.put("id", new StringTag(REGISTRY.item(stack.item()).key()));
        if (!stack.patch().isEmpty()) {
            var patch = new HashMap<String, Tag>();
            for (Change c : stack.patch()) {
                if (c.component().wireOnly()) continue;
                if (c.value() == null) patch.put("!" + c.component().key(), emptyCompound());
                else patch.put(c.component().key(), savedComponent(c.value(), detached));
            }
            all.put("components", new CompoundTag(patch));
        }
        return new CompoundTag(all);
    }

    /** Encode a projected component exactly as it is written in a saved stack. */
    public static Tag savedComponent(Value value) {
        return savedComponent(value, false);
    }

    private static Tag savedComponent(Value value, boolean detached) {
        return switch (value) {
            case NumberValue n -> new IntTag(n.value());
            case FlagValue b -> new ByteTag((byte) (b.value() ? 1 : 0));
            case UnitValue ignored -> emptyCompound();
            case EnchantmentValue enchantment -> enchantment.empty() ? emptyCompound()
                    : new CompoundTag(Map.of(ENCHANTMENTS.name(enchantment.index()), new IntTag(enchantment.level())));
            case StockItemEnchantments.Levels levels -> StockItemEnchantments.saved(levels, detached);
            case BundleValue bundle -> {
                var entries = new ArrayList<Tag>(bundle.contents().size());
                for (Stack child : bundle.contents()) entries.add(saved(child, true, detached));
                yield new ListTag(entries.isEmpty() ? 0 : 10, entries);
            }
            case ContainerValue container -> {
                var entries = new ArrayList<Tag>(container.occupied().size());
                for (var slot : container.occupied().entrySet()) {
                    var record = new HashMap<String, Tag>();
                    record.put("slot", new IntTag(slot.getKey()));
                    record.put("item", saved(slot.getValue(), true, detached));
                    entries.add(new CompoundTag(record));
                }
                yield new ListTag(entries.isEmpty() ? 0 : 10, entries);
            }
            case ItemLiteral text -> text.saved();
            case StockItemLabel text -> text.saved();
            case StockItemLabel.Lore lore -> lore.saved();
            case ItemName name -> name.saved();
            case ItemModel model -> new StringTag(model.id());
            case ItemRarity rarity -> new StringTag(rarity.saved());
            case PresentationId key -> new StringTag(key.id());
            case StockItemMetadata data -> data.saved();
            case StockItemMetadata.Properties properties -> properties.saved();
            case StockModelData model -> {
                var fields = new HashMap<String,Tag>();
                putModelList(fields, "floats", model.floats(), 5, FloatTag::new);
                putModelList(fields, "flags", model.flags(), 1, b -> new ByteTag((byte)(b ? 1 : 0)));
                putModelList(fields, "strings", model.strings(), 8, StringTag::new);
                putModelList(fields, "colors", model.colors(), 3, IntTag::new);
                yield new CompoundTag(fields);
            }
            case StockAnimalVariant.Choice choice -> new StringTag(choice.saved());
            case DyeColor color -> new StringTag(color.saved());
            case DyedColor color -> new IntTag(color.rgb());
            case BreakSound sound -> new StringTag(REGISTRY.stockBreakSoundName(sound.soundId()));
            case ItemLore lore -> {
                var entries = new ArrayList<Tag>(lore.lines().size());
                for (String line : lore.lines()) entries.add(new StringTag(line));
                yield new ListTag(entries.isEmpty() ? 0 : 8, entries);
            }
            case WritableBook book -> book.pages().isEmpty() ? emptyCompound()
                    : new CompoundTag(Map.of("pages", savedPages(book.pages())));
            case WrittenBook book -> {
                var fields = new HashMap<String,Tag>();
                fields.put("title", savedBookText(book.title()));
                fields.put("author", new StringTag(book.author()));
                if (book.generation() != 0) fields.put("generation", new IntTag(book.generation()));
                if (!book.pages().isEmpty()) fields.put("pages", savedPages(book.pages()));
                if (book.resolved()) fields.put("resolved", new ByteTag((byte)1));
                yield new CompoundTag(fields);
            }
            case HiveOccupants hive -> {
                var bees = new ArrayList<Tag>();
                for (var bee : hive.bees()) {
                    var fields = new LinkedHashMap<String,Tag>();
                    fields.put("ticks_in_hive", new IntTag(bee.ticksInHive()));
                    fields.put("entity_data", new CompoundTag(Map.of("id", new StringTag("minecraft:bee"))));
                    fields.put("min_ticks_in_hive", new IntTag(bee.minTicksInHive()));
                    bees.add(new CompoundTag(fields));
                }
                yield new ListTag(bees.isEmpty() ? 0 : 10, bees);
            }
            case FireworkExplosion explosion -> saveExplosion(explosion);
            case Fireworks fireworks -> {
                var fields = new HashMap<String,Tag>();
                if (fireworks.flight() != 0) fields.put("flight_duration", new ByteTag((byte)fireworks.flight()));
                if (!fireworks.explosions().isEmpty()) fields.put("explosions", new ListTag(10,
                        fireworks.explosions().stream().map(e -> (Tag)saveExplosion(e)).toList()));
                yield new CompoundTag(fields);
            }
            case PotionValue potion -> {
                var fields = new HashMap<String,Tag>();
                if (potion.potion() != null) fields.put("potion", new StringTag(potion.potion()));
                if (potion.customColor() != null) fields.put("custom_color", new IntTag(potion.customColor()));
                var effects = new ArrayList<Tag>();
                for (var effect : potion.effects()) {
                    effects.add(new MobEffects.Active(effect.kind(), effect.current(), List.of()).saved());
                }
                if (!effects.isEmpty()) fields.put("custom_effects", new ListTag(10,effects));
                if (potion.customName() != null) fields.put("custom_name", new StringTag(potion.customName()));
                yield new CompoundTag(fields);
            }
            case DurationScale scale -> new FloatTag(scale.factor());
            case StockItemUtility.Lodestone tracker -> tracker.saved();
            case StockItemUtility.DebugProperties properties -> properties.saved();
            case StockDispenseName behavior -> behavior.saved();
            case StockItemTransient ignored -> throw new IllegalArgumentException("wire-only item component cannot be saved");
            case StockItemUtility.Tooltip tooltip -> tooltip.saved();
            case StockItemOrnaments.Entry entry -> entry.saved();
            case StockItemOrnaments.Trim trim -> trim.saved();
            case StockItemOrnaments.Banner banner -> banner.saved();
            case StockItemOrnaments.BannerOptions options -> options.saved();
            case StockItemOrnaments.MapMarks marks -> marks.saved();
            case StockItemContents.Template entry -> saved(entry.stack(), true, detached);
            case StockItemContents.Projectiles projectiles -> new ListTag(projectiles.stacks().isEmpty() ? 0 : 10,
                    projectiles.stacks().stream().map(entry -> (Tag)saved(entry, true, detached)).toList());
            case StockItemContents.Pot pot -> {
                var fields = new HashMap<String,Tag>();
                for (int i = 0; i < 4; i++) if (pot.side(i) != null)
                    fields.put(StockItemContents.Pot.SIDES.get(i), saved(pot.side(i), true, detached));
                yield new CompoundTag(fields);
            }
            case StockItemContents.Recipes recipes -> recipes.saved();
            case StockItemContents.Loot loot -> loot.saved();
            case StockItemAttributes.Modifiers modifiers -> modifiers.saved();
            case StockItemAttributes.Animation animation -> animation.saved();
            case StockItemSign sign -> sign.saved();
            case StockItemEffectsData.Consumable consume -> consume.saved();
            case StockItemEffectsData.Protection protection -> protection.saved();
            case StockItemUseData.Descriptor use -> use.saved();
            case StockItemEquipmentData.Tool tool -> tool.saved();
            case StockItemEquipmentData.Equippable equipment -> equipment.saved();
            case StockItemEquipmentData.Visibility visibility -> visibility.saved();
            case StockItemCombatData.Shield shield -> shield.saved();
            case StockItemCombatData.Kinetic kinetic -> kinetic.saved();
            case StockItemWorldData.Typed data -> data.saved();
            case StockItemWorldData.Hive hive -> hive.saved();
            case StockItemWorldData.Fuel fuel -> fuel.saved();
            case StockItemBlockFilter filter -> filter.saved();
            case StockItemLock lock -> lock.saved();
            case StockBookCodec.StyledBook book -> {
                var fields = new HashMap<String,Tag>();
                fields.put("title", savedBookText(book.title()));
                fields.put("author", new StringTag(book.author()));
                if (book.generation() != 0) fields.put("generation", new IntTag(book.generation()));
                if (!book.pages().isEmpty()) fields.put("pages", new ListTag(10, book.pages().stream().map(p -> (Tag)savedStyledPage(p)).toList()));
                if (book.resolved()) fields.put("resolved", new ByteTag((byte)1));
                yield new CompoundTag(fields);
            }
            case StockItemTuning.Charge charge -> new FloatTag(charge.value());
            case StockItemTuning.DamageType type -> new StringTag(type.name());
            case StockItemTuning.Transformer transformer -> new StringTag(transformer.name());
            case StockItemTuning.UseEffects use -> {
                var fields = new HashMap<String,Tag>();
                if (use.sprint()) fields.put("can_sprint", new ByteTag((byte)1));
                if (!use.vibrations()) fields.put("interact_vibrations", new ByteTag((byte)0));
                if (use.speed() != 0.2F) fields.put("speed_multiplier", new FloatTag(use.speed()));
                yield new CompoundTag(fields);
            }
            case StewEffects stew -> new ListTag(stew.effects().isEmpty() ? 0 : 10,
                    stew.effects().stream().map(e -> (Tag) savedStewEffect(e)).toList());
            case FoodValue food -> {
                var fields = new HashMap<String,Tag>();
                fields.put("nutrition", new IntTag(food.nutrition()));
                fields.put("saturation", new FloatTag(food.saturation() == 0F ? 0F : food.saturation()));
                if (food.canAlwaysEat()) fields.put("can_always_eat", new ByteTag((byte)1));
                yield new CompoundTag(fields);
            }
            case DisplayProfile profile -> profile.saved();
        };
    }

    /** HashOps.CRC32C for scalar values and registry-bound single stock enchantments. */
    public static HashedStack hashVisible(Stack raw) throws ProtocolException { return hashVisible(raw, false); }

    public static HashedStack hashVisiblePlay(Stack raw) throws ProtocolException {
        return hashNormalized(normalizePlay(raw));
    }

    /** Native click predictions hash the persistent result fields, not the wire-only SCALE. */
    public static HashedStack hashVisibleMapResult(Stack preview)throws ProtocolException {
        return hashNormalized(normalizePlay(REGISTRY.ordinaryMapResult(preview)));
    }

    public static HashedStack hashVisibleCartographyResult(Stack preview)throws ProtocolException {
        return hashNormalized(normalizePlay(REGISTRY.ordinaryCartographyResult(preview)));
    }

    static HashedStack hashVisible(Stack raw, boolean detached) throws ProtocolException {
        return hashNormalized(normalize(raw, detached));
    }
    private static HashedStack hashNormalized(Stack stack) {
        if (stack == null) return HashedStack.EMPTY;
        var added = new LinkedHashMap<Integer, Integer>();
        var removed = new LinkedHashSet<Integer>();
        for (Change change : stack.patch()) {
            if (change.component().wireOnly()) continue;
            int id = REGISTRY.componentId(change.component());
            if (change.value() == null) removed.add(id);
            else added.put(id, hash(change.value()));
        }
        return new HashedStack(stack.item(), stack.count(), added, removed);
    }

    public static int id(String item) {
        Integer id = ITEMS.get(item);
        if (id == null) throw new IllegalArgumentException("Not a stock item");
        return id;
    }

    public static String name(int id) { return REGISTRY.item(id).key(); }

    public static byte[] toClientboundStack(Stack stack) throws ProtocolException { return toClientboundStack(stack, false); }

    static byte[] toClientboundStack(Stack stack, boolean detached) throws ProtocolException {
        var w = new PacketWriter();
        (detached ? REGISTRY.stockModelCodec() : REGISTRY.stockLiteralCodec()).write(w, stack);
        return w.toByteArray();
    }

    public static Stack fromClientboundStack(PacketReader r) throws ProtocolException { return fromClientboundStack(r, false); }

    static Stack fromClientboundStack(PacketReader r, boolean detached) throws ProtocolException {
        return (detached ? REGISTRY.stockModelCodec() : REGISTRY.stockLiteralCodec()).read(r);
    }

    private static Stack normalize(Stack raw, boolean detached) throws ProtocolException {
        if (raw == null) return null;
        // Use the identical default/elision/order policy as the outgoing slot/cursor implementation.
        var bytes = toClientboundStack(raw, detached);
        var r = new PacketReader(bytes);
        var canonical = fromClientboundStack(r, detached);
        r.finish();
        return canonical;
    }

    private static Stack normalizePlay(Stack raw) throws ProtocolException {
        if (raw == null) return null;
        var writer = new PacketWriter();
        var codec = REGISTRY.stockMapCodec();
        codec.write(writer, raw);
        var reader = new PacketReader(writer.toByteArray());
        Stack canonical = codec.read(reader);
        reader.finish();
        return canonical;
    }

    private static int hash(Value value) {
        var h = new CRC32C();
        switch (value) {
            case NumberValue n -> {
                h.update(8);
                littleInt(h, n.value());
            }
            case FlagValue flag -> {
                h.update(13);
                h.update(flag.value() ? 1 : 0);
            }
            case UnitValue ignored -> {
                h.update(2); // empty record is the empty map (start and end), not a missing value
                h.update(3);
            }
            case EnchantmentValue enchantment -> {
                h.update(2);
                if (!enchantment.empty()) {
                    littleInt(h, hashString(ENCHANTMENTS.name(enchantment.index())));
                    littleInt(h, hash(new NumberValue(enchantment.level())));
                }
                h.update(3);
            }
            case StockItemEnchantments.Levels levels -> { return StockItemEnchantments.hash(levels); }
            case BundleValue bundle -> {
                h.update(4); // HashOps list start/end; entries are template codec hashes in order
                for (Stack stack : bundle.contents()) littleInt(h, hashTemplate(stack));
                h.update(5);
            }
            case ContainerValue container -> {
                h.update(4);
                for (var slot : container.occupied().entrySet()) {
                    var fields = new ArrayList<HashEntry>();
                    fields.add(new HashEntry(hashString("slot"), hash(new NumberValue(slot.getKey()))));
                    fields.add(new HashEntry(hashString("item"), hashTemplate(slot.getValue())));
                    littleInt(h, hashMap(fields));
                }
                h.update(5);
            }
            case ItemName name -> {
                if (!name.translated()) return hashString(name.text());
                var fields = new ArrayList<HashEntry>();
                fields.add(new HashEntry(hashString("translate"), hashString(name.text())));
                return hashMap(fields);
            }
            case ItemModel model -> { return hashString(model.id()); }
            case ItemRarity rarity -> { return hashString(rarity.saved()); }
            case PresentationId key -> { return hashString(key.id()); }
            case StockItemMetadata data -> { return hashMetadata(data.saved()); }
            case StockItemMetadata.Properties properties -> { return hashMetadata(properties.saved()); }
            case StockModelData model -> {
                var fields = new ArrayList<HashEntry>();
                hashModelChannel(fields, "floats", model.floats(), v -> {
                    var bits = new CRC32C(); bits.update(10); littleInt(bits, Float.floatToRawIntBits(v));
                    return (int)bits.getValue();
                });
                hashModelChannel(fields, "flags", model.flags(), v -> hash(new FlagValue(v)));
                hashModelChannel(fields, "strings", model.strings(), StockItemData::hashString);
                hashModelChannel(fields, "colors", model.colors(), v -> hash(new NumberValue(v)));
                return hashMap(fields);
            }
            case StockAnimalVariant.Choice choice -> { return hashString(choice.saved()); }
            case DyeColor color -> { return hashString(color.saved()); }
            case DyedColor color -> { return hash(new NumberValue(color.rgb())); }
            case BreakSound sound -> { return hashString(REGISTRY.stockBreakSoundName(sound.soundId())); }
            case ItemLiteral text -> {
                if (text.siblings().isEmpty()) return hashString(text.text());
                var fields = new ArrayList<HashEntry>();
                fields.add(new HashEntry(hashString("text"), hashString(text.text())));
                fields.add(new HashEntry(hashString("extra"), hash(new ItemLore(text.siblings()))));
                return hashMap(fields);
            }
            case ItemLore lore -> {
                h.update(4);
                for (String line : lore.lines()) littleInt(h, hashString(line));
                h.update(5);
            }
            case StockItemLabel label -> { return hashLabel(label.saved()); }
            case StockItemLabel.Lore lore -> { return hashLabel(lore.saved()); }
            case WritableBook book -> {
                var fields = new ArrayList<HashEntry>();
                if (!book.pages().isEmpty()) fields.add(new HashEntry(hashString("pages"), hashBookPages(book.pages())));
                return hashMap(fields);
            }
            case WrittenBook book -> {
                var fields = new ArrayList<HashEntry>();
                fields.add(new HashEntry(hashString("title"), hashBookText(book.title())));
                fields.add(new HashEntry(hashString("author"), hashString(book.author())));
                if (book.generation() != 0) fields.add(new HashEntry(hashString("generation"), hash(new NumberValue(book.generation()))));
                if (!book.pages().isEmpty()) fields.add(new HashEntry(hashString("pages"), hashBookPages(book.pages())));
                if (book.resolved()) fields.add(new HashEntry(hashString("resolved"), hash(new FlagValue(true))));
                return hashMap(fields);
            }
            case HiveOccupants hive -> {
                h.update(4);
                var identity = new ArrayList<HashEntry>();
                identity.add(new HashEntry(hashString("id"), hashString("minecraft:bee")));
                int entity = hashMap(identity);
                for (var bee : hive.bees()) {
                    var fields = new ArrayList<HashEntry>();
                    fields.add(new HashEntry(hashString("entity_data"), entity));
                    fields.add(new HashEntry(hashString("ticks_in_hive"), hash(new NumberValue(bee.ticksInHive()))));
                    fields.add(new HashEntry(hashString("min_ticks_in_hive"), hash(new NumberValue(bee.minTicksInHive()))));
                    littleInt(h, hashMap(fields));
                }
                h.update(5);
            }
            case FireworkExplosion explosion -> { return hashExplosion(explosion); }
            case Fireworks fireworks -> {
                var fields = new ArrayList<HashEntry>();
                if (fireworks.flight() != 0) {
                    var flight = new CRC32C(); flight.update(6); flight.update(fireworks.flight());
                    fields.add(new HashEntry(hashString("flight_duration"), (int)flight.getValue()));
                }
                if (!fireworks.explosions().isEmpty()) {
                    var list = new CRC32C(); list.update(4);
                    for (var e : fireworks.explosions()) littleInt(list, hashExplosion(e));
                    list.update(5);
                    fields.add(new HashEntry(hashString("explosions"), (int)list.getValue()));
                }
                return hashMap(fields);
            }
            case PotionValue potion -> {
                var effects = new CRC32C();
                effects.update(4);
                for (var effect : potion.effects()) littleInt(effects, hashPotionEffect(effect));
                effects.update(5);
                var fields = new ArrayList<HashEntry>();
                if (potion.potion() != null) fields.add(new HashEntry(hashString("potion"), hashString(potion.potion())));
                if (potion.customColor() != null) fields.add(new HashEntry(hashString("custom_color"), hash(new NumberValue(potion.customColor()))));
                if (!potion.effects().isEmpty()) fields.add(new HashEntry(hashString("custom_effects"), (int) effects.getValue()));
                if (potion.customName() != null) fields.add(new HashEntry(hashString("custom_name"), hashString(potion.customName())));
                return hashMap(fields);
            }
            case DurationScale scale -> { return hashFloat(scale.factor()); }
            case StockItemUtility.DebugProperties properties -> { return hashMetadata(properties.saved()); }
            case StockItemOrnaments.MapMarks marks -> { return hashMetadata(marks.saved()); }
            case StockItemOrnaments.BannerOptions options -> { return hashMetadata(options.saved()); }
            case StockItemContents.Template item -> { return hashTemplate(item.stack()); }
            case StockItemContents.Projectiles projectiles -> {
                h.update(4);
                for (var stack : projectiles.stacks()) littleInt(h, hashTemplate(stack));
                h.update(5);
            }
            case StockItemContents.Pot pot -> {
                var fields = new ArrayList<HashEntry>();
                for (int i = 0; i < 4; i++) if (pot.side(i) != null)
                    fields.add(new HashEntry(hashString(StockItemContents.Pot.SIDES.get(i)), hashTemplate(pot.side(i))));
                return hashMap(fields);
            }
            case StockItemContents.Recipes recipes -> { return hashMetadata(recipes.saved()); }
            case StockItemContents.Loot loot -> { return hashMetadata(loot.saved()); }
            case StockItemAttributes.Animation animation -> { return hashMetadata(animation.saved()); }
            case StockItemEffectsData.Consumable consume -> { return hashEffectData(consume.saved()); }
            case StockItemEffectsData.Protection protection -> { return hashEffectData(protection.saved()); }
            case StockItemUseData.Descriptor use -> { return hashUseData(use); }
            case StockItemEquipmentData.Tool tool -> { return hashFlagData(tool.saved(),EQUIPMENT_FLAGS); }
            case StockItemEquipmentData.Equippable equipment -> { return hashFlagData(equipment.saved(),EQUIPMENT_FLAGS); }
            case StockItemEquipmentData.Visibility visibility -> { return hashMetadata(visibility.saved()); }
            case StockItemCombatData.Shield shield -> { return hashMetadata(shield.saved()); }
            case StockItemCombatData.Kinetic kinetic -> { return hashMetadata(kinetic.saved()); }
            case StockItemWorldData.Typed data -> { return hashMetadata(data.saved()); }
            case StockItemWorldData.Hive hive -> { return hashMetadata(hive.saved()); }
            case StockItemWorldData.Fuel fuel -> { return hashMetadata(fuel.saved()); }
            case StockItemBlockFilter filter -> { return hashMetadata(filter.saved()); }
            case StockItemLock lock -> { return hashMetadata(lock.saved()); }
            case StockItemSign sign -> {
                var fields = new ArrayList<HashEntry>();
                fields.add(new HashEntry(hashString("messages"), hashPassiveList(sign.messages())));
                if (sign.filtered() != null) fields.add(new HashEntry(hashString("filtered_messages"), hashPassiveList(sign.filtered())));
                fields.add(new HashEntry(hashString("color"), hashString(sign.color().saved())));
                fields.add(new HashEntry(hashString("has_glowing_text"), hash(new FlagValue(sign.glowing()))));
                return hashMap(fields);
            }
            case StockBookCodec.StyledBook book -> {
                var fields = new ArrayList<HashEntry>();
                fields.add(new HashEntry(hashString("title"), hashBookText(book.title())));
                fields.add(new HashEntry(hashString("author"), hashString(book.author())));
                if (book.generation() != 0) fields.add(new HashEntry(hashString("generation"), hash(new NumberValue(book.generation()))));
                if (!book.pages().isEmpty()) {
                    var list = new CRC32C();
                    list.update(4);
                    for (var page : book.pages()) {
                        var parts = new ArrayList<HashEntry>();
                        parts.add(new HashEntry(hashString("raw"), hashLabel(page.raw())));
                        if (page.filtered() != null) parts.add(new HashEntry(hashString("filtered"), hashLabel(page.filtered())));
                        littleInt(list, hashMap(parts));
                    }
                    list.update(5);
                    fields.add(new HashEntry(hashString("pages"), (int)list.getValue()));
                }
                if (book.resolved()) fields.add(new HashEntry(hashString("resolved"), hash(new FlagValue(true))));
                return hashMap(fields);
            }
            case StockItemAttributes.Modifiers modifiers -> {
                h.update(4);
                for (var modifier : modifiers.entries()) littleInt(h, hashModifier(modifier));
                h.update(5);
            }
            case StockItemOrnaments.Entry entry -> { return hashOrnament(entry); }
            case StockItemOrnaments.Trim trim -> {
                return hashMap(new ArrayList<>(List.of(new HashEntry(hashString("material"), hashOrnament(trim.material())),
                        new HashEntry(hashString("pattern"), hashOrnament(trim.pattern())))));
            }
            case StockItemOrnaments.Banner banner -> {
                h.update(4);
                for (var layer : banner.layers()) littleInt(h, hashMap(new ArrayList<>(List.of(
                        new HashEntry(hashString("pattern"), hashOrnament(layer.pattern())),
                        new HashEntry(hashString("color"), hashString(layer.color().saved()))))));
                h.update(5);
            }
            case StockItemUtility.Lodestone tracker -> {
                var fields = new ArrayList<HashEntry>();
                if (tracker.target() != null) fields.add(new HashEntry(hashString("target"), hashMetadata(tracker.target().saved())));
                if (!tracker.tracked()) fields.add(new HashEntry(hashString("tracked"), hash(new FlagValue(false))));
                return hashMap(fields);
            }
            case StockDispenseName behavior -> { return hashString(behavior.name()); }
            case StockItemTransient ignored -> throw new IllegalArgumentException("wire-only item component cannot be hashed");
            case StockItemUtility.Tooltip tooltip -> {
                var fields = new ArrayList<HashEntry>();
                if (!tooltip.splitLines()) fields.add(new HashEntry(hashString("split_lines"), hash(new FlagValue(false))));
                if (tooltip.hidden()) fields.add(new HashEntry(hashString("hide_tooltip"), hash(new FlagValue(true))));
                if (!tooltip.hiddenComponents().isEmpty())
                    fields.add(new HashEntry(hashString("hidden_components"), hashMetadata(tooltip.saved().children().get("hidden_components"))));
                return hashMap(fields);
            }
            case StockItemTuning.Charge charge -> { return hashFloat(charge.value()); }
            case StockItemTuning.DamageType type -> { return hashString(type.name()); }
            case StockItemTuning.Transformer transformer -> { return hashString(transformer.name()); }
            case StockItemTuning.UseEffects use -> {
                var fields = new ArrayList<HashEntry>();
                if (use.sprint()) fields.add(new HashEntry(hashString("can_sprint"), hash(new FlagValue(true))));
                if (!use.vibrations()) fields.add(new HashEntry(hashString("interact_vibrations"), hash(new FlagValue(false))));
                if (use.speed() != 0.2F) fields.add(new HashEntry(hashString("speed_multiplier"), hashFloat(use.speed())));
                return hashMap(fields);
            }
            case StewEffects stew -> {
                h.update(4);
                for (var effect : stew.effects()) {
                    var fields = new ArrayList<HashEntry>();
                    fields.add(new HashEntry(hashString("id"), hashString("minecraft:" + effect.kind().path())));
                    if (effect.duration() != 160)
                        fields.add(new HashEntry(hashString("duration"), hash(new NumberValue(effect.duration()))));
                    littleInt(h, hashMap(fields));
                }
                h.update(5);
            }
            case FoodValue food -> {
                var fields = new ArrayList<HashEntry>();
                fields.add(new HashEntry(hashString("nutrition"), hash(new NumberValue(food.nutrition()))));
                var saturation = new CRC32C();
                saturation.update(10);
                littleInt(saturation, Float.floatToRawIntBits(food.saturation() == 0F ? 0F : food.saturation()));
                fields.add(new HashEntry(hashString("saturation"), (int) saturation.getValue()));
                if (food.canAlwaysEat()) fields.add(new HashEntry(hashString("can_always_eat"), hash(new FlagValue(true))));
                return hashMap(fields);
            }
            case DisplayProfile profile -> {
                var fields = new ArrayList<HashEntry>();
                if (profile.name() != null) fields.add(new HashEntry(hashString("name"), hashString(profile.name())));
                if (profile.id() != null) {
                    var encoded = new CRC32C();
                    encoded.update(16);
                    for (int limb : limbs(profile.id())) littleInt(encoded, limb);
                    encoded.update(17);
                    fields.add(new HashEntry(hashString("id"), (int) encoded.getValue()));
                }
                var saved=profile.saved().children();
                for(String key:List.of("properties","texture","cape","elytra","model"))
                    if(saved.containsKey(key)) fields.add(new HashEntry(hashString(key),hashMetadata(saved.get(key))));
                return hashMap(fields);
            }
        }
        return (int) h.getValue();
    }

    private static int hashLabel(Tag body) {
        return switch (body) {
            case StringTag text -> hashString(text.value());
            case ByteTag flag -> hash(new FlagValue(flag.value()!=0));
            case CompoundTag fields -> {
                var entries=new ArrayList<HashEntry>();
                fields.children().forEach((key,value)->entries.add(new HashEntry(hashString(key),hashLabel(value))));
                yield hashMap(entries);
            }
            case ListTag children -> {
                var list=new CRC32C();list.update(4);
                for (Tag child:children.elements()) littleInt(list,hashLabel(BlockSavedText.unwrap(child)));
                list.update(5);yield (int)list.getValue();
            }
            default -> throw new IllegalStateException("unprojected item label type");
        };
    }

    private static int hashMetadata(Tag value) {
        var h=new CRC32C();
        switch(value) {
            case End ignored -> h.update(1);
            case ByteTag n -> {h.update(6);h.update(n.value());}
            case ShortTag n -> {h.update(7);h.update(n.value()&255);h.update(n.value()>>>8&255);}
            case IntTag n -> {h.update(8);littleInt(h,n.value());}
            case LongTag n -> {h.update(9);metadataLong(h,n.value());}
            case FloatTag n -> {h.update(10);littleInt(h,Float.floatToRawIntBits(n.value()));}
            case DoubleTag n -> {h.update(11);metadataLong(h,Double.doubleToRawLongBits(n.value()));}
            case ByteArrayTag n -> {h.update(14);h.update(n.value());h.update(15);}
            case IntArrayTag n -> {h.update(16);for(int v:n.value())littleInt(h,v);h.update(17);}
            case LongArrayTag n -> {h.update(18);for(long v:n.value())metadataLong(h,v);h.update(19);}
            case StringTag text -> {return hashString(text.value());}
            case ListTag list -> {
                h.update(4);for(Tag child:list.elements())littleInt(h,hashMetadata(BlockSavedText.unwrap(child)));h.update(5);
            }
            case CompoundTag map -> {
                var fields=new ArrayList<HashEntry>();
                map.children().forEach((key,v)->fields.add(new HashEntry(hashString(key),hashMetadata(v))));
                return hashMap(fields);
            }
        }
        return (int)h.getValue();
    }

    private static void metadataLong(CRC32C h,long x) { littleInt(h,(int)x);littleInt(h,(int)(x>>>32)); }

    private static CompoundTag savedStyledPage(StockBookCodec.Page page) {
        var fields = new HashMap<String,Tag>();
        fields.put("raw", page.raw());
        if (page.filtered() != null) fields.put("filtered", page.filtered());
        return new CompoundTag(fields);
    }

    private static int hashPassiveList(List<StockItemLabel> values) {
        var list = new CRC32C();
        list.update(4);
        for (var text : values) littleInt(list, hashLabel(text.saved()));
        list.update(5);
        return (int)list.getValue();
    }

    private static CompoundTag savedBookText(BookText text) {
        var fields = new HashMap<String,Tag>();
        fields.put("raw", new StringTag(text.raw()));
        if (text.filtered() != null) fields.put("filtered", new StringTag(text.filtered()));
        return new CompoundTag(fields);
    }

    private static <T> void putModelList(Map<String,Tag> fields, String key, List<T> values, int type,
                                         java.util.function.Function<T,Tag> encode) {
        if (!values.isEmpty()) fields.put(key, new ListTag(type, values.stream().map(encode).toList()));
    }

    private static <T> void hashModelChannel(List<HashEntry> fields, String key, List<T> values,
                                             java.util.function.ToIntFunction<T> encode) {
        if (values.isEmpty()) return;
        var list = new CRC32C();
        list.update(4);
        for (var value : values) littleInt(list, encode.applyAsInt(value));
        list.update(5);
        fields.add(new HashEntry(hashString(key), (int)list.getValue()));
    }

    private static ListTag savedPages(List<BookText> pages) {
        return new ListTag(10, pages.stream().map(p -> (Tag)savedBookText(p)).toList());
    }

    private static int hashBookText(BookText text) {
        var fields = new ArrayList<HashEntry>();
        fields.add(new HashEntry(hashString("raw"), hashString(text.raw())));
        if (text.filtered() != null) fields.add(new HashEntry(hashString("filtered"), hashString(text.filtered())));
        return hashMap(fields);
    }

    private static int hashBookPages(List<BookText> pages) {
        var h = new CRC32C();
        h.update(4);
        for (var page : pages) littleInt(h, hashBookText(page));
        h.update(5);
        return (int) h.getValue();
    }

    private static int hashPotionEffect(PotionEffect effect) {
        var d = effect.current();
        var fields = new ArrayList<HashEntry>();
        fields.add(new HashEntry(hashString("id"), hashString("minecraft:" + effect.kind().path())));
        if (d.amplifier() != 0) {
            var raw = new CRC32C();
            raw.update(6);
            raw.update(d.amplifier());
            fields.add(new HashEntry(hashString("amplifier"), (int) raw.getValue()));
        }
        if (d.duration() != 0) fields.add(new HashEntry(hashString("duration"), hash(new NumberValue(d.duration()))));
        if (d.ambient()) fields.add(new HashEntry(hashString("ambient"), hash(new FlagValue(true))));
        if (!d.visible()) fields.add(new HashEntry(hashString("show_particles"), hash(new FlagValue(false))));
        fields.add(new HashEntry(hashString("show_icon"), hash(new FlagValue(d.showIcon()))));
        return hashMap(fields);
    }

    private static HiveOccupants readHive(Object raw, boolean nbt) {
        List<?> entries = raw instanceof ListTag tag ? tag.elements() : raw instanceof List<?> list ? list : null;
        if (entries == null || entries.size() > ScalarItemStacks.HIVE_OCCUPANTS) return null;
        var bees = new ArrayList<BeeOccupant>(entries.size());
        for (var item : entries) {
            var fields = record(item);
            if (fields == null || fields.size() != 3) return null;
            var entity = record(fields.get("entity_data"));
            String id = entity == null ? null : string(entity.get("id"));
            if (entity == null || entity.size() != 1 || id == null || !whole(id).equals("minecraft:bee")) return null;
            Integer ticks = intValue(fields.get("ticks_in_hive"), nbt);
            Integer minimum = intValue(fields.get("min_ticks_in_hive"), nbt);
            if (ticks == null || minimum == null) return null;
            bees.add(new BeeOccupant(ticks, minimum));
        }
        return new HiveOccupants(bees);
    }

    private static FireworkExplosion parseExplosion(Object value, boolean nbt, boolean extended) {
        var fields = record(value);
        if (fields == null || !extended && !fields.keySet().stream().allMatch(Set.of("shape", "colors", "fade_colors", "has_trail", "has_twinkle")::contains)) return null;
        String shape = string(fields.get("shape"));
        var colors = fireworkColors(fields.get("colors"), nbt);
        var fade = fireworkColors(fields.get("fade_colors"), nbt);
        Boolean trail = fireworkFlag(fields.get("has_trail"), nbt), twinkle = fireworkFlag(fields.get("has_twinkle"), nbt);
        if (shape == null || colors == null || fade == null || trail == null || twinkle == null) return null;
        try { return new FireworkExplosion(FireworkShape.named(shape), colors, fade, trail, twinkle); }
        catch (IllegalArgumentException invalid) { return null; }
    }
    private static Fireworks parseFireworks(Object value, boolean nbt, boolean extended) {
        var fields = record(value);
        if (fields == null || !extended && !fields.keySet().stream().allMatch(Set.of("flight_duration", "explosions")::contains)) return null;
        Integer flight = fields.containsKey("flight_duration") ? intValue(fields.get("flight_duration"), nbt) : 0;
        if (flight == null) return null;
        if (nbt && flight < 0 && fields.get("flight_duration") instanceof ByteTag) flight &= 255;
        if (flight < 0 || flight > 255) return null;
        Object raw = fields.get("explosions");
        List<?> entries = raw == null ? List.of() : raw instanceof ListTag t ? t.elements() : raw instanceof List<?> l ? l : null;
        if (entries == null || entries.size() > 256) return null;
        var explosions = new ArrayList<FireworkExplosion>();
        for (Object entry : entries) {
            var explosion = parseExplosion(entry, nbt, extended);
            if (explosion == null) return null;
            explosions.add(explosion);
        }
        return new Fireworks(flight, explosions);
    }
    private static String fireworkExplosionError(Object value, boolean nbt) {
        var fields = record(value);
        if (fields == null) return (nbt ? "Not a map: " : "Not a JSON object: ") + display(value, nbt);
        Object raw = fields.get("shape");
        String shape = string(raw), error = null;
        if (raw == null) error = "No key shape in MapLike[" + display(value, nbt) + "]";
        else if (shape == null) error = stringError(raw, nbt);
        else try { FireworkShape.named(shape); }
        catch (IllegalArgumentException invalid) { error = "Unknown element name: " + shape; }
        var errors = new ArrayList<String>();
        if (error != null) errors.add(error);
        for (String name : List.of("colors", "fade_colors")) {
            Object input = fields.get(name);
            if (input == null || fireworkColors(input, nbt) != null) continue;
            List<?> entries = input instanceof Tag tag ? ChunkSidecarNbt.elements(tag)
                    : input instanceof List<?> list ? list : null;
            if (entries == null) errors.add(StockItemText.notList(input, nbt));
            else if (entries.size() <= 256) {
                String invalid = null;
                for (Object entry : entries) if (intValue(entry, nbt) == null)
                    invalid = StockItemText.prepend(invalid, numberError(entry, nbt));
                if (invalid != null) errors.add(invalid);
            }
        }
        for (String name : List.of("has_trail", "has_twinkle")) {
            Object input = fields.get(name);
            if (input != null && fireworkFlag(input, nbt) == null) errors.add(booleanError(input, nbt));
        }
        return errors.isEmpty() ? null : String.join("; ", errors);
    }
    private static List<Integer> fireworkColors(Object raw, boolean nbt) {
        if (raw == null) return List.of();
        if (raw instanceof IntArrayTag a) return a.value().length > 256 ? null : java.util.Arrays.stream(a.value()).boxed().toList();
        List<?> entries = raw instanceof ListTag t ? t.elements() : raw instanceof List<?> l ? l : null;
        if (entries == null || entries.size() > 256) return null;
        var colors = new ArrayList<Integer>();
        for (Object entry : entries) {
            Integer color = intValue(entry, nbt);
            if (color == null) return null;
            colors.add(color);
        }
        return colors;
    }
    private static Boolean fireworkFlag(Object raw, boolean nbt) {
        if (raw == null) return false;
        if (!nbt) return raw instanceof Boolean b ? b : null;
        Integer value = intValue(raw, true);
        return value == null ? null : value != 0;
    }
    private static CompoundTag saveExplosion(FireworkExplosion e) {
        var fields = new HashMap<String,Tag>();
        fields.put("shape", new StringTag(e.shape().saved()));
        if (!e.colors().isEmpty()) fields.put("colors", intList(e.colors()));
        if (!e.fadeColors().isEmpty()) fields.put("fade_colors", intList(e.fadeColors()));
        if (e.trail()) fields.put("has_trail", new ByteTag((byte)1));
        if (e.twinkle()) fields.put("has_twinkle", new ByteTag((byte)1));
        return new CompoundTag(fields);
    }
    private static ListTag intList(List<Integer> values) {
        return new ListTag(3, values.stream().map(v -> (Tag)new IntTag(v)).toList());
    }
    private static int hashExplosion(FireworkExplosion e) {
        var fields = new ArrayList<HashEntry>();
        fields.add(new HashEntry(hashString("shape"), hashString(e.shape().saved())));
        for (var entry : Map.of("colors", e.colors(), "fade_colors", e.fadeColors()).entrySet()) {
            if (entry.getValue().isEmpty()) continue;
            var list = new CRC32C(); list.update(4);
            for (int color : entry.getValue()) littleInt(list, hash(new NumberValue(color)));
            list.update(5);
            fields.add(new HashEntry(hashString(entry.getKey()), (int)list.getValue()));
        }
        if (e.trail()) fields.add(new HashEntry(hashString("has_trail"), hash(new FlagValue(true))));
        if (e.twinkle()) fields.add(new HashEntry(hashString("has_twinkle"), hash(new FlagValue(true))));
        return hashMap(fields);
    }

    private static CompoundTag savedStewEffect(StewEffect effect) {
        var fields = new HashMap<String,Tag>();
        fields.put("id", new StringTag("minecraft:" + effect.kind().path()));
        if (effect.duration() != 160) fields.put("duration", new IntTag(effect.duration()));
        return new CompoundTag(fields);
    }

    private static StewEffects parseStew(Object raw, boolean nbt) {
        List<?> entries = raw instanceof ListTag tag ? tag.elements() : raw instanceof List<?> list ? list : null;
        if (entries == null || entries.size() > ScalarItemStacks.POTION_EFFECTS) return null;
        var effects = new ArrayList<StewEffect>(entries.size());
        for (Object entry : entries) {
            var fields = record(entry);
            if (fields == null || !fields.keySet().stream().allMatch(Set.of("id","duration")::contains)) return null;
            String id = string(fields.get("id"));
            var kind = id == null ? null : MobEffects.find(id).orElse(null);
            if (kind == null) return null;
            Integer duration = fields.get("duration") == null ? null : intValue(fields.get("duration"), nbt);
            effects.add(new StewEffect(kind, duration == null ? 160 : duration));
        }
        return new StewEffects(effects);
    }

    private static String numberError(Object value, boolean nbt) {
        return nbt ? "Not a number" : "Not a number: " + display(value, false);
    }

    private static String booleanError(Object value, boolean nbt) {
        return nbt ? "Not a number" : "Not a boolean: " + display(value, false);
    }

    private static String stringError(Object value, boolean nbt) {
        return nbt ? "Not a string" : "Not a string: " + display(value, false);
    }

    private static String potionDiagnostic(Object value, boolean nbt) {
        var fields = record(value);
        if (fields == null || !fields.keySet().equals(Set.of("custom_effects"))) return null;
        Object raw = fields.get("custom_effects");
        List<?> effects = raw instanceof ListTag tag ? tag.elements() : raw instanceof List<?> list ? list : null;
        if (effects == null || effects.size() != 1) return null;
        var stage = record(effects.getFirst());
        if (stage == null) return null;
        String id = string(stage.get("id"));
        if (id == null) return null;
        if (stage.size() == 1 && MobEffects.find(id).isEmpty() && ScalarItemStacks.stockModelId(whole(id)))
            return "Unknown registry key in ResourceKey[minecraft:root / minecraft:mob_effect]: " + whole(id);
        var hidden = record(stage.get("hidden_effect"));
        if (hidden == null || !hidden.keySet().equals(Set.of("duration")) || MobEffects.find(id).isEmpty()) return null;
        var outer = new HashMap<>(stage);
        outer.remove("hidden_effect");
        return effectDetails(outer, nbt, true) != null && (hidden.get("duration") == null || intValue(hidden.get("duration"), nbt) == null)
                ? numberError(hidden.get("duration"), nbt) : null;
    }

    private static PotionValue parsePotion(Object value, boolean nbt, boolean display) {
        String alone=string(value);
        if(alone!=null){
            String name=whole(alone);
            return StockPotionContents.index(name)<0?null:new PotionValue(name,List.of());
        }
        var fields = record(value);
        var keys = display ? Set.of("potion", "custom_effects", "custom_color", "custom_name") : Set.of("potion", "custom_effects");
        if (fields == null || !fields.keySet().stream().allMatch(keys::contains)) return null;
        if (fields.isEmpty()) return PotionValue.EMPTY;
        String potion=null;
        if(fields.containsKey("potion")){
            String raw=string(fields.get("potion"));
            if(raw==null||StockPotionContents.index(whole(raw))<0)return null;
            potion=whole(raw);
        }
        Integer color = fields.get("custom_color") == null ? null : intValue(fields.get("custom_color"), nbt);
        if (fields.containsKey("custom_color") && color == null) return null;
        String name = string(fields.get("custom_name"));
        if (fields.containsKey("custom_name") && (name == null || name.length() > ScalarItemStacks.ITEM_LITERAL_UNITS)) return null;
        if (!fields.containsKey("custom_effects")) return new PotionValue(potion, color, List.of(), name);
        var raw = fields.get("custom_effects");
        List<?> entries = raw instanceof ListTag tag ? tag.elements() : raw instanceof List<?> list ? list : null;
        if (entries == null || entries.size() > ScalarItemStacks.POTION_EFFECTS) return null;

        var effects = new ArrayList<PotionEffect>();
        for (Object entry : entries) {
            var stage = record(entry);
            var id = stage == null ? null : string(stage.get("id"));
            var kind = id == null ? null : MobEffects.find(id).orElse(null);
            if (kind == null) return null;
            var first = effectDetails(stage, nbt, true);
            if (first == null) return null;
            // a potion validates hidden effects when loaded, then keeps only the current stage
            int depth = 1;
            while (stage.containsKey("hidden_effect")) {
                if (depth++ == ScalarItemStacks.EFFECT_STAGES) return null;
                stage = record(stage.get("hidden_effect"));
                if (stage == null || effectDetails(stage, nbt, false) == null) return null;
            }
            effects.add(new PotionEffect(kind, first));
        }
        return new PotionValue(potion, color, effects, name);
    }

    private static Map<?,?> record(Object value) {
        return value instanceof CompoundTag tag ? tag.children() : value instanceof Map<?,?> map ? map : null;
    }

    private static Details effectDetails(Map<?,?> fields, boolean nbt, boolean outer) {
        for (Object key : fields.keySet()) {
            if (!(key instanceof String text)) return null;
            switch (text) {
                case "id" -> { if (!outer) return null; }
                case "amplifier", "duration", "ambient", "show_particles", "show_icon", "hidden_effect" -> {}
                default -> { return null; }
            }
        }
        Integer amplifier = fields.containsKey("amplifier") ? intValue(fields.get("amplifier"), nbt) : Integer.valueOf(0);
        Integer duration = fields.containsKey("duration") ? intValue(fields.get("duration"), nbt) : Integer.valueOf(0);
        if (amplifier == null || duration == null) return null;
        Boolean ambient = booleanField(fields, "ambient", nbt, false);
        Boolean particles = booleanField(fields, "show_particles", nbt, true);
        if (ambient == null || particles == null) return null;
        Boolean icon = booleanField(fields, "show_icon", nbt, particles);
        return icon == null ? null : new Details(duration, amplifier & 255, ambient, particles, icon);
    }

    static Boolean booleanField(Map<?,?> fields, String key, boolean nbt, boolean fallback) {
        if (!fields.containsKey(key)) return fallback;
        Object raw = fields.get(key);
        if (!nbt) return raw instanceof Boolean b ? b : null;
        var number = nbtNumber(raw);
        return number == null ? null : number != 0;
    }

    private static FoodValue parseFood(Object value, boolean nbt) {
        Map<?,?> fields = value instanceof CompoundTag tag ? tag.children() : value instanceof Map<?,?> map ? map : null;
        if (fields == null) return null;
        for (Object key : fields.keySet()) {
            if (!"nutrition".equals(key) && !"saturation".equals(key) && !"can_always_eat".equals(key)) return null;
        }
        Integer nutrition = intValue(fields.get("nutrition"), nbt);
        Float saturation = floatValue(fields.get("saturation"), nbt);
        if (nutrition == null || nutrition < 0 || saturation == null || !Float.isFinite(saturation)) return null;
        boolean always = false;
        if (fields.containsKey("can_always_eat")) {
            Object flag = fields.get("can_always_eat");
            var number = nbtNumber(flag);
            if (nbt && number != null) always = number != 0;
            else if (!nbt && flag instanceof Boolean b) always = b;
            else return null;
        }
        return new FoodValue(nutrition, saturation == 0F ? 0F : saturation, always);
    }

    private static Float floatValue(Object value, boolean nbt) {
        if (!nbt) return value instanceof NumberToken token ? Float.parseFloat(token.text()) : null;
        return switch (value) {
            case ByteTag number -> (float) number.value();
            case ShortTag number -> (float) number.value();
            case IntTag number -> (float) number.value();
            case LongTag number -> (float) number.value();
            case FloatTag number -> number.value();
            case DoubleTag number -> (float) number.value();
            default -> null;
        };
    }

    private static String literal(Object value) {
        String text = string(value);
        if (text == null) {
            Map<?, ?> fields = value instanceof CompoundTag tag ? tag.children() : value instanceof Map<?, ?> map ? map : null;
            if (fields == null || fields.size() != 1) return null;
            text = string(fields.get("text"));
        }
        return text != null && ScalarItemStacks.itemLiteralAllowed(text) ? text : null;
    }

    private static DisplayProfile parseDisplayProfile(Object value, boolean nbt, boolean extended) {
        String literal = string(value);
        if (literal != null) {
            var profile = new DisplayProfile(literal, null, false);
            return ScalarItemStacks.displayProfileAllowed(profile) ? profile : null;
        }
        Map<?, ?> map = value instanceof CompoundTag tag ? tag.children() : value instanceof Map<?, ?> m ? m : null;
        if (map == null) return null;
        for (Object key : map.keySet()) {
            if (!"name".equals(key) && !"id".equals(key) && !"properties".equals(key)
                    && !(extended && Set.of("texture","cape","elytra","model").contains(key))) return null;
        }
        var properties=new ArrayList<ScalarItemStacks.ProfileProperty>();
        if (map.containsKey("properties") && !emptyProperties(map.get("properties"))) {
            if(!extended) return null;
            Object raw=map.get("properties");
            var grouped=new LinkedHashMap<String,List<ScalarItemStacks.ProfileProperty>>();
            Map<?,?> object=raw instanceof CompoundTag c?c.children():raw instanceof Map<?,?> m?m:null;
            if(object!=null) {
                if(object.size()>16)return null;
                for(var entry:object.entrySet()) {
                    if(!(entry.getKey() instanceof String name))return null;
                    List<?> values=entry.getValue() instanceof ListTag l?l.elements():entry.getValue() instanceof List<?> l?l:null;
                    if(values==null)return null;
                    for(Object item:values) {
                        String text=string(item); if(text==null)return null;
                        properties.add(new ScalarItemStacks.ProfileProperty(name,text,null));
                    }
                }
            } else {
                List<?> values=raw instanceof ListTag l?l.elements():raw instanceof List<?> l?l:null;
                if(values==null||values.size()>16)return null;
                for(Object item:values) {
                    Map<?,?> row=item instanceof CompoundTag c?c.children():item instanceof Map<?,?> m?m:null;
                    if(row==null)return null;
                    String name=string(row.get("name")),text=string(row.get("value")),sig=string(row.get("signature"));
                    if(name==null||text==null||row.containsKey("signature")&&sig==null)return null;
                    grouped.computeIfAbsent(name,ignored->new ArrayList<>()).add(new ScalarItemStacks.ProfileProperty(name,text,sig));
                }
                grouped.values().forEach(properties::addAll);
            }
        }
        String name = string(map.get("name"));
        UUID id = uuid(map.get("id"), nbt);
        if (map.containsKey("name") && name == null || map.containsKey("id") && id == null) return null;
        String texture=profileId(map,"texture"),cape=profileId(map,"cape"),elytra=profileId(map,"elytra"),model=string(map.get("model"));
        if(map.containsKey("texture")&&texture==null||map.containsKey("cape")&&cape==null
                ||map.containsKey("elytra")&&elytra==null||map.containsKey("model")&&model==null)return null;
        var profile = new DisplayProfile(name, id, name != null && id != null,properties,texture,cape,elytra,model);
        return ScalarItemStacks.displayProfileAllowed(profile) ? profile : null;
    }

    private static String profileId(Map<?,?> map,String key) {
        String value=string(map.get(key));
        if(value==null)return null;
        return value.indexOf(':')<0?"minecraft:"+value:value;
    }

    private static String string(Object value) {
        return value instanceof StringTag tag ? tag.value() : value instanceof String s ? s : null;
    }

    private static boolean emptyProperties(Object value) {
        return switch (value) {
            case CompoundTag tag -> tag.children().isEmpty();
            case ListTag tag -> tag.elements().isEmpty();
            case Map<?, ?> map -> map.isEmpty();
            case List<?> list -> list.isEmpty();
            case null, default -> false;
        };
    }

    static UUID uuid(Object item, boolean nbt) {
        if (item == null) return null;
        int[] ints;
        if (item instanceof IntArrayTag tag) {
            ints = tag.value();
            if (ints.length != 4) return null;
        } else {
            List<?> list = item instanceof ListTag tag ? tag.elements() : item instanceof List<?> l ? l : null;
            if (list == null || list.size() != 4) return null;
            ints = new int[4];
            for (int i = 0; i < 4; i++) {
                Integer number = uuidLimb(list.get(i), nbt);
                if (number == null) return null;
                ints[i] = number;
            }
        }
        return new UUID(((long) ints[0] << 32) | Integer.toUnsignedLong(ints[1]),
                ((long) ints[2] << 32) | Integer.toUnsignedLong(ints[3]));
    }

    private static Integer uuidLimb(Object value, boolean nbt) {
        if (!nbt) {
            if (!(value instanceof NumberToken token)) return null;
            try { return new BigDecimal(token.text()).intValueExact(); }
            catch (ArithmeticException | NumberFormatException outsideInt) { return null; }
        }
        Double number = nbtNumber(value);
        if (number == null || number < Integer.MIN_VALUE || number > Integer.MAX_VALUE || number != Math.rint(number)) return null;
        return number.intValue();
    }

    private static int[] limbs(UUID id) {
        return new int[] {(int)(id.getMostSignificantBits() >>> 32), (int)id.getMostSignificantBits(),
                (int)(id.getLeastSignificantBits() >>> 32), (int)id.getLeastSignificantBits()};
    }

    private static int hashTemplate(Stack stack) {
        var fields = new ArrayList<HashEntry>();
        fields.add(new HashEntry(hashString("id"), hashString(REGISTRY.item(stack.item()).key())));
        if (stack.count() != 1) fields.add(new HashEntry(hashString("count"), hash(new NumberValue(stack.count()))));
        if (!stack.patch().isEmpty()) {
            var patch = new ArrayList<HashEntry>();
            for (Change change : stack.patch()) {
                boolean remove = change.value() == null;
                int k = hashString((remove ? "!" : "") + change.component().key());
                int v = hash(remove ? UnitValue.INSTANCE : change.value());
                patch.add(new HashEntry(k, v));
            }
            fields.add(new HashEntry(hashString("components"), hashMap(patch)));
        }
        return hashMap(fields);
    }

    private record HashEntry(int key, int value) {}
    private static int hashMap(List<HashEntry> entries) {
        entries.sort((left, right) -> {
            int keys = Integer.compareUnsigned(left.key(), right.key());
            return keys != 0 ? keys : Integer.compareUnsigned(left.value(), right.value());
        });
        var h = new CRC32C();
        h.update(2);
        for (HashEntry e : entries) {
            littleInt(h, e.key());
            littleInt(h, e.value());
        }
        h.update(3);
        return (int) h.getValue();
    }

    private static int hashFloat(float value) {
        var h = new CRC32C();
        h.update(10);
        littleInt(h, Float.floatToRawIntBits(value));
        return (int)h.getValue();
    }

    private static int hashString(String s) {
        var h = new CRC32C();
        h.update(12);
        littleInt(h, s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            h.update(c & 0xff);
            h.update(c >>> 8);
        }
        return (int) h.getValue();
    }

    private static void littleInt(CRC32C h, int bits) {
        for (int i = 0; i < 4; i++) h.update((bits >>> (i * 8)) & 0xff);
    }

    private static CompoundTag emptyCompound() { return new CompoundTag(Map.of()); }

    static Integer intValue(Object v, boolean nbt) {
        if (!nbt) {
            if (!(v instanceof NumberToken token)) return null;
            return new BigDecimal(token.text()).intValue();
        }
        return switch (v) {
            case ByteTag number -> (int) number.value();
            case ShortTag number -> (int) number.value();
            case IntTag number -> number.value();
            case LongTag number -> (int) number.value();
            case FloatTag number -> (int) number.value();
            case DoubleTag number -> (int) number.value();
            default -> null;
        };
    }

    static Double nbtNumber(Object value) {
        return switch (value) {
            case ByteTag n -> (double) n.value();
            case ShortTag n -> (double) n.value();
            case IntTag n -> (double) n.value();
            case LongTag n -> (double) n.value();
            case FloatTag n -> (double) n.value();
            case DoubleTag n -> n.value();
            default -> null;
        };
    }

    private static String whole(String id) { return id.indexOf(':') < 0 ? "minecraft:" + id : id; }

    private static Map<String, Integer> items() {
        var map = new HashMap<String, Integer>();
        for (int i = 0; i < REGISTRY.itemCount(); i++) map.put(REGISTRY.item(i).key(), i);
        if (map.size() != REGISTRY.itemCount()) throw new IllegalStateException("duplicate stock item name");
        return Map.copyOf(map);
    }

    private static Map<String, Component> components() {
        var map = new HashMap<String, Component>();
        for (Component c : Component.values()) map.put(c.key(), c);
        return Map.copyOf(map);
    }

    static String display(Object o, boolean nbt) {
        if (nbt && o instanceof Tag t) return NbtInspection.print(t);
        if (o instanceof String s) return quote(s);
        if (o instanceof NumberToken n) return n.text();
        if (o instanceof Map<?, ?> m) return displayMap(m, nbt);
        if (o instanceof List<?> parts) {
            var values = new ArrayList<String>();
            for (Object part : parts) values.add(display(part, nbt));
            return "[" + String.join(",", values) + "]";
        }
        return Objects.toString(o, "null");
    }

    static String displayMap(Map<?, ?> input, boolean nbt) {
        if (nbt) {
            var tags = new LinkedHashMap<String, Tag>();
            for (var e : input.entrySet()) tags.put((String) e.getKey(), (Tag) e.getValue());
            return NbtInspection.print(new CompoundTag(tags));
        }
        var parts = new ArrayList<String>();
        for (var e : input.entrySet()) parts.add(quote((String) e.getKey()) + ":" + display(e.getValue(), false));
        return "{" + String.join(",", parts) + "}";
    }

    private static String quote(String input) {
        var s = new StringBuilder().append('"');
        for (int i = 0; i < input.length(); i++) switch (input.charAt(i)) {
            case '"' -> s.append("\\\"");
            case '\\' -> s.append("\\\\");
            case '\n' -> s.append("\\n");
            case '\r' -> s.append("\\r");
            case '\t' -> s.append("\\t");
            case '\b' -> s.append("\\b");
            case '\f' -> s.append("\\f");
            default -> {
                char c = input.charAt(i);
                if (c < 0x20) s.append(String.format("\\u%04x", (int) c));
                else s.append(c);
            }
        }
        return s.append('"').toString();
    }
}
