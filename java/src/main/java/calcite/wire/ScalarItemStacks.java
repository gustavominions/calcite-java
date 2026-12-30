package calcite.wire;

import calcite.game.MobEffects;
import calcite.game.MobEffects.Details;
import calcite.game.MobEffects.Kind;
import calcite.wire.PlayCreativeSlotPackets.StackDecoder;
import calcite.wire.PlayCreativeSlotPackets.UnsupportedStack;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Registry-backed scalar item components for the pinned 26.4.1 protocols.
 * Unknown or nested components never become empty items or opaque pass-through bytes.
 */
public final class ScalarItemStacks {
    public static final int PATCH_BUDGET = 16, DETACHED_PATCH_BUDGET = 24;
    public static final int BUNDLE_DEPTH = 2, BUNDLE_ENTRIES = 16, STOCK_TREE_NODES = 64, CONTAINER_WIDTH = 256;
    public static final int ITEM_LITERAL_UNITS = 128, ITEM_LORE_LINES = 16, ITEM_LITERAL_SIBLINGS = 16;
    private static final NbtCodec.Limits ITEM_LABEL_READ = new NbtCodec.Limits(3, 20, 6700, ITEM_LITERAL_SIBLINGS);
    private static final NbtCodec.Limits ITEM_LITERAL_READ = new NbtCodec.Limits(1, 1, 3 + 3 * ITEM_LITERAL_UNITS, 1);
    public static final int POTION_EFFECTS = 16, EFFECT_STAGES = 8;
    public static final int HIVE_OCCUPANTS = 3;
    private static final NbtCodec.Limits EMPTY_BEE_DATA = new NbtCodec.Limits(1, 1, 8, 1);
    private static final String STOCK_PRESENTATION = "/calcite/wire/stock-presentation-defaults-26.4.1.tsv";
    private static final NbtCodec.Limits ITEM_NAME_READ = new NbtCodec.Limits(2, 2, 416, 1);
    private static final int MODEL_UNITS = 256;
    private static final String STOCK_BOOK = "/calcite/wire/stock-book-defaults-26.4.1.tsv";
    private static final String STOCK_HIVE = "/calcite/wire/stock-hive-defaults-26.4.1.tsv";
    private static final String STOCK_POTION = "/calcite/wire/stock-potion-defaults-26.4.1.tsv";
    private static final String STOCK_FOOD = "/calcite/wire/stock-food-defaults-26.4.1.tsv";
    private static final String STOCK_LITERAL = "/calcite/wire/stock-literal-item-text-26.4.1.tsv";
    private static final String RESOURCE = "/calcite/wire/scalar-item-defaults-26.4.1.tsv";
    private static final String STOCK_LIMITS = "/calcite/wire/extended-stock-item-defaults-26.4.1.tsv";

    public enum Component {
        DAMAGE("damage", false), REPAIR_COST("repair_cost", false), UNBREAKABLE("unbreakable", false),
        GLINT_OVERRIDE("enchantment_glint_override", false),
        MAX_STACK_SIZE("max_stack_size", true), MAX_DAMAGE("max_damage", true), WAXED("waxed", true),
        ENCHANTMENTS("enchantments", true), STORED_ENCHANTMENTS("stored_enchantments", true),
        BUNDLE_CONTENTS("bundle_contents", true), CONTAINER("container", true), PROFILE("profile", true), LOCK("lock", true),
        CUSTOM_NAME("custom_name", true), LORE("lore", true), FOOD("food", true), POTION_CONTENTS("potion_contents", true), BEES("bees", true), WRITABLE_BOOK("writable_book_content", true), WRITTEN_BOOK("written_book_content", true),
        ITEM_NAME("item_name", true), ITEM_MODEL("item_model", true), RARITY("rarity", true), BREAK_SOUND("break_sound", true),
        DYE("dye", true), DYED_COLOR("dyed_color", true), BASE_COLOR("base_color", true), MAP_ID("map_id", true),
        MAP_POST_PROCESSING("map_post_processing", true), ADDITIONAL_TRADE_COST("additional_trade_cost", true),
        CREATIVE_SLOT_LOCK("creative_slot_lock", true),
        FIREWORK_EXPLOSION("firework_explosion", true), FIREWORKS("fireworks", true),
        WOLF_COLLAR("wolf/collar", StockAnimalVariant.DYE),
        FOX_VARIANT("fox/variant", StockAnimalVariant.FOX),
        SALMON_SIZE("salmon/size", StockAnimalVariant.SALMON),
        PARROT_VARIANT("parrot/variant", StockAnimalVariant.PARROT),
        TROPICAL_FISH_PATTERN("tropical_fish/pattern", StockAnimalVariant.TROPICAL_FISH),
        TROPICAL_FISH_BASE_COLOR("tropical_fish/base_color", StockAnimalVariant.DYE),
        TROPICAL_FISH_PATTERN_COLOR("tropical_fish/pattern_color", StockAnimalVariant.DYE),
        MOOSHROOM_VARIANT("mooshroom/variant", StockAnimalVariant.MOOSHROOM),
        RABBIT_VARIANT("rabbit/variant", StockAnimalVariant.RABBIT),
        HORSE_VARIANT("horse/variant", StockAnimalVariant.HORSE),
        LLAMA_VARIANT("llama/variant", StockAnimalVariant.LLAMA),
        AXOLOTL_VARIANT("axolotl/variant", StockAnimalVariant.AXOLOTL),
        CAT_COLLAR("cat/collar", StockAnimalVariant.DYE),
        SHEEP_COLOR("sheep/color", StockAnimalVariant.DYE),
        SHULKER_COLOR("shulker/color", StockAnimalVariant.DYE),
        CUSHION_COLOR("cushion/color", StockAnimalVariant.DYE),
        VILLAGER_VARIANT("villager/variant", StockAnimalVariant.VILLAGER_VARIANT),
        WOLF_VARIANT("wolf/variant", StockAnimalVariant.WOLF_VARIANT),
        WOLF_SOUND_VARIANT("wolf/sound_variant", StockAnimalVariant.WOLF_SOUND_VARIANT),
        PIG_VARIANT("pig/variant", StockAnimalVariant.PIG_VARIANT),
        PIG_SOUND_VARIANT("pig/sound_variant", StockAnimalVariant.PIG_SOUND_VARIANT),
        COW_VARIANT("cow/variant", StockAnimalVariant.COW_VARIANT),
        COW_SOUND_VARIANT("cow/sound_variant", StockAnimalVariant.COW_SOUND_VARIANT),
        CHICKEN_VARIANT("chicken/variant", StockAnimalVariant.CHICKEN_VARIANT),
        CHICKEN_SOUND_VARIANT("chicken/sound_variant", StockAnimalVariant.CHICKEN_SOUND_VARIANT),
        ZOMBIE_NAUTILUS_VARIANT("zombie_nautilus/variant", StockAnimalVariant.ZOMBIE_NAUTILUS_VARIANT),
        FROG_VARIANT("frog/variant", StockAnimalVariant.FROG_VARIANT),
        CAT_VARIANT("cat/variant", StockAnimalVariant.CAT_VARIANT),
        CAT_SOUND_VARIANT("cat/sound_variant", StockAnimalVariant.CAT_SOUND_VARIANT),
        PAINTING_VARIANT("painting/variant", StockAnimalVariant.PAINTING_VARIANT),
        PROVIDES_POTTERY_PATTERN("provides_pottery_pattern", StockAnimalVariant.PROVIDES_POTTERY_PATTERN),
        CUSTOM_MODEL_DATA("custom_model_data", true), TOOLTIP_STYLE("tooltip_style", true), NOTE_BLOCK_SOUND("note_block_sound", true),
        CUSTOM_DATA("custom_data", true), BUCKET_ENTITY_DATA("bucket_entity_data", true), BLOCK_STATE("block_state", true),
        POTION_DURATION_SCALE("potion_duration_scale", true), SUSPICIOUS_STEW_EFFECTS("suspicious_stew_effects", true),
        OMINOUS_BOTTLE_AMPLIFIER("ominous_bottle_amplifier", true),
        USE_EFFECTS("use_effects", true), MINIMUM_ATTACK_CHARGE("minimum_attack_charge", true),
        DAMAGE_TYPE("damage_type", true), BLOCK_TRANSFORMER("block_transformer", true), GLIDER("glider", true), INTANGIBLE_PROJECTILE("intangible_projectile", true),
        LODESTONE_TRACKER("lodestone_tracker", true), DEBUG_STICK_STATE("debug_stick_state", true),
        TOOLTIP_DISPLAY("tooltip_display", true), DISPENSE_BEHAVIOR("dispense_behavior", true),
        TRIM("trim", true), PROVIDES_TRIM_MATERIAL("provides_trim_material", true), INSTRUMENT("instrument", true),
        JUKEBOX_PLAYABLE("jukebox_playable", true), BANNER_PATTERNS("banner_patterns", true), PROVIDES_BANNER_PATTERNS("provides_banner_patterns", true), MAP_DECORATIONS("map_decorations", true),
        CHARGED_PROJECTILES("charged_projectiles", true), POT_DECORATIONS("pot_decorations", true),
        USE_REMAINDER("use_remainder", true), SULFUR_CUBE_CONTENT("sulfur_cube_content", true), RECIPES("recipes", true),
        CONTAINER_LOOT("container_loot", true),
        ATTRIBUTE_MODIFIERS("attribute_modifiers", true), ATTACK_ANIMATION("attack_animation", true),
        INTERACT_ANIMATION("interact_animation", true),
        SIGN_TEXT_FRONT("sign_text_front", true), SIGN_TEXT_BACK("sign_text_back", true),
        CONSUMABLE("consumable", true), DEATH_PROTECTION("death_protection", true),
        USE_COOLDOWN("use_cooldown", true), DAMAGE_RESISTANT("damage_resistant", true), WEAPON("weapon", true),
        ATTACK_RANGE("attack_range", true), ENCHANTABLE("enchantable", true), REPAIRABLE("repairable", true),
        PIERCING_WEAPON("piercing_weapon", true), VILLAGER_FOOD("villager_food", true),
        TOOL("tool", true), EQUIPPABLE("equippable", true), MOB_VISIBILITY("mob_visibility", true),
        BLOCKS_ATTACKS("blocks_attacks", true), KINETIC_WEAPON("kinetic_weapon", true),
        ENTITY_DATA("entity_data", true), BLOCK_ENTITY_DATA("block_entity_data", true), COMPOSTABLE("compostable", true),
        COOKING_FUEL("cooking_fuel", true), BREWING_FUEL("brewing_fuel", true),
        CAN_BREAK("can_break", true), CAN_PLACE_ON("can_place_on", true);

        private final String key;
        private final boolean extendedOnly;
        private final StockAnimalVariant variant;
        Component(String key, boolean extendedOnly) { this(key, extendedOnly, null); }
        Component(String key, StockAnimalVariant variant) { this(key, true, variant); }
        Component(String key, boolean extendedOnly, StockAnimalVariant variant) {
            this.key = "minecraft:" + key; this.extendedOnly = extendedOnly; this.variant = variant;
        }
        public StockAnimalVariant variant() { return variant; }
        public String key() { return key; }
        public boolean enchantments() { return this == ENCHANTMENTS || this == STORED_ENCHANTMENTS; }
        private boolean structured() { return this == LOCK || enchantments() || this == BUNDLE_CONTENTS || this == CONTAINER || this == PROFILE || this == CUSTOM_NAME || this == LORE || this == FOOD || this == POTION_CONTENTS || this == BEES || this == WRITABLE_BOOK || this == WRITTEN_BOOK || presentation() || this == MAP_ID || wireOnly() || this == FIREWORK_EXPLOSION || this == FIREWORKS || variant != null || modelData() || inertMetadata() || brewData() || tuning() || utility() || ornament() || stockContents() || attributeData() || signText() || effectsData() || useData() || equipmentData() || combatData() || worldData() || blockFilter(); }
        public boolean wireOnly() { return this == MAP_POST_PROCESSING || this == ADDITIONAL_TRADE_COST || this == CREATIVE_SLOT_LOCK; }
        public boolean brewData() {
            return this == POTION_DURATION_SCALE || this == SUSPICIOUS_STEW_EFFECTS || this == OMINOUS_BOTTLE_AMPLIFIER;
        }
        public boolean tuning() {
            return this == USE_EFFECTS || this == MINIMUM_ATTACK_CHARGE || this == DAMAGE_TYPE
                    || this == BLOCK_TRANSFORMER || this == GLIDER || this == INTANGIBLE_PROJECTILE;
        }
        public boolean utility() {
            return this == LODESTONE_TRACKER || this == DEBUG_STICK_STATE || this == TOOLTIP_DISPLAY || this == DISPENSE_BEHAVIOR;
        }
        public boolean ornament() {
            return this == TRIM || this == PROVIDES_TRIM_MATERIAL || this == INSTRUMENT
                    || this == JUKEBOX_PLAYABLE || this == BANNER_PATTERNS || this == PROVIDES_BANNER_PATTERNS || this == MAP_DECORATIONS;
        }
        public boolean stockContents() {
            return this == CHARGED_PROJECTILES || this == POT_DECORATIONS || this == USE_REMAINDER
                    || this == SULFUR_CUBE_CONTENT || this == RECIPES || this == CONTAINER_LOOT;
        }
        public boolean attributeData() {
            return this == ATTRIBUTE_MODIFIERS || this == ATTACK_ANIMATION || this == INTERACT_ANIMATION;
        }
        public boolean signText() { return this == SIGN_TEXT_FRONT || this == SIGN_TEXT_BACK; }
        public boolean effectsData() { return this == CONSUMABLE || this == DEATH_PROTECTION; }
        public boolean useData() {
            return this == USE_COOLDOWN || this == DAMAGE_RESISTANT || this == WEAPON || this == ATTACK_RANGE
                    || this == ENCHANTABLE || this == REPAIRABLE || this == PIERCING_WEAPON || this == VILLAGER_FOOD;
        }
        public boolean equipmentData() { return this == TOOL || this == EQUIPPABLE || this == MOB_VISIBILITY; }
        public boolean combatData() { return this == BLOCKS_ATTACKS || this == KINETIC_WEAPON; }
        public boolean worldData() {
            return this == ENTITY_DATA || this == BLOCK_ENTITY_DATA || this == COMPOSTABLE || this == COOKING_FUEL || this == BREWING_FUEL;
        }
        public boolean blockFilter() { return this == CAN_BREAK || this == CAN_PLACE_ON; }
        public boolean savedCosmetic() { return this == CUSTOM_MODEL_DATA || this == TOOLTIP_STYLE || this == BANNER_PATTERNS; }
        private boolean modelData() { return this == CUSTOM_MODEL_DATA || this == TOOLTIP_STYLE || this == NOTE_BLOCK_SOUND; }
        public boolean inertMetadata() { return this == CUSTOM_DATA || this == BUCKET_ENTITY_DATA || this == BLOCK_STATE; }
        private boolean presentation() { return this == ITEM_NAME || this == ITEM_MODEL || this == RARITY || this == BREAK_SOUND
                    || this == DYE || this == DYED_COLOR || this == BASE_COLOR; }
    }

    private enum View { BASIC, SCALAR_LIMITS, STOCK_ENCHANTMENT, STOCK_BUNDLE, STOCK_CONTAINER, STOCK_DISPLAY, STOCK_LITERAL, STOCK_FOOD, STOCK_POTION, STOCK_LABEL, STOCK_HIVE, STOCK_BOOK, STOCK_PRESENTATION, STOCK_MAP, STOCK_VARIANTS, STOCK_MODELS }

    private static final class StockTree {
        private int nodes;
        void take(int depth) throws ProtocolException {
            if (depth > BUNDLE_DEPTH || ++nodes > STOCK_TREE_NODES) throw new ProtocolException("stock bundle tree outside bounds");
        }
    }

    public sealed interface Value permits StockItemLock, NumberValue, FlagValue, UnitValue, EnchantmentValue, StockItemEnchantments.Levels, BundleValue, ContainerValue, DisplayProfile, ItemLiteral, ItemLore, StockItemLabel, StockItemLabel.Lore, FoodValue, PotionValue, HiveOccupants, WritableBook, WrittenBook, ItemName, ItemModel, ItemRarity, BreakSound, DyeColor, DyedColor, FireworkExplosion, Fireworks, StockAnimalVariant.Choice, StockModelData, PresentationId, StockItemMetadata, StockItemMetadata.Properties, StewEffects, DurationScale, StockItemTuning.DamageType, StockItemTuning.Transformer, StockItemTuning.Charge, StockItemTuning.UseEffects, StockItemTransient, StockDispenseName, StockItemUtility.Lodestone, StockItemUtility.Tooltip, StockItemUtility.DebugProperties, StockItemOrnaments.Entry, StockItemOrnaments.Trim, StockItemOrnaments.Banner, StockItemOrnaments.BannerOptions, StockItemOrnaments.MapMarks, StockItemContents.Template, StockItemContents.Projectiles, StockItemContents.Pot, StockItemContents.Recipes, StockItemContents.Loot, StockItemAttributes.Modifiers, StockItemAttributes.Animation, StockItemSign, StockBookCodec.StyledBook, StockItemEffectsData.Consumable, StockItemEffectsData.Protection, StockItemUseData.Descriptor, StockItemEquipmentData.Tool, StockItemEquipmentData.Equippable, StockItemEquipmentData.Visibility, StockItemCombatData.Shield, StockItemCombatData.Kinetic, StockItemWorldData.Typed, StockItemWorldData.Hive, StockItemWorldData.Fuel, StockItemBlockFilter {}
    public enum FireworkShape { SMALL_BALL, LARGE_BALL, STAR, CREEPER, BURST;
        public String saved() { return name().toLowerCase(Locale.ROOT); }
        public static FireworkShape named(String name) {
            for (var shape : values()) if (shape.saved().equals(name)) return shape;
            throw new IllegalArgumentException("unknown firework shape");
        }
    }
    public record FireworkExplosion(FireworkShape shape, List<Integer> colors, List<Integer> fadeColors,
                                    boolean trail, boolean twinkle) implements Value {
        public FireworkExplosion {
            Objects.requireNonNull(shape);
            colors = List.copyOf(colors); fadeColors = List.copyOf(fadeColors);
            if (colors.size() > 256 || fadeColors.size() > 256) throw new IllegalArgumentException("too many firework colors");
        }
    }
    public record Fireworks(int flight, List<FireworkExplosion> explosions) implements Value {
        public static final Fireworks STOCK_ROCKET = new Fireworks(1, List.of());
        public Fireworks {
            explosions = List.copyOf(explosions);
            if (flight < 0 || flight > 255 || explosions.size() > 256) throw new IllegalArgumentException("fireworks outside bounds");
        }
    }
    /** Compact representation for empty or single-entry stock enchantment maps. */
    public record EnchantmentValue(int index, int level) implements Value {
        public static final EnchantmentValue EMPTY = new EnchantmentValue(-1, 0);
        public boolean empty() { return equals(EMPTY); }
    }

    /** Keep the original scalar representation for empty and single-entry maps. */
    public static Value enchantments(StockItemEnchantments.Levels levels) {
        if (levels.entries().isEmpty()) return EnchantmentValue.EMPTY;
        if (levels.entries().size() == 1) {
            var entry = levels.entries().entrySet().iterator().next();
            return new EnchantmentValue(entry.getKey(), entry.getValue());
        }
        return levels;
    }
    public record BundleValue(List<Stack> contents) implements Value {
        public static final BundleValue EMPTY = new BundleValue(List.of());
        public BundleValue {
            contents = List.copyOf(contents);
            if (contents.size() > BUNDLE_ENTRIES) throw new IllegalArgumentException("stock bundle entry count outside bounds");
        }
    }
    /** Width preserves trailing unoccupied wire slots; NBT includes only occupied slots. */
    public record ContainerValue(int width, Map<Integer, Stack> occupied) implements Value {
        public static final ContainerValue EMPTY = new ContainerValue(0, Map.of());
        public ContainerValue {
            if (width < 0 || width > CONTAINER_WIDTH || occupied.size() > STOCK_TREE_NODES) {
                throw new IllegalArgumentException("stock container dimensions outside bounds");
            }
            var sorted = new java.util.TreeMap<Integer, Stack>();
            for (var item : occupied.entrySet()) {
                int id = item.getKey();
                if (id < 0 || id >= width) throw new IllegalArgumentException("occupied stock slot outside container width");
                sorted.put(id, Objects.requireNonNull(item.getValue(), "empty slots are not entries"));
            }
            occupied = java.util.Collections.unmodifiableMap(sorted);
        }
    }
    /** Detached display metadata, not an account reference or authentication credential. */
    public record ProfileProperty(String name, String value, String signature) {}
    public record DisplayProfile(String name, UUID id, boolean fullWireForm,
            List<ProfileProperty> properties, String texture, String cape, String elytra, String model) implements Value {
        public DisplayProfile { properties = List.copyOf(properties); }
        public DisplayProfile(String name, UUID id, boolean fullWireForm) {
            this(name,id,fullWireForm,List.of(),null,null,null,null);
        }
        public NbtCodec.CompoundTag saved() {
            var fields = new java.util.HashMap<String,NbtCodec.Tag>();
            if (name != null) fields.put("name",new NbtCodec.StringTag(name));
            if (id != null) fields.put("id",new NbtCodec.IntArrayTag(new int[]{
                    (int)(id.getMostSignificantBits() >> 32),(int)id.getMostSignificantBits(),
                    (int)(id.getLeastSignificantBits() >> 32),(int)id.getLeastSignificantBits()}));
            if (!properties.isEmpty()) {
                var rows = new ArrayList<NbtCodec.Tag>();
                for (var p : properties) {
                    var row = new java.util.HashMap<String,NbtCodec.Tag>();
                    row.put("name",new NbtCodec.StringTag(p.name()));
                    row.put("value",new NbtCodec.StringTag(p.value()));
                    if (p.signature()!=null) row.put("signature",new NbtCodec.StringTag(p.signature()));
                    rows.add(new NbtCodec.CompoundTag(row));
                }
                fields.put("properties",new NbtCodec.ListTag(10,rows));
            }
            if (texture!=null) fields.put("texture",new NbtCodec.StringTag(texture));
            if (cape!=null) fields.put("cape",new NbtCodec.StringTag(cape));
            if (elytra!=null) fields.put("elytra",new NbtCodec.StringTag(elytra));
            if (model!=null) fields.put("model",new NbtCodec.StringTag(model));
            return new NbtCodec.CompoundTag(fields);
        }
    }
    public record ItemLiteral(String text, List<String> siblings) implements Value {
        public ItemLiteral(String text) { this(text, List.of()); }
        public ItemLiteral { Objects.requireNonNull(text); siblings = List.copyOf(siblings); }
        public NbtCodec.Tag saved() {
            if (siblings.isEmpty()) return new NbtCodec.StringTag(text);
            var fields = new LinkedHashMap<String,NbtCodec.Tag>();
            fields.put("extra", new NbtCodec.ListTag(8, siblings.stream().map(s -> (NbtCodec.Tag)new NbtCodec.StringTag(s)).toList()));
            fields.put("text", new NbtCodec.StringTag(text));
            return new NbtCodec.CompoundTag(fields);
        }
    }
    public record ItemLore(List<String> lines) implements Value {
        public static final ItemLore EMPTY = new ItemLore(List.of());
        public ItemLore { lines = List.copyOf(lines); }
    }
    public record PotionEffect(Kind kind, Details current) {
        public PotionEffect {
            Objects.requireNonNull(kind);
            Objects.requireNonNull(current);
            if (current.amplifier() < 0 || current.amplifier() > 255)
                throw new IllegalArgumentException("effect amplifier outside stock potion bounds");
        }
    }
    public record PotionValue(String potion, Integer customColor, List<PotionEffect> effects, String customName) implements Value {
        public static final PotionValue EMPTY = new PotionValue(List.of());
        public PotionValue(List<PotionEffect> effects) { this(null, effects); }
        public PotionValue(String potion, List<PotionEffect> effects) { this(potion, null, effects, null); }
        public boolean hasPresentation() { return customColor != null || customName != null; }
        public PotionValue {
            if(potion!=null&&StockPotionContents.index(potion)<0)
                throw new IllegalArgumentException("unknown stock potion");
            if (customName != null && customName.length() > ITEM_LITERAL_UNITS)
                throw new IllegalArgumentException("stock potion name outside bounds");
            effects = List.copyOf(effects);
            if (effects.size() > POTION_EFFECTS) throw new IllegalArgumentException("too many stock potion effects");
        }
    }
    public record StewEffect(Kind kind, int duration) {
        public StewEffect { Objects.requireNonNull(kind); }
    }
    public record StewEffects(List<StewEffect> effects) implements Value {
        public static final StewEffects EMPTY = new StewEffects(List.of());
        public StewEffects {
            effects = List.copyOf(effects);
            if (effects.size() > POTION_EFFECTS) throw new IllegalArgumentException("too many stock stew effects");
        }
        public boolean pinnedRecipe() {
            if (effects.size() != 1) return false;
            var effect = effects.getFirst();
            int duration = switch (effect.kind()) {
                case FIRE_RESISTANCE -> 60;
                case SATURATION -> 7;
                case JUMP_BOOST, NIGHT_VISION -> 100;
                case NAUSEA, REGENERATION, WEAKNESS, WITHER -> 140;
                case BLINDNESS, POISON -> 220;
                default -> -1;
            };
            return duration > 0 && effect.duration() == duration;
        }
    }
    public record DurationScale(float factor) implements Value {
        public DurationScale {
            if (factor < 0 || !Float.isFinite(factor)) throw new IllegalArgumentException("stock potion duration factor outside bounds");
        }
    }
    public record BeeOccupant(int ticksInHive, int minTicksInHive) {}
    public record HiveOccupants(List<BeeOccupant> bees) implements Value {
        public static final HiveOccupants EMPTY = new HiveOccupants(List.of());
        public HiveOccupants {
            bees = List.copyOf(bees);
            if (bees.size() > HIVE_OCCUPANTS) throw new IllegalArgumentException("stock hive occupant count outside bounds");
        }
    }

    public record BookText(String raw, String filtered) {
        public BookText { Objects.requireNonNull(raw); }
    }
    public record WritableBook(List<BookText> pages) implements Value {
        public static final WritableBook EMPTY = new WritableBook(List.of());
        public WritableBook { pages = List.copyOf(pages); }
    }
    public record WrittenBook(BookText title, String author, int generation, List<BookText> pages, boolean resolved)
            implements Value {
        public WrittenBook {
            Objects.requireNonNull(title); Objects.requireNonNull(author); pages = List.copyOf(pages);
        }
    }

    public record ItemName(String text, boolean translated) implements Value {
        public ItemName { Objects.requireNonNull(text); }
        public NbtCodec.Tag saved() {
            var value = new NbtCodec.StringTag(text);
            return translated ? new NbtCodec.CompoundTag(Map.of("translate", value)) : value;
        }
    }
    public record PresentationId(String id) implements Value {
        public PresentationId { Objects.requireNonNull(id); }
        public static PresentationId parse(String text) {
            if (text == null || text.length() > MODEL_UNITS) return null;
            int split = text.indexOf(':');
            String ns = split <= 0 ? "minecraft" : text.substring(0, split);
            String path = text.substring(split + 1);
            if (ns.equals("..") || !ns.matches("[a-z0-9_.-]+") || !path.matches("[a-z0-9_./-]+")
                    || List.of(path.split("/",-1)).contains("..")) return null;
            return new PresentationId(ns + ":" + path);
        }
    }
    public record ItemModel(String id) implements Value { public ItemModel { Objects.requireNonNull(id); } }
    public enum ItemRarity implements Value {
        COMMON, UNCOMMON, RARE, EPIC;
        public String saved() { return name().toLowerCase(Locale.ROOT); }
        public static ItemRarity fromSaved(String name) {
            for (var rarity : values()) if (rarity.saved().equals(name)) return rarity;
            return null;
        }
        static ItemRarity fromWire(int id) throws ProtocolException {
            if (id < 0 || id >= values().length) throw new ProtocolException("unknown stock item rarity");
            return values()[id];
        }
    }
    public record BreakSound(int soundId) implements Value {}

    public enum DyeColor implements Value {
        WHITE, ORANGE, MAGENTA, LIGHT_BLUE, YELLOW, LIME, PINK, GRAY,
        LIGHT_GRAY, CYAN, PURPLE, BLUE, BROWN, GREEN, RED, BLACK;

        public String saved() { return name().toLowerCase(Locale.ROOT); }
        public static DyeColor fromSaved(String name) {
            for (var color : values()) if (color.saved().equals(name)) return color;
            return null;
        }
        static DyeColor fromWire(int id) throws ProtocolException {
            if (id < 0 || id >= values().length) throw new ProtocolException("unknown stock dye color");
            return values()[id];
        }
    }
    public record DyedColor(int rgb) implements Value {}

    public record FoodValue(int nutrition, float saturation, boolean canAlwaysEat) implements Value {}
    public record NumberValue(int value) implements Value {}
    public record FlagValue(boolean value) implements Value {}
    public enum UnitValue implements Value { INSTANCE }

    /** Null value removes the supported component rather than setting a default. */
    public record Change(Component component, Value value) {
        public Change { Objects.requireNonNull(component); }
    }

    public record Stack(int item, int count, List<Change> patch) {
        public Stack {
            if (item < 0 || count == 0) throw new IllegalArgumentException("bad scalar stack item/count");
            patch = List.copyOf(patch);
            if (patch.size() > DETACHED_PATCH_BUDGET) throw new IllegalArgumentException("scalar component patch exceeds bound");
        }
    }

    public record ItemFacts(String key, int maximumStack, int maximumDamage, Map<Component, Value> defaults) {
        public ItemFacts {
            Objects.requireNonNull(key);
            if (maximumStack < 1 || maximumStack > 99 || maximumDamage < 0) throw new IllegalArgumentException("bad item defaults");
            if (!(defaults instanceof StockItemDefaults)) defaults = Map.copyOf(defaults);
        }
    }

    private final ItemFacts[] items;
    private final Component[] componentsById;
    private final Map<Component, Integer> componentIds;
    private final int air, beeType;
    private final PresentationRegistry presentation;
    // CAL-1820: lend the actual immutable codec views of this registry, not
    // just its defaults. Every read/write still owns its own StockTree.
    private final List<PlayContainerPackets.StackCodec<Stack>> views;
    private final PlayContainerPackets.StackCodec<Stack> mapResult,cartographyResult,template;
    private final StackDecoder<Stack> creative;

    private ScalarItemStacks(ItemFacts[] items, Component[] componentsById, Map<Component, Integer> componentIds, int air, int beeType,
                             PresentationRegistry presentation) {
        this.items = items;
        this.componentsById = componentsById;
        this.componentIds = Map.copyOf(componentIds);
        this.air = air;
        this.beeType = beeType;
        this.presentation = presentation;
        var built=new ArrayList<PlayContainerPackets.StackCodec<Stack>>(View.values().length);
        for(var view:View.values())built.add(newSlotCodec(view));
        views=List.copyOf(built);
        mapResult=newMapResultCodec(false);
        cartographyResult=newMapResultCodec(true);
        template=newTemplateCodec();
        creative=r -> readStack(r, true, View.BASIC, new StockTree(), 0, false);
    }

    public static ScalarItemStacks builtin() {
        return Builtin.INSTANCE;
    }

    private static final class Builtin {
        static final ScalarItemStacks INSTANCE = load();
    }

    public int stockSoundCount() { return presentation.sounds().size(); }
    public int stockSoundId(String name) { return presentation.ids().getOrDefault(name, -1); }
    public int stockBreakSoundId(String name) { return stockSoundId(name); }
    public String stockBreakSoundName(int id) { return presentation.sounds().get(id); }

    public int itemCount() { return items.length; }
    public int componentCount() { return componentsById.length; }
    public int componentId(Component component) { return componentIds.get(component); }
    int stockItemId(String name) {
        for (int i = 0; i < items.length; i++) if (items[i].key().equals(name)) return i;
        return -1;
    }

    public ItemFacts item(int networkId) {
        if (networkId < 0 || networkId >= items.length) throw new IllegalArgumentException("unknown item ID");
        return items[networkId];
    }

    public Value effective(Stack stack, Component component) {
        for (int i = stack.patch().size() - 1; i >= 0; i--) {
            Change change = stack.patch().get(i);
            if (change.component() == component) return change.value();
        }
        return item(stack.item()).defaults().get(component);
    }

    /** Untrusted creative input uses a length for every added value. */
    public StackDecoder<Stack> creativeDecoder() { return creative; }

    /** Ordinary slot/cursor contents use the undelimited component patch format. */
    public PlayContainerPackets.StackCodec<Stack> slotCodec() { return slotCodec(View.BASIC); }

    /** Explicitly opt in to the extended clientbound subset. This is not creative ingress or authorization. */
    public PlayContainerPackets.StackCodec<Stack> extendedClientboundCodec() { return slotCodec(View.SCALAR_LIMITS); }

    /** Detached stock projection; preserves the original four- and seven-scalar codec allowlists. */
    public PlayContainerPackets.StackCodec<Stack> stockEnchantmentCodec() { return slotCodec(View.STOCK_ENCHANTMENT); }

    /** Detached bounded stock bundles. Never used by the live or creative packet paths. */
    public PlayContainerPackets.StackCodec<Stack> stockBundleCodec() { return slotCodec(View.STOCK_BUNDLE); }

    /** Detached sparse stock containers and prior item projections. */
    public PlayContainerPackets.StackCodec<Stack> stockContainerCodec() { return slotCodec(View.STOCK_CONTAINER); }

    /** Opt-in detached names/UUIDs only; profile properties and skin locations are not supported. */
    public PlayContainerPackets.StackCodec<Stack> stockDisplayCodec() { return slotCodec(View.STOCK_DISPLAY); }

    /** Detached plain text only, never bridges styles/commands/events or creative authority. */
    public PlayContainerPackets.StackCodec<Stack> stockLiteralCodec() { return slotCodec(View.STOCK_LITERAL); }

    /** Detached item projection with the stock food component. */
    public PlayContainerPackets.StackCodec<Stack> stockFoodCodec() { return slotCodec(View.STOCK_FOOD); }

    /** Detached stock custom potion effects; no new live or creative item authority. */
    public PlayContainerPackets.StackCodec<Stack> stockPotionCodec() { return slotCodec(View.STOCK_POTION); }

    /** Detached stock name siblings, without styles, translations or interactive events. */
    public PlayContainerPackets.StackCodec<Stack> stockLabelCodec() { return slotCodec(View.STOCK_LABEL); }

    /** Detached hive occupant metadata, including hives inside stock item templates. */
    public PlayContainerPackets.StackCodec<Stack> stockHiveCodec() { return slotCodec(View.STOCK_HIVE); }

    /** Detached stock book text; not editing, signing, live inventory or creative authority. */
    public PlayContainerPackets.StackCodec<Stack> stockBookCodec() { return slotCodec(View.STOCK_BOOK); }

    /** Detached stock presentation fields; does not load models or play sounds. */
    public PlayContainerPackets.StackCodec<Stack> stockPresentationCodec() { return slotCodec(View.STOCK_PRESENTATION); }

    /** Clientbound stock maps and the cosmetic saved-slot presentation projection. */
    public PlayContainerPackets.StackCodec<Stack> stockMapCodec() { return slotCodec(View.STOCK_MAP); }

    /**
     * The current stock map-extending result is a server-only preview.
     * Validate every persistent field through the unchanged live slot codec.
     * The transient SCALE is permitted only here, for a one-map result.
     */
    public Stack ordinaryMapResult(Stack preview)throws ProtocolException{
        return ordinaryMapResult(preview,false);
    }
    /** Server-authored cartography slot two may carry SCALE or LOCK, never an ingress value. */
    public Stack ordinaryCartographyResult(Stack preview)throws ProtocolException{
        return ordinaryMapResult(preview,true);
    }
    private Stack ordinaryMapResult(Stack preview,boolean cartography)throws ProtocolException{
        if(preview==null||preview.count()!=1||!knownItem(preview.item()).key().equals("minecraft:filled_map"))
            throw new ProtocolException("invalid map-extending preview");
        var ordinary=new ArrayList<Change>();
        boolean scale=false,id=false;
        for(var part:preview.patch()){
            if(part.component()==Component.MAP_POST_PROCESSING){
                if(scale||part.value()!=StockItemTransient.MapStep.SCALE&&
                        !(cartography&&part.value()==StockItemTransient.MapStep.LOCK))
                    throw new ProtocolException("invalid transient map result");
                scale=true;
            }else {
                if(part.component()==Component.MAP_ID){if(id||!(part.value() instanceof NumberValue n)||n.value()<0)
                    throw new ProtocolException("invalid result map ID");id=true;}
                ordinary.add(part);
            }
        }
        if(!scale||!id||preview.patch().size()>PATCH_BUDGET)
            throw new ProtocolException("missing map-extending result fields");
        return normalize(new Stack(preview.item(),preview.count(),ordinary),View.STOCK_MAP);
    }

    /** Outbound result-slot codec only. Its read path remains ordinary stock. */
    public PlayContainerPackets.StackCodec<Stack> stockMapResultCodec(){
        return mapResult;
    }
    public PlayContainerPackets.StackCodec<Stack> stockCartographyResultCodec(){
        return cartographyResult;
    }
    private PlayContainerPackets.StackCodec<Stack> newMapResultCodec(boolean cartography){
        return new PlayContainerPackets.StackCodec<>(){
            @Override public Stack read(PacketReader r)throws ProtocolException{return stockMapCodec().read(r);}
            @Override public void write(PacketWriter w,Stack value)throws ProtocolException{
                if(value==null||value.patch().stream().noneMatch(c->c.component()==Component.MAP_POST_PROCESSING)){
                    stockMapCodec().write(w,value);return;
                }
                var normal=ordinaryMapResult(value,cartography);
                var patch=new ArrayList<>(normal.patch());
                patch.add(new Change(Component.MAP_POST_PROCESSING,effective(value,Component.MAP_POST_PROCESSING)));
                var budget=new StockTree();budget.take(0);
                writeNormalizedStack(w,new Stack(normal.item(),normal.count(),patch),false,View.STOCK_MAP,budget,0,false);
            }
        };
    }

    /** ItemStackTemplate uses item before count and cannot represent an empty stack. */
    public PlayContainerPackets.StackCodec<Stack> stockTemplateCodec() { return template; }
    private PlayContainerPackets.StackCodec<Stack> newTemplateCodec() {
        return new PlayContainerPackets.StackCodec<>() {
            @Override public Stack read(PacketReader reader) throws ProtocolException {
                try {
                    return readStack(reader, false, View.STOCK_MAP, new StockTree(), 0, true);
                } catch (UnsupportedStack e) {
                    throw new ProtocolException(e.getMessage());
                }
            }
            @Override public void write(PacketWriter writer, Stack value) throws ProtocolException {
                writeStack(writer, value, false, View.STOCK_MAP, new StockTree(), 0, true);
            }
        };
    }

    public PlayContainerPackets.StackCodec<Stack> stockVariantCodec() { return slotCodec(View.STOCK_VARIANTS); }

    public PlayContainerPackets.StackCodec<Stack> stockModelCodec() { return slotCodec(View.STOCK_MODELS); }

    private PlayContainerPackets.StackCodec<Stack> slotCodec(View view) { return views.get(view.ordinal()); }
    private PlayContainerPackets.StackCodec<Stack> newSlotCodec(View view) {
        return new PlayContainerPackets.StackCodec<>() {
            @Override public Stack read(PacketReader reader) throws ProtocolException {
                try {
                    return readStack(reader, false, view, new StockTree(), 0, false);
                } catch (UnsupportedStack e) {
                    throw new ProtocolException(e.getMessage());
                }
            }
            @Override public void write(PacketWriter writer, Stack value) throws ProtocolException {
                writeStack(writer, value, false, view, new StockTree(), 0, false);
            }
        };
    }

    public byte[] writeCreative(short slot, Stack stack) throws ProtocolException {
        var w = new PacketWriter().varInt(PlayCreativeSlotPackets.CREATIVE_SLOT).i16(slot);
        writeStack(w, stack, true, View.BASIC, new StockTree(), 0, false);
        return PlayPacketSupport.finish(w);
    }

    /** Apply the actual vanilla item defaults; update values preserve first-seen component order. */
    public Stack normalize(Stack stack) throws ProtocolException { return normalize(stack, View.BASIC); }

    private Stack normalize(Stack stack, View view) throws ProtocolException {
        return normalize(stack, view, false);
    }

    private Stack normalize(Stack stack, View view, boolean preservePatch) throws ProtocolException {
        if (stack == null) return null;
        if(view!=View.STOCK_MODELS && (stack.count()<1 || stack.count()>99))
            throw new ProtocolException("scalar item count exceeds stock codec range");
        ItemFacts defaults = knownItem(stack.item());
        if (stack.patch().size() > patchBudget(view)) throw new ProtocolException("scalar component patch exceeds bound");
        var changes = new LinkedHashMap<Component, Value>();
        for (Change c : stack.patch()) {
            if (!allowed(c.component(), view)) throw new ProtocolException("component outside the selected item projection");
            if(view==View.STOCK_MAP&&c.component()==Component.TRIM&&
                    (!liveStockTrim(defaults.key(),stack.count(),c.value())||changes.containsKey(Component.TRIM)))
                throw new ProtocolException("live trim must have two named stock holders on one stock armor item");
            if(view==View.STOCK_MAP&&c.component()==Component.INSTRUMENT&&
                    (!liveStockHorn(defaults.key(),stack.count(),c.value())||changes.containsKey(Component.INSTRUMENT)))
                throw new ProtocolException("live instrument must be a named stock holder on one goat horn");
            if (view == View.STOCK_MAP && c.component() == Component.POT_DECORATIONS) {
                if (!defaults.key().equals("minecraft:decorated_pot") || !(c.value() instanceof StockItemContents.Pot pot))
                    throw new ProtocolException("only plain stock sherds belong to a live decorated pot");
                for (int i = 0; i < 4; i++) {
                    var side = pot.side(i);
                    if (side == null || side.count() != 1 || !side.patch().isEmpty()
                            || !StockItemContents.Pot.stockSherd(knownItem(side.item()).key()))
                        throw new ProtocolException("only plain stock sherds belong to a live decorated pot");
                }
            }
            if(view==View.STOCK_MAP&&c.component()==Component.MAP_DECORATIONS&&!liveExplorerTarget(defaults.key(),c.value()))
                throw new ProtocolException("live map decoration must be a stock exploration target");
            if(view==View.STOCK_MAP&&c.component()==Component.NOTE_BLOCK_SOUND&&!liveHeadSound(defaults.key(),c.value()))
                throw new ProtocolException("live note block sound must belong to a player head");
            if(view==View.STOCK_MAP&&c.component()==Component.BEES&&!liveStoredBees(defaults.key(),c.value()))
                throw new ProtocolException("live bees must belong to a stock hive");
            if(view==View.STOCK_MAP&&c.component()==Component.CONTAINER_LOOT&&!liveShulkerLoot(defaults.key(),c.value()))
                throw new ProtocolException("live container loot table must belong to a stock shulker");
            if(view==View.STOCK_MAP&&c.component()==Component.TOOLTIP_DISPLAY&&!liveBannerTooltip(defaults.key(),c.value()))
                throw new ProtocolException("live tooltip must belong to a stock banner");
            if (view == View.STOCK_MAP && c.component() == Component.BLOCK_STATE && !liveBlockState(defaults.key(),c.value()))
                throw new ProtocolException("live block state must be a pinned statue or hive property");
            if(view==View.STOCK_MAP&&c.component()==Component.USE_COOLDOWN&&!liveDirectCooldown(defaults.key(),c.value()))
                throw new ProtocolException("live cooldown must belong to an admitted direct stock use");
            if (view == View.STOCK_MAP && c.component() == Component.SUSPICIOUS_STEW_EFFECTS
                    && (!liveStew(defaults, stack.count()) || !(c.value() instanceof StewEffects stew) || !stew.pinnedRecipe()))
                throw new ProtocolException("live stew must have one pinned stock recipe effect");
            if (preservePatch && c.component().wireOnly()) throw new ProtocolException("wire-only component in detached template");
            if (view != View.STOCK_MODELS && (c.value() instanceof StockItemLabel && view != View.STOCK_MAP || c.value() instanceof StockItemLabel.Lore
                    || c.value() instanceof StockBookCodec.StyledBook || c.value() instanceof StockItemWorldData.Hive && view != View.STOCK_MAP))
                throw new ProtocolException("styled item labels only belong to the detached projection");
            if (!composedLabels(view) && c.value() instanceof ItemLiteral label && !label.siblings().isEmpty())
                throw new ProtocolException("item name siblings outside the selected item projection");
            if (view != View.STOCK_MODELS && c.value() instanceof PotionValue potion && potion.hasPresentation())
                throw new ProtocolException("custom potion appearance only belongs to the detached projection");
            if (view != View.BASIC && !(view==View.STOCK_MODELS && c.value() instanceof NumberValue))
                checkValue(c.component(), c.value());
            changes.put(c.component(), c.value());
        }
        return normalize(stack.item(), stack.count(), defaults, changes, preservePatch,view==View.STOCK_MODELS);
    }

    /**
     * The scalar branches of Calcite's strict stack check, with the native order and error text.
     * Does not inspect nested/container components, confer item creation rights, or alter wire acceptance.
     * Returns null when none of these checks fails.
     */
    public String scalarLimitError(Stack input) throws ProtocolException {
        Stack stack = normalize(input, View.STOCK_ENCHANTMENT);
        if (stack == null) return null;
        int maximumStack = effective(stack, Component.MAX_STACK_SIZE) instanceof NumberValue n ? n.value() : 1;
        Value maxDamage = effective(stack, Component.MAX_DAMAGE);
        if (maxDamage != null && maximumStack > 1) return "Item cannot be both damageable and stackable";
        if (stack.count() > maximumStack) {
            return "Item stack with stack size of " + stack.count() + " was larger than maximum: " + maximumStack;
        }
        if (maxDamage instanceof NumberValue max && effective(stack, Component.UNBREAKABLE) == null
                && effective(stack, Component.DAMAGE) instanceof NumberValue damage) {
            int clamped = Math.min(damage.value(), max.value()); // damage is already nonnegative
            if (clamped == max.value()) {
                return "Item stack damage " + clamped + " was equal to or greater than maximum: " + max.value();
            }
        }
        return null;
    }

    private Stack readStack(PacketReader r, boolean delimited, View view, StockTree budget, int depth, boolean template)
            throws ProtocolException, UnsupportedStack {
        budget.take(depth);
        boolean detached = view == View.STOCK_MODELS;
        int count, item;
        if (template) {
            item = readStackInt(r, detached);
            if (detached) checkDetachedItemId(item);
            count = readStackInt(r, detached);
            if (!detached && (item == air || count <= 0))
                throw new ProtocolException("empty stock item template");
        } else {
            count = readStackInt(r, detached);
            if (count <= 0) return null;
            item = readStackInt(r, detached);
            if (detached) checkDetachedItemId(item);
        }
        ItemFacts defaults = knownItem(item);
        int patchBound = patchBudget(view);
        int adding, removing;
        if (detached) {
            adding = StockItemWireDiagnostic.varInt(r);
            removing = StockItemWireDiagnostic.varInt(r);
            // The native stream reports a negative signed sum before reading any entries.
            int total = adding + removing;
            if (total < 0) throw StockItemWireDiagnostic.failure("java.lang.NegativeArraySizeException: " + total);
            // The native patch codec uses signed loop counts after checking the wrapped sum.
            // Each entry consumes at least one byte, so the packet bounds the work here.
            adding=Math.max(0,adding);
            removing=Math.max(0,removing);
        } else {
            adding = r.count(patchBound);
            removing = r.count(patchBound);
            if (adding + removing > patchBound) throw new ProtocolException("scalar component patch exceeds bound");
        }
        var changes = new LinkedHashMap<Component, Value>();
        for (int n = 0; n < adding; n++) {
            Component type = knownComponent(readStackInt(r, detached), view);
            if (template && type.wireOnly()) throw new ProtocolException("wire-only component in detached template");
            if (view == View.STOCK_MAP && type == Component.POT_DECORATIONS
                    && (!defaults.key().equals("minecraft:decorated_pot") || changes.containsKey(type)))
                throw new ProtocolException("invalid live decorated pot patch");
            if (view == View.STOCK_MAP && type == Component.SUSPICIOUS_STEW_EFFECTS
                    && (!liveStew(defaults, count) || changes.containsKey(type)))
                throw new ProtocolException("invalid live stew result patch");
            Value value;
            if (delimited) {
                int maximum = switch (type) {
                    case DAMAGE, REPAIR_COST, MAX_STACK_SIZE, MAX_DAMAGE -> 5;
                    case UNBREAKABLE, WAXED -> 0;
                    case GLINT_OVERRIDE -> 1;
                    default -> throw new ProtocolException("structured projection not allowed in creative frames");
                };
                var field = new PacketReader(r.bytes(r.count(maximum)));
                value = readValue(field, type, view, budget, depth);
                field.finish(); // the declared scalar value must be fully consumed
            } else value = readValue(r, type, view, budget, depth);
            if(view==View.STOCK_MAP&&type==Component.TRIM&&(!liveStockTrim(defaults.key(),count,value)||changes.containsKey(type)))
                throw new ProtocolException("invalid live stock armor trim");
            if(view==View.STOCK_MAP&&type==Component.INSTRUMENT&&(!liveStockHorn(defaults.key(),count,value)||changes.containsKey(type)))
                throw new ProtocolException("invalid live stock goat horn");
            if(view==View.STOCK_MAP&&type==Component.USE_COOLDOWN&&(!liveDirectCooldown(defaults.key(),value)||changes.containsKey(type)))
                throw new ProtocolException("invalid live direct cooldown patch");
            if(view==View.STOCK_MAP&&type==Component.MAP_DECORATIONS&&(!liveExplorerTarget(defaults.key(),value)||changes.containsKey(type)))
                throw new ProtocolException("live map decoration must be a stock exploration target");
            if(view==View.STOCK_MAP&&type==Component.NOTE_BLOCK_SOUND&&(!liveHeadSound(defaults.key(),value)||changes.containsKey(type)))
                throw new ProtocolException("live note block sound must belong to a player head");
            if(view==View.STOCK_MAP&&type==Component.BEES&&(!liveStoredBees(defaults.key(),value)||changes.containsKey(type)))
                throw new ProtocolException("live bees must belong to a stock hive");
            if(view==View.STOCK_MAP&&type==Component.CONTAINER_LOOT&&(!liveShulkerLoot(defaults.key(),value)||changes.containsKey(type)))
                throw new ProtocolException("live container loot table must belong to a stock shulker");
            if(view==View.STOCK_MAP&&type==Component.TOOLTIP_DISPLAY&&(!liveBannerTooltip(defaults.key(),value)||changes.containsKey(type)))
                throw new ProtocolException("live tooltip must belong to a stock banner");
            if(view==View.STOCK_MAP&&type==Component.BLOCK_STATE&&(!liveBlockState(defaults.key(),value)||changes.containsKey(type)))
                throw new ProtocolException("live block state must be a pinned statue or hive property");
            if (view != View.BASIC && !(detached && value instanceof NumberValue)) checkValue(type, value);
            changes.put(type, value);
        }
        for (int n = 0; n < removing; n++) {
            Component type = knownComponent(readStackInt(r, detached), view);
            if (template && type.wireOnly()) throw new ProtocolException("wire-only component in detached template");
            if(view==View.STOCK_MAP&&type==Component.TRIM)
                throw new ProtocolException("cannot remove live stock trim component");
            if(view==View.STOCK_MAP&&type==Component.INSTRUMENT)
                throw new ProtocolException("cannot remove live stock instrument component");
            if(view==View.STOCK_MAP&&type==Component.USE_COOLDOWN)
                throw new ProtocolException("cannot remove live direct cooldown component");
            if(view==View.STOCK_MAP&&(type==Component.BLOCK_STATE||type==Component.BEES||type==Component.NOTE_BLOCK_SOUND))
                throw new ProtocolException("cannot remove this live stock world component");
            if(view==View.STOCK_MAP&&type==Component.MAP_DECORATIONS)
                throw new ProtocolException("cannot remove live exploration target component");
            if(view==View.STOCK_MAP&&type==Component.TOOLTIP_DISPLAY)
                throw new ProtocolException("cannot remove live banner tooltip");
            if(view==View.STOCK_MAP&&type==Component.CONTAINER_LOOT)
                throw new ProtocolException("cannot remove live shulker loot table");
            if (view == View.STOCK_MAP && type == Component.POT_DECORATIONS)
                throw new ProtocolException("cannot remove live decorated pot sherds");
            if (view == View.STOCK_MAP && type == Component.SUSPICIOUS_STEW_EFFECTS)
                throw new ProtocolException("cannot remove live stew recipe effect");
            changes.put(type, null);
        }
        if (detached && template && (item == air || count == 0))
            throw StockItemWireDiagnostic.failure("java.lang.IllegalStateException: Item must be non-empty");
        return normalize(item, count, defaults, changes, template && detached,detached);
    }

    private static int readStackInt(PacketReader reader, boolean detached) throws ProtocolException {
        return detached ? StockItemWireDiagnostic.varInt(reader) : reader.varInt();
    }

    private void checkDetachedItemId(int item) throws ProtocolException {
        if (item < 0 || item >= items.length) throw StockItemWireDiagnostic.unknownId(item);
    }

    Component detachedComponent(int id) throws ProtocolException {
        try {return knownComponent(id,View.STOCK_MODELS);}
        catch(UnsupportedStack outside){throw new ProtocolException(outside.getMessage());}
    }
    Value readDetachedComponent(PacketReader reader,Component component) throws ProtocolException {
        try {return readValue(reader,component,View.STOCK_MODELS,new StockTree(),0);}
        catch(UnsupportedStack outside){throw new ProtocolException(outside.getMessage());}
    }
    void writeDetachedComponent(PacketWriter writer,Component component,Value value) throws ProtocolException {
        if(component==Component.INTANGIBLE_PROJECTILE)writer.u8(10).u8(0);
        else writeValue(writer,value,View.STOCK_MODELS,new StockTree(),0);
    }

    private Value readValue(PacketReader r, Component key, View view, StockTree budget, int depth)
            throws ProtocolException, UnsupportedStack {
        return switch (key) {
            case DAMAGE, REPAIR_COST, MAX_STACK_SIZE, MAX_DAMAGE, MAP_ID, OMINOUS_BOTTLE_AMPLIFIER -> new NumberValue(r.varInt());
            case UNBREAKABLE, WAXED, GLIDER, CREATIVE_SLOT_LOCK -> UnitValue.INSTANCE;
            case INTANGIBLE_PROJECTILE -> {
                try {
                    if (!(NbtCodec.readNetwork(r, EMPTY_BEE_DATA) instanceof NbtCodec.CompoundTag tag)
                            || !tag.children().isEmpty()) throw new ProtocolException("nonempty stock intangible marker");
                } catch (IOException outsideStock) {
                    throw new ProtocolException("stock intangible marker requires an empty compound");
                }
                yield UnitValue.INSTANCE;
            }
            case USE_EFFECTS -> StockItemTuning.UseEffects.read(r);
            case MINIMUM_ATTACK_CHARGE -> StockItemTuning.Charge.read(r);
            case DAMAGE_TYPE -> StockItemTuning.DamageType.read(r);
            case BLOCK_TRANSFORMER -> StockItemTuning.Transformer.read(r);
            case LODESTONE_TRACKER -> StockItemUtility.Lodestone.read(r);
            case DEBUG_STICK_STATE -> StockItemUtility.DebugProperties.read(r);
            case TOOLTIP_DISPLAY -> StockItemUtility.Tooltip.read(r);
            case DISPENSE_BEHAVIOR -> StockDispenseName.read(r);
            case TRIM -> new StockItemOrnaments.Trim(ornament(r, StockItemOrnaments.Registry.MATERIAL),
                    ornament(r, StockItemOrnaments.Registry.PATTERN));
            case PROVIDES_TRIM_MATERIAL -> ornament(r, StockItemOrnaments.Registry.MATERIAL);
            case INSTRUMENT -> ornament(r, StockItemOrnaments.Registry.INSTRUMENT);
            case JUKEBOX_PLAYABLE -> ornament(r, StockItemOrnaments.Registry.SONG);
            case BANNER_PATTERNS -> {
                int count = r.count(StockItemOrnaments.LIMIT);
                var layers = new ArrayList<StockItemOrnaments.Layer>(count);
                for (int i = 0; i < count; i++) {
                    var pattern = ornament(r, StockItemOrnaments.Registry.BANNER);
                    if (view != View.STOCK_MODELS && !(pattern instanceof StockItemOrnaments.Named))
                        throw new ProtocolException("live inventory only carries named stock banner patterns");
                    layers.add(new StockItemOrnaments.Layer(pattern,DyeColor.fromWire(r.varInt())));
                }
                yield new StockItemOrnaments.Banner(layers);
            }
            case PROVIDES_BANNER_PATTERNS -> new StockItemOrnaments.BannerOptions(
                    StockItemUseData.References.read(this,r,StockItemUseData.Registry.BANNERS));
            case MAP_DECORATIONS -> StockItemOrnaments.MapMarks.read(r);
            case USE_REMAINDER, SULFUR_CUBE_CONTENT -> new StockItemContents.Template(readStack(r, false, view, budget, depth + 1, true));
            case CHARGED_PROJECTILES -> {
                int count = r.count(BUNDLE_ENTRIES);
                var stacks = new ArrayList<Stack>(count);
                for (int i = 0; i < count; i++) stacks.add(readStack(r, false, view, budget, depth + 1, true));
                yield new StockItemContents.Projectiles(stacks);
            }
            case POT_DECORATIONS -> {
                var sides = new Stack[4];
                for (int i = 0; i < sides.length; i++) {
                    boolean present = r.bool();
                    if (view == View.STOCK_MAP) {
                        budget.take(depth + 1);
                        if (!present) throw new ProtocolException("missing live decorated pot sherd");
                        int id = r.varInt();
                        if (!StockItemContents.Pot.stockSherd(knownItem(id).key())
                                || r.varInt() != 1 || r.varInt() != 0 || r.varInt() != 0)
                            throw new ProtocolException("only plain stock sherds belong to a live decorated pot");
                        sides[i] = new Stack(id, 1, List.of());
                    } else if (present) sides[i] = readStack(r, false, view, budget, depth + 1, true);
                }
                yield new StockItemContents.Pot(sides[0], sides[1], sides[2], sides[3]);
            }
            case RECIPES -> StockItemContents.Recipes.read(r);
            case CONTAINER_LOOT -> StockItemContents.Loot.read(r);
            case ATTRIBUTE_MODIFIERS -> StockItemAttributes.Modifiers.read(r);
            case ATTACK_ANIMATION, INTERACT_ANIMATION -> StockItemAttributes.Animation.read(r);
            case SIGN_TEXT_FRONT, SIGN_TEXT_BACK -> StockItemSign.read(r);
            case CONSUMABLE -> StockItemEffectsData.Consumable.read(this, r);
            case DEATH_PROTECTION -> StockItemEffectsData.Protection.read(this, r);
            case USE_COOLDOWN, DAMAGE_RESISTANT, WEAPON, ATTACK_RANGE, ENCHANTABLE, REPAIRABLE, PIERCING_WEAPON, VILLAGER_FOOD
                    -> StockItemUseData.read(this, r, key);
            case TOOL -> StockItemEquipmentData.Tool.read(this, r);
            case EQUIPPABLE -> StockItemEquipmentData.Equippable.read(this, r);
            case MOB_VISIBILITY -> StockItemEquipmentData.Visibility.read(this, r);
            case BLOCKS_ATTACKS -> StockItemCombatData.Shield.read(this, r);
            case KINETIC_WEAPON -> StockItemCombatData.Kinetic.read(this, r);
            case ENTITY_DATA -> StockItemWorldData.Typed.read(r,false);
            case BLOCK_ENTITY_DATA -> StockItemWorldData.Typed.read(r,true);
            case COMPOSTABLE -> StockItemWorldData.Fuel.read(r,StockItemWorldData.FuelKind.COMPOST);
            case COOKING_FUEL -> StockItemWorldData.Fuel.read(r,StockItemWorldData.FuelKind.COOKING);
            case BREWING_FUEL -> StockItemWorldData.Fuel.read(r,StockItemWorldData.FuelKind.BREWING);
            case CAN_BREAK, CAN_PLACE_ON -> StockItemBlockFilter.read(this,r);
            case GLINT_OVERRIDE -> new FlagValue(r.bool());
            case FOOD -> new FoodValue(r.varInt(), r.f32(), r.bool());
            case POTION_CONTENTS -> readPotion(r, view == View.STOCK_MODELS);
            case MAP_POST_PROCESSING -> StockItemTransient.MapStep.read(r);
            case ADDITIONAL_TRADE_COST -> new StockItemTransient.TradeCost(StockItemWireDiagnostic.varInt(r));
            case POTION_DURATION_SCALE -> {
                float scale = r.f32();
                if (scale < 0 || !Float.isFinite(scale)) throw new ProtocolException("stock potion duration factor outside bounds");
                yield new DurationScale(scale);
            }
            case SUSPICIOUS_STEW_EFFECTS -> {
                boolean live = view == View.STOCK_MAP;
                int count = r.count(live ? 1 : POTION_EFFECTS);
                var effects = new ArrayList<StewEffect>(count);
                for (int n = 0; n < count; n++) effects.add(new StewEffect(readPotionKind(r), r.varInt()));
                var stew = new StewEffects(effects);
                if (live && !stew.pinnedRecipe()) throw new ProtocolException("live stew must have one pinned stock recipe effect");
                yield stew;
            }
            case FIREWORK_EXPLOSION -> readExplosion(r, view == View.STOCK_MODELS);
            case FIREWORKS -> {
                boolean detached = view == View.STOCK_MODELS;
                int flight = detached ? StockItemWireDiagnostic.count(r,255) : r.count(255);
                int count = detached ? StockItemWireDiagnostic.count(r,256) : r.count(256);
                var explosions = new ArrayList<FireworkExplosion>(count);
                for (int i = 0; i < count; i++) explosions.add(readExplosion(r, view == View.STOCK_MODELS));
                yield new Fireworks(flight, explosions);
            }
            case BEES -> view == View.STOCK_MODELS ? StockItemWorldData.Hive.read(r) :
                    view==View.STOCK_MAP ? liveHive(r) : readHive(r);
            case WRITABLE_BOOK -> StockBookCodec.readWritable(r);
            case WRITTEN_BOOK -> view == View.STOCK_MODELS ? StockBookCodec.readProjectedWritten(r) : StockBookCodec.readWritten(r);
            case ITEM_NAME -> readItemName(r, view == View.STOCK_MODELS);
            case ITEM_MODEL -> new ItemModel(r.string(MODEL_UNITS));
            case RARITY -> {
                int id = r.varInt();
                if (view == View.STOCK_MODELS && (id < 0 || id >= ItemRarity.values().length)) id = 0;
                yield ItemRarity.fromWire(id);
            }
            case TOOLTIP_STYLE, NOTE_BLOCK_SOUND -> {
                var id = PresentationId.parse(r.string(MODEL_UNITS));
                if (id == null) throw new ProtocolException("invalid stock presentation identifier");
                yield id;
            }
            case CUSTOM_MODEL_DATA -> StockModelData.read(r);
            case CUSTOM_DATA -> StockItemMetadata.read(r,view == View.STOCK_MODELS);
            case BUCKET_ENTITY_DATA -> StockItemMetadata.read(r);
            case BLOCK_STATE -> StockItemMetadata.Properties.read(r);
            case DYE, BASE_COLOR -> DyeColor.fromWire(r.varInt());
            case WOLF_COLLAR, FOX_VARIANT, SALMON_SIZE, PARROT_VARIANT, TROPICAL_FISH_PATTERN,
                    TROPICAL_FISH_BASE_COLOR, TROPICAL_FISH_PATTERN_COLOR, MOOSHROOM_VARIANT, RABBIT_VARIANT,
                    HORSE_VARIANT, LLAMA_VARIANT, AXOLOTL_VARIANT, CAT_COLLAR, SHEEP_COLOR, SHULKER_COLOR, CUSHION_COLOR,
                    VILLAGER_VARIANT, WOLF_VARIANT, WOLF_SOUND_VARIANT, PIG_VARIANT, PIG_SOUND_VARIANT,
                    COW_VARIANT, COW_SOUND_VARIANT, CHICKEN_VARIANT, CHICKEN_SOUND_VARIANT, ZOMBIE_NAUTILUS_VARIANT,
                    FROG_VARIANT, CAT_VARIANT, CAT_SOUND_VARIANT, PAINTING_VARIANT, PROVIDES_POTTERY_PATTERN ->
                    key.variant().fromWire(r.varInt(), view == View.STOCK_MODELS);
            case DYED_COLOR -> new DyedColor(r.i32());
            case BREAK_SOUND -> {
                int holder = r.varInt();
                if (holder <= 0 || holder > presentation.sounds().size())
                    throw new ProtocolException("break sound is not a named stock registry entry");
                yield new BreakSound(holder - 1);
            }
            case ENCHANTMENTS, STORED_ENCHANTMENTS -> enchantments(StockItemEnchantments.readWire(r, view == View.STOCK_MODELS));
            case BUNDLE_CONTENTS -> {
                int count = r.count(BUNDLE_ENTRIES);
                var contents = new ArrayList<Stack>(count);
                for (int i = 0; i < count; i++) contents.add(readStack(r, false, view, budget, depth + 1, true));
                yield new BundleValue(contents);
            }
            case CONTAINER -> {
                boolean detached = view == View.STOCK_MODELS;
                int width;
                if (detached) {
                    width = StockItemWireDiagnostic.varInt(r);
                    if (width < 0) throw StockItemWireDiagnostic.failure(
                            "java.lang.IllegalArgumentException: Illegal Capacity: " + width);
                    if (width > CONTAINER_WIDTH) throw StockItemWireDiagnostic.failure(
                            width + " elements exceeded max size of: " + CONTAINER_WIDTH);
                } else width = r.count(CONTAINER_WIDTH);
                var occupied = new LinkedHashMap<Integer, Stack>();
                for (int slot = 0; slot < width; slot++) {
                    if (detached ? StockItemWireDiagnostic.flag(r) : r.bool())
                        occupied.put(slot, readStack(r, false, view, budget, depth + 1, true));
                }
                yield new ContainerValue(width, occupied);
            }
            case PROFILE -> readDisplayProfile(r);
            case LOCK -> StockItemLock.read(r);
            case CUSTOM_NAME -> view == View.STOCK_MODELS ? StockItemLabel.read(r)
                    : composedLabels(view) ? readItemLabel(r,view==View.STOCK_MAP) : new ItemLiteral(readItemLiteral(r));
            case LORE -> {
                int count = view == View.STOCK_MODELS ? StockItemLabel.loreCount(r) : r.count(ITEM_LORE_LINES);
                if (view == View.STOCK_MODELS && count != 0) {
                    var lines = new ArrayList<StockItemLabel>(count);
                    for (int i = 0; i < count; i++) lines.add(StockItemLabel.read(r));
                    yield new StockItemLabel.Lore(lines);
                }
                var lines = new ArrayList<String>(count);
                for (int i = 0; i < count; i++) lines.add(readItemLiteral(r));
                yield new ItemLore(lines);
            }
        };
    }

    private StockItemOrnaments.Entry ornament(PacketReader r, StockItemOrnaments.Registry registry) throws ProtocolException {
        return StockItemOrnaments.readEntry(this, r, registry);
    }

    private static Value readItemName(PacketReader r, boolean styled) throws ProtocolException {
        try {
            var tag = styled ? StockItemLabel.readRaw(r) : NbtCodec.readNetwork(r, ITEM_NAME_READ);
            if (tag instanceof NbtCodec.StringTag value) return new ItemName(value.value(), false);
            if (tag instanceof NbtCodec.CompoundTag c && c.children().size() == 1
                    && c.children().get("translate") instanceof NbtCodec.StringTag key)
                return new ItemName(key.value(), true);
            if (styled) {
                var projection = StockItemLabel.project(tag);
                if (projection != null && projection.error() == null && projection.tag() != null)
                    return new StockItemLabel(projection.tag());
            }
        } catch (IOException outsideStock) {
            throw new ProtocolException("item name outside the plain stock projection");
        }
        throw new ProtocolException("item name outside the plain stock projection");
    }

    private static Value liveHive(PacketReader reader)throws ProtocolException {
        Value value=StockItemWorldData.Hive.read(reader);
        if(value instanceof StockItemWorldData.Hive hive&&hive.occupants().stream().allMatch(o->o.entity().data().children().isEmpty()))
            return new HiveOccupants(hive.occupants().stream().map(o->new BeeOccupant(o.ticks(),o.minimum())).toList());
        return value;
    }

    private HiveOccupants readHive(PacketReader reader) throws ProtocolException {
        var bees = new ArrayList<BeeOccupant>();
        int count = reader.count(HIVE_OCCUPANTS);
        for (int i = 0; i < count; i++) {
            if (reader.varInt() != beeType) throw new ProtocolException("stock hive requires vanilla bees");
            try {
                var data = NbtCodec.readNetwork(reader, EMPTY_BEE_DATA);
                if (!(data instanceof NbtCodec.CompoundTag c) || !c.children().isEmpty())
                    throw new ProtocolException("hive occupant has unsupported entity state");
            } catch (IOException outsideStock) {
                throw new ProtocolException("hive occupant outside the empty entity payload subset");
            }
            bees.add(new BeeOccupant(reader.varInt(), reader.varInt()));
        }
        return new HiveOccupants(bees);
    }

    private void writeHive(PacketWriter writer, HiveOccupants hive) {
        writer.varInt(hive.bees().size());
        for (var bee : hive.bees()) {
            // the entity type is a registry id, followed by the unnamed empty compound
            writer.varInt(beeType).u8(10).u8(0).varInt(bee.ticksInHive()).varInt(bee.minTicksInHive());
        }
    }

    private static FireworkExplosion readExplosion(PacketReader r, boolean detached) throws ProtocolException {
        int shape = readStackInt(r, detached);
        if (shape < 0 || shape >= FireworkShape.values().length) {
            if (!detached) throw new ProtocolException("unknown firework shape");
            shape = 0;
        }
        var colors = readFireworkColors(r, detached);
        var fade = readFireworkColors(r, detached);
        boolean trail = detached ? StockItemWireDiagnostic.flag(r) : r.bool();
        boolean twinkle = detached ? StockItemWireDiagnostic.flag(r) : r.bool();
        return new FireworkExplosion(FireworkShape.values()[shape], colors, fade, trail, twinkle);
    }
    private static List<Integer> readFireworkColors(PacketReader r, boolean detached) throws ProtocolException {
        int count = detached ? StockItemWireDiagnostic.count(r,256) : r.count(256);
        var colors = new ArrayList<Integer>(count);
        for (int i = 0; i < count; i++) colors.add(detached ? StockItemWireDiagnostic.color(r) : r.i32());
        return colors;
    }
    private static void writeExplosion(PacketWriter w, FireworkExplosion explosion) {
        w.varInt(explosion.shape().ordinal()).varInt(explosion.colors().size());
        for (int color : explosion.colors()) w.i32(color);
        w.varInt(explosion.fadeColors().size());
        for (int color : explosion.fadeColors()) w.i32(color);
        w.bool(explosion.trail()).bool(explosion.twinkle());
    }

    private static PotionValue readPotion(PacketReader r, boolean display) throws ProtocolException {
        String potion=null;
        if(r.bool()){
            potion=StockPotionContents.name(r.varInt());
            if(potion==null)throw new ProtocolException("unknown stock potion");
        }
        Integer color = null;
        if (r.bool()) {
            if (!display) throw new ProtocolException("custom potion colors are outside the stock effect projection");
            color = r.i32();
        }
        var effects = new ArrayList<PotionEffect>();
        int count = r.count(POTION_EFFECTS);
        for (int n = 0; n < count; n++) {
            var kind = readPotionKind(r);
            var current = readPotionDetails(r);
            // the original normalizes the potion after reading the whole wire chain
            for (int stages = 1; r.bool(); stages++) {
                if (stages == EFFECT_STAGES) throw new ProtocolException("stock potion effect chain exceeds bounds");
                readPotionDetails(r);
            }
            effects.add(new PotionEffect(kind, current));
        }
        String name = null;
        if (r.bool()) {
            if (!display) throw new ProtocolException("custom potion names are outside the stock effect projection");
            name = r.string(ITEM_LITERAL_UNITS);
        }
        return new PotionValue(potion, color, effects, name);
    }

    private static Kind readPotionKind(PacketReader r) throws ProtocolException {
        int type = r.varInt();
        if (type < 0 || type >= MobEffects.REGISTRY.size()) throw new ProtocolException("unknown stock potion effect");
        return MobEffects.REGISTRY.get(type);
    }

    private static Details readPotionDetails(PacketReader r) throws ProtocolException {
        int amplifier = Math.clamp(r.varInt(), 0, 255);
        return new Details(r.varInt(), amplifier, r.bool(), r.bool(), r.bool());
    }

    private static void writePotion(PacketWriter w, PotionValue potion) {
        w.bool(potion.potion()!=null);
        if(potion.potion()!=null)w.varInt(StockPotionContents.index(potion.potion()));
        w.bool(potion.customColor() != null);
        if (potion.customColor() != null) w.i32(potion.customColor());
        w.varInt(potion.effects().size());
        for (var effect : potion.effects()) {
            var d = effect.current();
            w.varInt(effect.kind().id()).varInt(d.amplifier()).varInt(d.duration())
                    .bool(d.ambient()).bool(d.visible()).bool(d.showIcon()).bool(false);
        }
        w.bool(potion.customName() != null);
        if (potion.customName() != null) w.string(potion.customName(), ITEM_LITERAL_UNITS);
    }

    private static Value readItemLabel(PacketReader reader,boolean styled) throws ProtocolException {
        try {
            var tag = styled?StockItemLabel.readRaw(reader):NbtCodec.readNetwork(reader, ITEM_LABEL_READ);
            if (tag instanceof NbtCodec.StringTag text && itemLiteralAllowed(text.value())) return new ItemLiteral(text.value());
            if (tag instanceof NbtCodec.CompoundTag record && record.children().size() == 2
                    && record.children().get("text") instanceof NbtCodec.StringTag text && itemLiteralAllowed(text.value())
                    && record.children().get("extra") instanceof NbtCodec.ListTag parts && parts.elementType() == 8
                    && !parts.elements().isEmpty() && parts.elements().size() <= ITEM_LITERAL_SIBLINGS) {
                var siblings = new ArrayList<String>();
                boolean valid=true;
                for (var part : parts.elements()) {
                    if (!(part instanceof NbtCodec.StringTag plain) || !itemLiteralAllowed(plain.value())){
                        valid=false;break;
                    }
                    siblings.add(plain.value());
                }
                if(valid)return new ItemLiteral(text.value(), siblings);
                if(!styled)throw new ProtocolException("nonliteral item name sibling");
            }
            if(styled){
                var parsed=StockItemLabel.project(tag);
                if(parsed!=null&&parsed.error()==null&&parsed.tag()!=null)return new StockItemLabel(parsed.tag());
            }
        } catch (IOException unsupported) {
            throw new ProtocolException("NBT name outside the detached stock literal subset");
        }
        throw new ProtocolException("only stock string names or plain literal siblings are supported");
    }

    private static String readItemLiteral(PacketReader reader) throws ProtocolException {
        try {
            var tag = NbtCodec.readNetwork(reader, ITEM_LITERAL_READ);
            if (tag instanceof NbtCodec.StringTag text && itemLiteralAllowed(text.value())) return text.value();
        } catch (IOException unsupported) {
            throw new ProtocolException("NBT display component outside the stock literal subset");
        }
        throw new ProtocolException("only a stock literal string component is supported");
    }

    private static void writeItemLiteral(PacketWriter writer, String text) throws ProtocolException {
        try {
            writer.raw(NbtCodec.writeNetwork(new NbtCodec.StringTag(text)));
        } catch (IOException unsupported) {
            throw new ProtocolException("cannot write stock literal NBT");
        }
    }

    private static DisplayProfile readDisplayProfile(PacketReader reader) throws ProtocolException {
        boolean full = reader.bool();
        String name;
        UUID id;
        if (full) {
            id = new UUID(reader.i64(), reader.i64());
            name = reader.string(16);
        } else {
            name = reader.bool() ? reader.string(16) : null;
            id = reader.bool() ? new UUID(reader.i64(), reader.i64()) : null;
        }
        int count=reader.count(16);
        var properties=new ArrayList<ProfileProperty>(count);
        for(int i=0;i<count;i++) properties.add(new ProfileProperty(reader.string(64),reader.string(32767),
                reader.bool()?reader.string(1024):null));
        String texture=reader.bool()?readProfileId(reader):null;
        String cape=reader.bool()?readProfileId(reader):null;
        String elytra=reader.bool()?readProfileId(reader):null;
        String model=reader.bool()?(reader.bool()?"slim":"wide"):null;
        var result=new DisplayProfile(name,id,full,properties,texture,cape,elytra,model);
        if(!displayProfileAllowed(result)) throw new ProtocolException("invalid stock display profile");
        return result;
    }

    private static String readProfileId(PacketReader reader) throws ProtocolException {
        String id=profileId(reader.string(32767));
        if(id==null) throw new ProtocolException("invalid stock profile skin identifier");
        return id;
    }

    private static String profileId(String text) {
        if(text==null || text.length()>32767)return null;
        int split=text.indexOf(':');
        String namespace=split<=0?"minecraft":text.substring(0,split);
        String path=text.substring(split+1);
        if(namespace.equals("..") || !namespace.matches("[a-z0-9_.-]+") || !path.matches("[a-z0-9/._-]*"))return null;
        return namespace+":"+path;
    }

    private static void writeDisplayProfile(PacketWriter writer, DisplayProfile profile) {
        writer.bool(profile.fullWireForm());
        if (profile.fullWireForm()) {
            writer.i64(profile.id().getMostSignificantBits()).i64(profile.id().getLeastSignificantBits());
            writer.string(profile.name(), 16);
        } else {
            writer.bool(profile.name() != null);
            if (profile.name() != null) writer.string(profile.name(), 16);
            writer.bool(profile.id() != null);
            if (profile.id() != null) writer.i64(profile.id().getMostSignificantBits()).i64(profile.id().getLeastSignificantBits());
        }
        writer.varInt(profile.properties().size());
        for(var p:profile.properties()) {
            writer.string(p.name(),64).string(p.value(),32767).bool(p.signature()!=null);
            if(p.signature()!=null) writer.string(p.signature(),1024);
        }
        for(String id: new String[]{profile.texture(),profile.cape(),profile.elytra()}) {
            writer.bool(id!=null);
            if(id!=null) writer.string(id,32767);
        }
        writer.bool(profile.model()!=null);
        if(profile.model()!=null) writer.bool(profile.model().equals("slim"));
    }

    private Stack normalize(int item, int count, ItemFacts facts, LinkedHashMap<Component, Value> changes,
                            boolean preservePatch, boolean detached) throws ProtocolException {
        if (item == air) return null;
        var patch = new ArrayList<Change>();
        for (var e : changes.entrySet()) {
            Component type = e.getKey();
            Value v = e.getValue();
            if(!(detached && v instanceof NumberValue))checkValue(type, v);
            // a detached template's explicit patch is kept until it is applied to a real stack
            if (preservePatch || !Objects.equals(v, facts.defaults().get(type))) patch.add(new Change(type, v));
        }
        return new Stack(item, count, patch);
    }

    private void writeStack(PacketWriter w, Stack input, boolean delimited, View view, StockTree budget, int depth, boolean template)
            throws ProtocolException {
        budget.take(depth);
        Stack stack = normalize(input, view, template && view == View.STOCK_MODELS);
        writeNormalizedStack(w,stack,delimited,view,budget,depth,template);
    }
    private void writeNormalizedStack(PacketWriter w,Stack stack,boolean delimited,View view,StockTree budget,int depth,boolean template)
            throws ProtocolException {
        if (stack == null) {
            if (template) throw new ProtocolException("empty stock item template");
            w.varInt(0);
            return;
        }
        int adding = 0;
        for (Change c : stack.patch()) if (c.value() != null) adding++;
        if (template) w.varInt(stack.item()).varInt(stack.count());
        else w.varInt(stack.count()).varInt(stack.item());
        w.varInt(adding).varInt(stack.patch().size() - adding);
        for (Change c : stack.patch()) {
            if (c.value() == null) continue;
            w.varInt(componentId(c.component()));
            if (delimited) {
                var value = new PacketWriter(5);
                writeValue(value, c.value(), view, budget, depth);
                w.varInt(value.size()).raw(value.toByteArray());
            } else if (c.component() == Component.INTANGIBLE_PROJECTILE) w.u8(10).u8(0);
            else writeValue(w, c.value(), view, budget, depth);
        }
        for (Change c : stack.patch()) if (c.value() == null) w.varInt(componentId(c.component()));
    }

    private void writeValue(PacketWriter w, Value value, View view, StockTree budget, int depth)
            throws ProtocolException {
        switch (value) {
            case NumberValue num -> w.varInt(num.value());
            case FlagValue flag -> w.bool(flag.value());
            case FoodValue food -> w.varInt(food.nutrition()).f32(food.saturation()).bool(food.canAlwaysEat());
            case PotionValue potion -> writePotion(w, potion);
            case DurationScale scale -> w.f32(scale.factor());
            case StockItemTuning.Charge charge -> w.f32(charge.value());
            case StockItemTuning.UseEffects use -> w.bool(use.sprint()).bool(use.vibrations()).f32(use.speed());
            case StockItemTuning.DamageType type -> w.varInt(type.id());
            case StockItemTransient transientValue -> w.varInt(transientValue.wireValue());
            case StockItemTuning.Transformer transformer -> w.varInt(transformer.id());
            case StockItemUtility.Lodestone tracker -> tracker.write(w);
            case StockItemUtility.DebugProperties properties -> properties.write(w);
            case StockDispenseName behavior -> behavior.write(w);
            case StockItemUtility.Tooltip tooltip -> tooltip.write(w);
            case StockItemOrnaments.Entry entry -> StockItemOrnaments.writeEntry(this, w, entry);
            case StockItemOrnaments.Trim trim -> {
                StockItemOrnaments.writeEntry(this, w, trim.material());
                StockItemOrnaments.writeEntry(this, w, trim.pattern());
            }
            case StockItemOrnaments.Banner banner -> {
                if (view != View.STOCK_MODELS && !banner.namedLayers())
                    throw new ProtocolException("live inventory only carries named stock banner patterns");
                w.varInt(banner.layers().size());
                for (var layer : banner.layers()) {
                    StockItemOrnaments.writeEntry(this, w, layer.pattern());
                    w.varInt(layer.color().ordinal());
                }
            }
            case StockItemOrnaments.BannerOptions options -> options.patterns().write(this,w);
            case StockItemOrnaments.MapMarks marks -> marks.write(w);
            case StockItemContents.Template item -> writeStack(w, item.stack(), false, view, budget, depth + 1, true);
            case StockItemContents.Projectiles projectiles -> {
                w.varInt(projectiles.stacks().size());
                for (var stack : projectiles.stacks()) writeStack(w, stack, false, view, budget, depth + 1, true);
            }
            case StockItemContents.Pot pot -> {
                for (int i = 0; i < 4; i++) {
                    var stack = pot.side(i);
                    w.bool(stack != null);
                    if (stack != null) writeStack(w, stack, false, view, budget, depth + 1, true);
                }
            }
            case StockItemContents.Recipes recipes -> recipes.write(w);
            case StockItemContents.Loot loot -> loot.write(w);
            case StockItemAttributes.Modifiers modifiers -> modifiers.write(w);
            case StockItemAttributes.Animation animation -> animation.write(w);
            case StockItemSign sign -> sign.write(w);
            case StockItemEffectsData.Consumable consumable -> consumable.write(this, w);
            case StockItemEffectsData.Protection protection -> protection.write(this, w);
            case StockItemUseData.Descriptor descriptor -> descriptor.write(this, w);
            case StockItemEquipmentData.Tool tool -> tool.write(this, w);
            case StockItemEquipmentData.Equippable equipment -> equipment.write(this, w);
            case StockItemEquipmentData.Visibility visibility -> visibility.write(this, w);
            case StockItemCombatData.Shield shield -> shield.write(this, w);
            case StockItemCombatData.Kinetic kinetic -> kinetic.write(this, w);
            case StockItemWorldData.Typed typed -> typed.write(w);
            case StockItemWorldData.Hive hive -> hive.write(w);
            case StockItemWorldData.Fuel fuel -> fuel.write(w);
            case StockItemBlockFilter filter -> filter.write(this,w);
            case StockBookCodec.StyledBook book -> StockBookCodec.writeProjectedWritten(w, book);
            case StewEffects stew -> {
                w.varInt(stew.effects().size());
                for (var effect : stew.effects()) w.varInt(effect.kind().id()).varInt(effect.duration());
            }
            case FireworkExplosion explosion -> writeExplosion(w, explosion);
            case Fireworks fireworks -> {
                w.varInt(fireworks.flight()).varInt(fireworks.explosions().size());
                for (var explosion : fireworks.explosions()) writeExplosion(w, explosion);
            }
            case HiveOccupants hive -> writeHive(w, hive);
            case WritableBook book -> StockBookCodec.writeWritable(w, book);
            case WrittenBook book -> StockBookCodec.writeWritten(w, book);
            case ItemName name -> {
                try { w.raw(NbtCodec.writeNetwork(name.saved())); }
                catch (IOException outsideStock) { throw new ProtocolException("cannot write stock item name"); }
            }
            case StockModelData model -> model.write(w);
            case StockItemMetadata data -> data.write(w);
            case StockItemMetadata.Properties properties -> properties.write(w);
            case PresentationId key -> w.string(key.id(), MODEL_UNITS);
            case StockAnimalVariant.Choice choice -> w.varInt(choice.wireId());
            case ItemModel model -> w.string(model.id(), MODEL_UNITS);
            case ItemRarity rarity -> w.varInt(rarity.ordinal());
            case DyeColor color -> w.varInt(color.ordinal());
            case DyedColor color -> w.i32(color.rgb());
            case BreakSound sound -> {
                if (sound.soundId() < 0 || sound.soundId() >= presentation.sounds().size())
                    throw new ProtocolException("break sound is not a named stock registry entry");
                w.varInt(sound.soundId() + 1);
            }
            case UnitValue ignored -> {}
            case EnchantmentValue enchantment -> {
                if (enchantment.empty()) w.varInt(0);
                else w.varInt(1).varInt(enchantment.index()).varInt(enchantment.level());
            }
            case StockItemEnchantments.Levels levels -> StockItemEnchantments.writeWire(w, levels);
            case BundleValue bundle -> {
                w.varInt(bundle.contents().size());
                for (Stack template : bundle.contents()) writeStack(w, template, false, view, budget, depth + 1, true);
            }
            case ContainerValue container -> {
                w.varInt(container.width());
                for (int slot = 0; slot < container.width(); slot++) {
                    Stack item = container.occupied().get(slot);
                    w.bool(item != null);
                    if (item != null) writeStack(w, item, false, view, budget, depth + 1, true);
                }
            }
            case DisplayProfile profile -> writeDisplayProfile(w, profile);
            case StockItemLock lock -> lock.write(w);
            case ItemLiteral text -> {
                try { w.raw(NbtCodec.writeNetwork(text.saved())); }
                catch (IOException unsupported) { throw new ProtocolException("cannot write stock item name"); }
            }
            case ItemLore lore -> {
                w.varInt(lore.lines().size());
                for (String line : lore.lines()) writeItemLiteral(w, line);
            }
            case StockItemLabel label -> label.write(w);
            case StockItemLabel.Lore lore -> {
                w.varInt(lore.lines().size());
                for (var line : lore.lines()) line.write(w);
            }
        }
    }

    private static void checkValue(Component type, Value value) throws ProtocolException {
        if (value != null && !valid(type, value)) {
            throw new ProtocolException("scalar component value outside codec bounds: " + type.key());
        }
    }

    private static boolean valid(Component type, Value v) {
        return switch (type) {
            case DAMAGE, REPAIR_COST -> v instanceof NumberValue n && n.value() >= 0;
            case MAX_STACK_SIZE -> v instanceof NumberValue n && n.value() >= 1 && n.value() <= 99;
            case MAX_DAMAGE -> v instanceof NumberValue n && n.value() >= 1;
            case MAP_ID -> v instanceof NumberValue;
            case UNBREAKABLE, WAXED, GLIDER, INTANGIBLE_PROJECTILE, CREATIVE_SLOT_LOCK -> v == UnitValue.INSTANCE;
            case USE_EFFECTS -> v instanceof StockItemTuning.UseEffects;
            case MINIMUM_ATTACK_CHARGE -> v instanceof StockItemTuning.Charge;
            case DAMAGE_TYPE -> v instanceof StockItemTuning.DamageType;
            case BLOCK_TRANSFORMER -> v instanceof StockItemTuning.Transformer;
            case ADDITIONAL_TRADE_COST -> v instanceof StockItemTransient.TradeCost;
            case MAP_POST_PROCESSING -> v instanceof StockItemTransient.MapStep;
            case LODESTONE_TRACKER -> v instanceof StockItemUtility.Lodestone;
            case DEBUG_STICK_STATE -> v instanceof StockItemUtility.DebugProperties;
            case TOOLTIP_DISPLAY -> v instanceof StockItemUtility.Tooltip;
            case DISPENSE_BEHAVIOR -> v instanceof StockDispenseName;
            case TRIM -> v instanceof StockItemOrnaments.Trim;
            case PROVIDES_TRIM_MATERIAL -> v instanceof StockItemOrnaments.Entry e && e.registry() == StockItemOrnaments.Registry.MATERIAL;
            case INSTRUMENT -> v instanceof StockItemOrnaments.Entry e && e.registry() == StockItemOrnaments.Registry.INSTRUMENT;
            case JUKEBOX_PLAYABLE -> v instanceof StockItemOrnaments.Named e && e.registry() == StockItemOrnaments.Registry.SONG;
            case BANNER_PATTERNS -> v instanceof StockItemOrnaments.Banner;
            case PROVIDES_BANNER_PATTERNS -> v instanceof StockItemOrnaments.BannerOptions;
            case MAP_DECORATIONS -> v instanceof StockItemOrnaments.MapMarks;
            case USE_REMAINDER, SULFUR_CUBE_CONTENT -> v instanceof StockItemContents.Template;
            case CHARGED_PROJECTILES -> v instanceof StockItemContents.Projectiles;
            case POT_DECORATIONS -> v instanceof StockItemContents.Pot;
            case RECIPES -> v instanceof StockItemContents.Recipes;
            case CONTAINER_LOOT -> v instanceof StockItemContents.Loot;
            case ATTRIBUTE_MODIFIERS -> v instanceof StockItemAttributes.Modifiers;
            case ATTACK_ANIMATION, INTERACT_ANIMATION -> v instanceof StockItemAttributes.Animation;
            case SIGN_TEXT_FRONT, SIGN_TEXT_BACK -> v instanceof StockItemSign;
            case CONSUMABLE -> v instanceof StockItemEffectsData.Consumable;
            case DEATH_PROTECTION -> v instanceof StockItemEffectsData.Protection;
            case USE_COOLDOWN -> v instanceof StockItemUseData.Cooldown;
            case DAMAGE_RESISTANT -> v instanceof StockItemUseData.Resistant;
            case WEAPON -> v instanceof StockItemUseData.Weapon;
            case ATTACK_RANGE -> v instanceof StockItemUseData.Range;
            case ENCHANTABLE -> v instanceof StockItemUseData.Enchantable;
            case REPAIRABLE -> v instanceof StockItemUseData.Repairable;
            case PIERCING_WEAPON -> v instanceof StockItemUseData.Piercing;
            case VILLAGER_FOOD -> v instanceof StockItemUseData.VillagerFood;
            case TOOL -> v instanceof StockItemEquipmentData.Tool;
            case EQUIPPABLE -> v instanceof StockItemEquipmentData.Equippable;
            case MOB_VISIBILITY -> v instanceof StockItemEquipmentData.Visibility;
            case BLOCKS_ATTACKS -> v instanceof StockItemCombatData.Shield;
            case KINETIC_WEAPON -> v instanceof StockItemCombatData.Kinetic;
            case ENTITY_DATA -> v instanceof StockItemWorldData.Typed data && !data.block();
            case BLOCK_ENTITY_DATA -> v instanceof StockItemWorldData.Typed data && data.block();
            case COMPOSTABLE -> v instanceof StockItemWorldData.Fuel n && n.kind() == StockItemWorldData.FuelKind.COMPOST;
            case COOKING_FUEL -> v instanceof StockItemWorldData.Fuel n && n.kind() == StockItemWorldData.FuelKind.COOKING;
            case BREWING_FUEL -> v instanceof StockItemWorldData.Fuel n && n.kind() == StockItemWorldData.FuelKind.BREWING;
            case CAN_BREAK, CAN_PLACE_ON -> v instanceof StockItemBlockFilter;
            case GLINT_OVERRIDE -> v instanceof FlagValue;
            case ENCHANTMENTS, STORED_ENCHANTMENTS -> v instanceof StockItemEnchantments.Levels levels && levels.entries().size() > 1 || v instanceof EnchantmentValue e
                    && (e.empty() || e.index() >= 0 && e.index() < StockEnchantmentRegistry.builtin().size()
                            && e.level() >= 1 && e.level() <= 255);
            case BUNDLE_CONTENTS -> v instanceof BundleValue;
            case CONTAINER -> v instanceof ContainerValue;
            case PROFILE -> v instanceof DisplayProfile p && displayProfileAllowed(p);
            case LOCK -> v instanceof StockItemLock;
            case CUSTOM_NAME -> v instanceof StockItemLabel || v instanceof ItemLiteral p && itemLiteralAllowed(p.text())
                    && p.siblings().size() <= ITEM_LITERAL_SIBLINGS && p.siblings().stream().allMatch(ScalarItemStacks::itemLiteralAllowed);
            case LORE -> v instanceof StockItemLabel.Lore || v instanceof ItemLore p && p.lines().size() <= ITEM_LORE_LINES
                    && p.lines().stream().allMatch(ScalarItemStacks::itemLiteralAllowed);
            case FOOD -> v instanceof FoodValue p && p.nutrition() >= 0 && Float.isFinite(p.saturation());
            case POTION_CONTENTS -> v instanceof PotionValue;
            case POTION_DURATION_SCALE -> v instanceof DurationScale;
            case SUSPICIOUS_STEW_EFFECTS -> v instanceof StewEffects;
            case OMINOUS_BOTTLE_AMPLIFIER -> v instanceof NumberValue amplifier && amplifier.value() >= 0 && amplifier.value() <= 4;
            case FIREWORK_EXPLOSION -> v instanceof FireworkExplosion;
            case FIREWORKS -> v instanceof Fireworks;
            case BEES -> v instanceof HiveOccupants || v instanceof StockItemWorldData.Hive;
            case WRITABLE_BOOK -> v instanceof WritableBook b && StockBookCodec.valid(b);
            case WRITTEN_BOOK -> v instanceof StockBookCodec.StyledBook || v instanceof WrittenBook b && StockBookCodec.valid(b);
            case ITEM_NAME -> v instanceof StockItemLabel || v instanceof ItemName n && itemNameAllowed(n);
            case ITEM_MODEL -> v instanceof ItemModel m && stockModelId(m.id());
            case RARITY -> v instanceof ItemRarity;
            case DYE, BASE_COLOR -> v instanceof DyeColor;
            case TOOLTIP_STYLE, NOTE_BLOCK_SOUND -> v instanceof PresentationId id && id.equals(PresentationId.parse(id.id()));
            case CUSTOM_MODEL_DATA -> v instanceof StockModelData;
            case CUSTOM_DATA, BUCKET_ENTITY_DATA -> v instanceof StockItemMetadata;
            case BLOCK_STATE -> v instanceof StockItemMetadata.Properties;
            case WOLF_COLLAR, FOX_VARIANT, SALMON_SIZE, PARROT_VARIANT, TROPICAL_FISH_PATTERN,
                    TROPICAL_FISH_BASE_COLOR, TROPICAL_FISH_PATTERN_COLOR, MOOSHROOM_VARIANT, RABBIT_VARIANT,
                    HORSE_VARIANT, LLAMA_VARIANT, AXOLOTL_VARIANT, CAT_COLLAR, SHEEP_COLOR, SHULKER_COLOR, CUSHION_COLOR,
                    VILLAGER_VARIANT, WOLF_VARIANT, WOLF_SOUND_VARIANT, PIG_VARIANT, PIG_SOUND_VARIANT,
                    COW_VARIANT, COW_SOUND_VARIANT, CHICKEN_VARIANT, CHICKEN_SOUND_VARIANT, ZOMBIE_NAUTILUS_VARIANT,
                    FROG_VARIANT, CAT_VARIANT, CAT_SOUND_VARIANT, PAINTING_VARIANT, PROVIDES_POTTERY_PATTERN -> v instanceof StockAnimalVariant.Choice choice && choice.family() == type.variant();
            case DYED_COLOR -> v instanceof DyedColor;
            case BREAK_SOUND -> v instanceof BreakSound sound && sound.soundId() >= 0;
        };
    }

    public static boolean displayProfileAllowed(DisplayProfile p) {
        if (p.fullWireForm() && (p.name() == null || p.id() == null)) return false;
        if(p.properties().size()>16 || p.properties().stream().anyMatch(v -> v.name()==null || v.name().length()>64
                || v.value()==null || v.value().length()>32767 || v.signature()!=null && v.signature().length()>1024)) return false;
        for(String id:new String[]{p.texture(),p.cape(),p.elytra()})
            if(id!=null && !id.equals(profileId(id))) return false;
        if(p.model()!=null && !Set.of("wide","slim").contains(p.model())) return false;
        return p.name() == null || p.name().length() <= 16 && p.name().chars().allMatch(c -> c >= 33 && c <= 126);
    }

    public static boolean itemNameAllowed(ItemName name) {
        return itemLiteralAllowed(name.text()) && (!name.translated() || name.text().matches("[a-z0-9_.-]+"));
    }

    public static boolean stockModelId(String id) {
        return id.length() <= MODEL_UNITS && id.matches("[a-z0-9_.-]+:[a-z0-9_./-]+");
    }

    public static boolean itemLiteralAllowed(String value) {
        return value.length() <= ITEM_LITERAL_UNITS
                && value.codePoints().allMatch(p -> !Character.isISOControl(p) && (p < 0xd800 || p > 0xdfff));
    }

    private ItemFacts knownItem(int item) throws ProtocolException {
        if (item < 0 || item >= items.length) throw new ProtocolException("unknown item registry ID");
        return items[item];
    }

    private Component knownComponent(int id, View view) throws ProtocolException, UnsupportedStack {
        if (id < 0 || id >= componentsById.length) {
            if (view == View.STOCK_MODELS) throw StockItemWireDiagnostic.unknownId(id);
            throw new ProtocolException("unknown item component registry ID");
        }
        var c = componentsById[id];
        if (c == null || !allowed(c, view)) throw new UnsupportedStack("item component outside the selected subset");
        return c;
    }

    private static int patchBudget(View view) {
        return view == View.STOCK_MODELS ? DETACHED_PATCH_BUDGET : PATCH_BUDGET;
    }

    private static boolean composedLabels(View view) {
        return view == View.STOCK_LABEL || view == View.STOCK_HIVE || view == View.STOCK_BOOK || view == View.STOCK_PRESENTATION || view == View.STOCK_MAP || view == View.STOCK_VARIANTS || view == View.STOCK_MODELS;
    }

    private static boolean statue(String key) {
        return switch(key) {
            case "minecraft:copper_golem_statue","minecraft:exposed_copper_golem_statue",
                 "minecraft:weathered_copper_golem_statue","minecraft:oxidized_copper_golem_statue",
                 "minecraft:waxed_copper_golem_statue","minecraft:waxed_exposed_copper_golem_statue",
                 "minecraft:waxed_weathered_copper_golem_statue","minecraft:waxed_oxidized_copper_golem_statue" -> true;
            default -> false;
        };
    }
    private static boolean hiveItem(String key){return key.equals("minecraft:bee_nest")||key.equals("minecraft:beehive");}
    public static boolean liveBlockState(String key,Value value) {
        if(!(value instanceof StockItemMetadata.Properties p)||p.values().size()!=1)return false;
        if(statue(key))return Set.of("standing","sitting","running","star").contains(p.values().getOrDefault("copper_golem_pose",""));
        return hiveItem(key)&&Set.of("0","1","2","3","4","5").contains(p.values().getOrDefault("honey_level",""));
    }
    public static boolean liveStoredBees(String key,Value value) {
        return hiveItem(key)&&(value instanceof HiveOccupants||value instanceof StockItemWorldData.Hive);
    }
    public static boolean liveHeadSound(String key,Value value) {
        return key.equals("minecraft:player_head")&&value instanceof PresentationId id&&id.equals(PresentationId.parse(id.id()));
    }

    public static boolean liveShulkerLoot(String key,Value value) {
        return (key.equals("minecraft:shulker_box")||key.startsWith("minecraft:")&&key.endsWith("_shulker_box"))
                &&value instanceof StockItemContents.Loot;
    }

    public static boolean liveBannerTooltip(String key,Value value) {
        return key.startsWith("minecraft:")&&key.endsWith("_banner")&&value instanceof StockItemUtility.Tooltip;
    }

    /** Exact MapItem classes from the pinned native world.maps.FILLED_MAP_IDS.
     *  Names, not a suffix or generic MAP_ID component, confer this admission. */
    public static boolean stockFilledMap(String item){
        return switch(item){
            case "minecraft:filled_map","minecraft:ocean_monument_map","minecraft:woodland_mansion_map",
                 "minecraft:buried_trial_chambers_map","minecraft:jungle_pyramid_map","minecraft:swamp_hut_map",
                 "minecraft:desert_village_map","minecraft:plains_village_map","minecraft:savanna_village_map",
                 "minecraft:snowy_village_map","minecraft:taiga_village_map","minecraft:buried_treasure_map",
                 "minecraft:buried_ancient_city_map","minecraft:buried_mineshaft_map","minecraft:desert_pyramid_map",
                 "minecraft:abandoned_camp_map","minecraft:warm_ocean_ruins_map" -> true;
            default -> false;
        };
    }

    /** Ordinary stock exploration maps use exactly the target key "+". */
    public static boolean liveExplorerTarget(String item,Value value) {
        return stockFilledMap(item)&&value instanceof StockItemOrnaments.MapMarks marks
                &&marks.marks().size()==1&&marks.marks().containsKey("+");
    }

    private static boolean liveStew(ItemFacts facts, int count) {
        return count == 1 && facts.key().equals("minecraft:suspicious_stew");
    }

    /** Concrete already-owned stock air-use families, bounded duration, native
     * typed descriptor. No general utility/effects component admission. */
    public static boolean liveDirectCooldown(String item,Value value){
        if(!(value instanceof StockItemUseData.Cooldown seconds)||seconds.seconds()>3600F)return false;
        return switch(item){
            case "minecraft:apple","minecraft:golden_apple","minecraft:snowball","minecraft:feather",
                    "minecraft:stick","minecraft:paper","minecraft:clay_ball","minecraft:clock" -> true;
            default -> false;
        };
    }
    // Exact verified 26.4.1 #trimmable_armor closure, never a suffix or
    // arbitrary equip descriptor. Component creation is the stock smithing owner;
    // this clientbound/storage projection only carries the two named stock holders.
    private static final Set<String> STOCK_TRIMMABLE_ARMOR=Set.of(
            "minecraft:leather_boots","minecraft:copper_boots","minecraft:chainmail_boots","minecraft:golden_boots",
            "minecraft:iron_boots","minecraft:diamond_boots","minecraft:netherite_boots","minecraft:leather_leggings",
            "minecraft:copper_leggings","minecraft:chainmail_leggings","minecraft:golden_leggings","minecraft:iron_leggings",
            "minecraft:diamond_leggings","minecraft:netherite_leggings","minecraft:leather_chestplate","minecraft:copper_chestplate",
            "minecraft:chainmail_chestplate","minecraft:golden_chestplate","minecraft:iron_chestplate","minecraft:diamond_chestplate",
            "minecraft:netherite_chestplate","minecraft:leather_helmet","minecraft:copper_helmet","minecraft:chainmail_helmet",
            "minecraft:golden_helmet","minecraft:iron_helmet","minecraft:diamond_helmet","minecraft:netherite_helmet",
            "minecraft:turtle_helmet");
    public static boolean liveStockTrim(String item,int count,Value value){
        return count==1&&STOCK_TRIMMABLE_ARMOR.contains(item)&&value instanceof StockItemOrnaments.Trim t&&
                t.material() instanceof StockItemOrnaments.Named&&t.pattern() instanceof StockItemOrnaments.Named;
    }
    /** Owned stock presentation only; the creative/basic component
     * projection and guest/command NBT readers stay unchanged. */
    public static boolean liveStockHorn(String item,int count,Value value){
        return count==1&&item.equals("minecraft:goat_horn")&&value instanceof StockItemOrnaments.Named named
                &&named.registry()==StockItemOrnaments.Registry.INSTRUMENT;
    }
    private static boolean allowed(Component c, View view) {
        if(c==Component.TRIM||c==Component.INSTRUMENT)return view==View.STOCK_MAP||view==View.STOCK_MODELS;
        if(c==Component.USE_COOLDOWN)return view==View.STOCK_MAP||view==View.STOCK_MODELS;
        if (c == Component.MAP_DECORATIONS) return view == View.STOCK_MAP || view == View.STOCK_MODELS;
        if (c == Component.LOCK || c == Component.BLOCK_STATE || c == Component.TOOLTIP_DISPLAY || c == Component.CONTAINER_LOOT || c == Component.NOTE_BLOCK_SOUND) return view == View.STOCK_MAP || view == View.STOCK_MODELS;
        if (c.wireOnly()) return view == View.STOCK_MODELS;
        if (c == Component.POT_DECORATIONS || c == Component.SUSPICIOUS_STEW_EFFECTS || c.savedCosmetic()) return view == View.STOCK_MAP || view == View.STOCK_MODELS;
        if (c.modelData() || c.inertMetadata() || c.brewData() || c.tuning() || c.utility() || c.ornament() || c.stockContents() || c.attributeData() || c.signText() || c.effectsData() || c.useData() || c.equipmentData() || c.combatData() || c.worldData() || c.blockFilter()) return view == View.STOCK_MODELS;
        if (view == View.STOCK_MODELS) view = View.STOCK_VARIANTS;
        if (c.variant() != null) return view == View.STOCK_VARIANTS;
        if (view == View.STOCK_VARIANTS) view = View.STOCK_MAP;
        if (c == Component.MAP_ID || c == Component.FIREWORK_EXPLOSION || c == Component.FIREWORKS) return view == View.STOCK_MAP;
        if (view == View.STOCK_MAP) view = View.STOCK_PRESENTATION;
        if (c.presentation()) return view == View.STOCK_PRESENTATION;
        if (view == View.STOCK_PRESENTATION) view = View.STOCK_BOOK;
        if (c == Component.WRITABLE_BOOK || c == Component.WRITTEN_BOOK) return view == View.STOCK_BOOK;
        if (view == View.STOCK_BOOK) view = View.STOCK_HIVE;
        if (c == Component.BEES) return view == View.STOCK_HIVE;
        if (view == View.STOCK_HIVE) view = View.STOCK_LABEL;
        if (view == View.STOCK_LABEL) view = View.STOCK_POTION;
        if (c == Component.POTION_CONTENTS) return view == View.STOCK_POTION;
        if (view == View.STOCK_POTION) view = View.STOCK_FOOD;
        if (c == Component.FOOD) return view == View.STOCK_FOOD;
        if (view == View.STOCK_FOOD) view = View.STOCK_LITERAL;
        if (c == Component.CUSTOM_NAME || c == Component.LORE) return view == View.STOCK_LITERAL;
        if (c == Component.PROFILE) return view == View.STOCK_DISPLAY || view == View.STOCK_LITERAL;
        if (c == Component.CONTAINER) return view == View.STOCK_CONTAINER || view == View.STOCK_DISPLAY || view == View.STOCK_LITERAL;
        if (c == Component.BUNDLE_CONTENTS) return view == View.STOCK_BUNDLE || view == View.STOCK_CONTAINER
                || view == View.STOCK_DISPLAY || view == View.STOCK_LITERAL;
        if (c.enchantments()) return view == View.STOCK_ENCHANTMENT || view == View.STOCK_BUNDLE
                || view == View.STOCK_CONTAINER || view == View.STOCK_DISPLAY || view == View.STOCK_LITERAL;
        return !c.extendedOnly || view != View.BASIC;
    }

    private static ScalarItemStacks load() {
        var stream = ScalarItemStacks.class.getResourceAsStream(RESOURCE);
        try (var in = new BufferedReader(new InputStreamReader(Objects.requireNonNull(stream, RESOURCE), StandardCharsets.UTF_8))) {
            var header = fields(in.readLine(), 5);
            require(header[0].equals("R") && header[1].equals("26.4.1"), "item fixture version");
            int count = Integer.parseInt(header[2]), typeCount = Integer.parseInt(header[3]), air = Integer.parseInt(header[4]);
            require(count == 1686 && typeCount == 123 && air >= 0 && air < count, "pinned registry dimensions");
            var items = new ItemFacts[count];
            var byId = new Component[typeCount];
            var ids = new EnumMap<Component, Integer>(Component.class);
            for (var c : Component.values()) {
                if (!c.extendedOnly) readComponent(in, c, typeCount, byId, ids);
            }
            var hasStackDefault = new boolean[count];
            java.util.Arrays.fill(hasStackDefault, true);
            var waxed = new boolean[count];
            readExtendedDefaults(typeCount, byId, ids, hasStackDefault, waxed);
            for (var entry : Map.of(Component.CUSTOM_DATA,0,Component.BUCKET_ENTITY_DATA,62,Component.BLOCK_STATE,79).entrySet()) {
                require(byId[entry.getValue()] == null, "unique stock metadata component ID");
                byId[entry.getValue()] = entry.getKey();
                ids.put(entry.getKey(),entry.getValue());
            }
            for (var entry : Map.of(Component.FIREWORK_EXPLOSION, 71, Component.FIREWORKS, 72).entrySet()) {
                require(byId[entry.getValue()] == null, "unique stock firework component ID");
                byId[entry.getValue()] = entry.getKey();
                ids.put(entry.getKey(), entry.getValue());
            }
            var enchantments = StockEnchantmentRegistry.builtin();
            for (var type : List.of(Component.ENCHANTMENTS, Component.STORED_ENCHANTMENTS)) {
                int id = enchantments.typeId(type == Component.STORED_ENCHANTMENTS);
                require(byId[id] == null, "enchantment patch type ID not shared with scalars");
                byId[id] = type;
                ids.put(type, id);
            }
            var bundles = StockBundleRegistry.BUILTIN;
            require(byId[bundles.component()] == null, "unique stock bundle component ID");
            byId[bundles.component()] = Component.BUNDLE_CONTENTS;
            ids.put(Component.BUNDLE_CONTENTS, bundles.component());
            var containers = StockBundleRegistry.CONTAINERS;
            require(byId[containers.component()] == null, "unique stock container component ID");
            byId[containers.component()] = Component.CONTAINER;
            ids.put(Component.CONTAINER, containers.component());
            int profile = StockBundleRegistry.DISPLAY_PROFILES.component();
            require(byId[profile] == null, "unique stock display profile component ID");
            byId[profile] = Component.PROFILE;
            ids.put(Component.PROFILE, profile);
            require(byId[82] == null, "unique stock lock component ID");
            byId[82] = Component.LOCK;
            ids.put(Component.LOCK, 82);
            require(byId[20] == null, "unique creative slot lock component ID");
            byId[20] = Component.CREATIVE_SLOT_LOCK;
            ids.put(Component.CREATIVE_SLOT_LOCK, 20);
            boolean[] loreDefaults = readLiteralDefaults(count, typeCount, byId, ids);
            FoodValue[] foodDefaults = readFoodDefaults(count, typeCount, byId, ids);
            boolean[] potionDefaults = readPotionDefaults(count, typeCount, byId, ids);
            var hives = readHiveDefaults(count, typeCount, byId, ids);
            var writable = readBookDefaults(count, typeCount, byId, ids);
            var presentation = readPresentationDefaults(count, typeCount, byId, ids);
            var attributes = StockItemAttributes.loadDefaults(count);
            var equipment = StockItemEquipmentData.loadDefaults(count);
            var worldData = StockItemWorldData.loadDefaults(count);
            var prototypes = new StockItemDefaults.Pool();
            int dyes = 0, cushions = 0;
            for (int i = 0; i < count; i++) {
                var row = fields(in.readLine(), 9);
                require(row[0].equals("I") && Integer.parseInt(row[1]) == i, "dense item network IDs");
                var defaults = new EnumMap<Component, Value>(Component.class);
                for (var c : Component.values()) {
                    if (c.extendedOnly) continue;
                    var v = readDefault(c, row[5 + c.ordinal()]);
                    if (v != null) {
                        require(valid(c, v), "typed item default");
                        defaults.put(c, v);
                    }
                }
                int maxStack = Integer.parseInt(row[3]);
                int maxDamage = row[4].equals("-") ? 0 : Integer.parseInt(row[4]);
                if (hasStackDefault[i]) defaults.put(Component.MAX_STACK_SIZE, new NumberValue(maxStack));
                if (maxDamage != 0) defaults.put(Component.MAX_DAMAGE, new NumberValue(maxDamage));
                if (waxed[i]) defaults.put(Component.WAXED, UnitValue.INSTANCE);
                if (enchantments.hasDefault(i, false)) defaults.put(Component.ENCHANTMENTS, EnchantmentValue.EMPTY);
                if (enchantments.hasDefault(i, true)) defaults.put(Component.STORED_ENCHANTMENTS, EnchantmentValue.EMPTY);
                if (bundles.hasDefault(i, row[2])) defaults.put(Component.BUNDLE_CONTENTS, BundleValue.EMPTY);
                if (containers.hasDefault(i, row[2])) defaults.put(Component.CONTAINER, ContainerValue.EMPTY);
                if (loreDefaults[i]) defaults.put(Component.LORE, ItemLore.EMPTY);
                if (foodDefaults[i] != null) defaults.put(Component.FOOD, foodDefaults[i]);
                if (potionDefaults[i]) defaults.put(Component.POTION_CONTENTS, PotionValue.EMPTY);
                if (hives.defaults()[i]) defaults.put(Component.BEES, HiveOccupants.EMPTY);
                if (writable[i]) defaults.put(Component.WRITABLE_BOOK, WritableBook.EMPTY);
                var style = presentation.defaults().get(i);
                defaults.put(Component.ITEM_NAME, style.name());
                defaults.put(Component.ITEM_MODEL, style.model());
                defaults.put(Component.RARITY, style.rarity());
                defaults.put(Component.BREAK_SOUND, style.sound());
                // the pinned prototypes give each of the sixteen dye items its own color
                var key = row[2];
                // pinned item_patches: filled mob buckets and the stock block property overrides
                if (i >= 1159 && i <= 1165)
                    defaults.put(Component.BUCKET_ENTITY_DATA, new StockItemMetadata(new NbtCodec.CompoundTag(Map.of())));
                Map<String,String> blockProperties = switch(i) {
                    case 595 -> Map.of("level","15");
                    case 1022 -> Map.of("mode","start");
                    case 1557,1558 -> Map.of("honey_level","0");
                    case 1673,1674,1675,1676,1677,1678,1679,1680 -> Map.of("copper_golem_pose","standing");
                    default -> Map.of();
                };
                if (!blockProperties.isEmpty()) defaults.put(Component.BLOCK_STATE,new StockItemMetadata.Properties(blockProperties));
                defaults.put(Component.USE_EFFECTS, StockItemTuning.UseEffects.DEFAULT);
                var transformer = StockItemTuning.Transformer.forItem(i);
                if (transformer != null) defaults.put(Component.BLOCK_TRANSFORMER, transformer);
                defaults.put(Component.TOOLTIP_DISPLAY, StockItemUtility.Tooltip.DEFAULT);
                defaults.put(Component.DISPENSE_BEHAVIOR, StockDispenseName.forItem(i));
                addOrnamentDefaults(i, key, defaults);
                addContentsDefaults(key, defaults);
                StockItemUseData.addDefaults(i, defaults);
                for (var prototype : worldData.getOrDefault(i,List.of())) defaults.put(prototype.type(),prototype.value());
                var shield = StockItemCombatData.shieldDefault(i);
                if (shield != null) defaults.put(Component.BLOCKS_ATTACKS, shield);
                var kinetic = StockItemCombatData.kineticDefault(i);
                if (kinetic != null) defaults.put(Component.KINETIC_WEAPON, kinetic);
                if (equipment.tools().containsKey(i)) defaults.put(Component.TOOL,equipment.tools().get(i));
                if (equipment.equipment().containsKey(i)) defaults.put(Component.EQUIPPABLE,equipment.equipment().get(i));
                if (equipment.visibility().containsKey(i)) defaults.put(Component.MOB_VISIBILITY,equipment.visibility().get(i));
                var consumable = StockItemEffectsData.defaultConsumable(i);
                if (consumable != null) defaults.put(Component.CONSUMABLE, consumable);
                var protection = StockItemEffectsData.defaultProtection(i);
                if (protection != null) defaults.put(Component.DEATH_PROTECTION, protection);
                if (key.endsWith("_sign")) {
                    defaults.put(Component.SIGN_TEXT_FRONT, StockItemSign.DEFAULT);
                    defaults.put(Component.SIGN_TEXT_BACK, StockItemSign.DEFAULT);
                }
                defaults.put(Component.ATTRIBUTE_MODIFIERS, attributes.attributes().getOrDefault(i, StockItemAttributes.Modifiers.EMPTY));
                defaults.put(Component.ATTACK_ANIMATION, attributes.animations().getOrDefault(i, StockItemAttributes.Animation.DEFAULT));
                defaults.put(Component.INTERACT_ANIMATION, StockItemAttributes.Animation.DEFAULT);
                if (key.endsWith("_spear")) {
                    defaults.put(Component.USE_EFFECTS, new StockItemTuning.UseEffects(true, false, 1F));
                    defaults.put(Component.MINIMUM_ATTACK_CHARGE, new StockItemTuning.Charge(1F));
                    defaults.put(Component.DAMAGE_TYPE, StockItemTuning.DamageType.parse("spear"));
                }
                switch (key) {
                    case "minecraft:debug_stick" -> defaults.put(Component.DEBUG_STICK_STATE, StockItemUtility.DebugProperties.EMPTY);
                    case "minecraft:elytra" -> defaults.put(Component.GLIDER, UnitValue.INSTANCE);
                    case "minecraft:firework_rocket" -> defaults.put(Component.FIREWORKS, Fireworks.STOCK_ROCKET);
                    case "minecraft:lingering_potion" -> defaults.put(Component.POTION_DURATION_SCALE, new DurationScale(0.25F));
                    case "minecraft:tipped_arrow" -> defaults.put(Component.POTION_DURATION_SCALE, new DurationScale(0.125F));
                    case "minecraft:suspicious_stew" -> defaults.put(Component.SUSPICIOUS_STEW_EFFECTS, StewEffects.EMPTY);
                    case "minecraft:ominous_bottle" -> defaults.put(Component.OMINOUS_BOTTLE_AMPLIFIER, new NumberValue(0));
                }
                if(statue(key))defaults.put(Component.BLOCK_STATE,new StockItemMetadata.Properties(Map.of("copper_golem_pose","standing")));
                if(hiveItem(key))defaults.put(Component.BLOCK_STATE,new StockItemMetadata.Properties(Map.of("honey_level","0")));
                if (key.endsWith("_pottery_sherd")) {
                    var pattern = StockAnimalVariant.PROVIDES_POTTERY_PATTERN.fromSaved(
                            key.substring(10, key.length() - "_pottery_sherd".length()));
                    require(pattern != null, "typed stock pottery prototype");
                    defaults.put(Component.PROVIDES_POTTERY_PATTERN, pattern);
                }
                if (key.startsWith("minecraft:") && key.endsWith("_dye")) {
                    var dye = DyeColor.fromSaved(key.substring(10, key.length() - 4));
                    require(dye != null, "typed stock dye prototype");
                    defaults.put(Component.DYE, dye);
                    dyes++;
                } else if (key.startsWith("minecraft:") && key.endsWith("_cushion")) {
                    var color = StockAnimalVariant.DYE.fromSaved(key.substring(10, key.length() - "_cushion".length()));
                    require(color != null, "typed stock cushion prototype");
                    defaults.put(Component.CUSHION_COLOR, color);
                    cushions++;
                }
                items[i] = new ItemFacts(row[2], maxStack, maxDamage, prototypes.bind(defaults));
            }
            require(dyes == DyeColor.values().length && cushions == DyeColor.values().length && items[air].key().equals("minecraft:air")
                    && in.readLine() == null, "item fixture end");
            return new ScalarItemStacks(items, byId, ids, air, hives.beeType(), presentation);
        } catch (IOException | IllegalArgumentException e) {
            throw new IllegalStateException("Pinned scalar item defaults did not load", e);
        }
    }

    private static void addContentsDefaults(String key, Map<Component,Value> defaults) {
        int remainder = switch (key) {
            case "minecraft:mushroom_stew", "minecraft:rabbit_stew", "minecraft:beetroot_soup", "minecraft:suspicious_stew" -> 1029;
            case "minecraft:milk_bucket" -> 1151;
            case "minecraft:potion", "minecraft:honey_bottle" -> 1294;
            default -> -1;
        };
        if (remainder >= 0) defaults.put(Component.USE_REMAINDER,
                new StockItemContents.Template(new Stack(remainder, 1, List.of())));
        switch (key) {
            case "minecraft:crossbow" -> defaults.put(Component.CHARGED_PROJECTILES, StockItemContents.Projectiles.EMPTY);
            case "minecraft:knowledge_book" -> defaults.put(Component.RECIPES, StockItemContents.Recipes.EMPTY);
            case "minecraft:decorated_pot" -> {
                var brick = new Stack(1166, 1, List.of());
                defaults.put(Component.POT_DECORATIONS, new StockItemContents.Pot(brick, brick, brick, brick));
            }
        }
    }

    private static void addOrnamentDefaults(int item, String key, Map<Component,Value> defaults) {
        String material = switch (key) {
            case "minecraft:amethyst_shard" -> "amethyst";
            case "minecraft:iron_ingot" -> "iron";
            case "minecraft:copper_ingot" -> "copper";
            case "minecraft:gold_ingot" -> "gold";
            case "minecraft:netherite_ingot" -> "netherite";
            case "minecraft:lapis_lazuli" -> "lapis";
            case "minecraft:resin_brick" -> "resin";
            case "minecraft:diamond", "minecraft:emerald", "minecraft:redstone", "minecraft:quartz" -> key.substring(10);
            default -> null;
        };
        if (material != null) defaults.put(Component.PROVIDES_TRIM_MATERIAL,
                StockItemOrnaments.Named.parse(StockItemOrnaments.Registry.MATERIAL, material));
        if (item >= 1262 && item <= 1278) defaults.put(Component.MAP_DECORATIONS, StockItemOrnaments.MapMarks.EMPTY);
        if (item >= 1442 && item <= 1457 || key.equals("minecraft:shield"))
            defaults.put(Component.BANNER_PATTERNS, StockItemOrnaments.Banner.EMPTY);
        if (item >= 1520 && item <= 1529) {
            String tag = "minecraft:pattern_item/" + key.substring(10, key.length() - "_banner_pattern".length());
            defaults.put(Component.PROVIDES_BANNER_PATTERNS, new StockItemOrnaments.BannerOptions(
                    new StockItemUseData.References(StockItemUseData.Registry.BANNERS,tag,List.of())));
        }
        if (key.startsWith("minecraft:music_disc_"))
            defaults.put(Component.JUKEBOX_PLAYABLE, StockItemOrnaments.Named.parse(StockItemOrnaments.Registry.SONG, key.substring(21)));
        if (key.equals("minecraft:goat_horn"))
            defaults.put(Component.INSTRUMENT, StockItemOrnaments.Named.parse(StockItemOrnaments.Registry.INSTRUMENT, "ponder_goat_horn"));
    }

    private static void readComponent(BufferedReader in, Component expected, int typeCount, Component[] byId,
                                      Map<Component, Integer> ids) throws IOException {
        var row = fields(in.readLine(), 3);
        require(row[0].equals("C") && row[2].equals(expected.key()), "pinned item component key");
        int id = Integer.parseInt(row[1]);
        require(id >= 0 && id < typeCount && byId[id] == null && !ids.containsKey(expected), "unique scalar component ID");
        byId[id] = expected;
        ids.put(expected, id);
    }

    private static void readExtendedDefaults(int typeCount, Component[] byId, Map<Component, Integer> ids,
                                             boolean[] hasStackDefault, boolean[] waxed) throws IOException {
        var input = ScalarItemStacks.class.getResourceAsStream(STOCK_LIMITS);
        try (var in = new BufferedReader(new InputStreamReader(Objects.requireNonNull(input, STOCK_LIMITS), StandardCharsets.UTF_8))) {
            var header = fields(in.readLine(), 4);
            require(header[0].equals("R") && header[1].equals("26.4.1")
                    && Integer.parseInt(header[2]) == waxed.length
                    && Integer.parseInt(header[3]) == typeCount, "extended stock item fixture version");
            for (var c : Component.values()) {
                if (c.extendedOnly && !c.structured()) readComponent(in, c, typeCount, byId, ids);
            }
            for (String row; (row = in.readLine()) != null;) {
                var field = fields(row, 2);
                int item = Integer.parseInt(field[1]);
                require(item >= 0 && item < waxed.length, "extended item prototype ID");
                if (field[0].equals("N")) {
                    require(hasStackDefault[item], "unique absent stack size prototype");
                    hasStackDefault[item] = false;
                } else {
                    require(field[0].equals("W") && !waxed[item], "unique waxed prototype");
                    waxed[item] = true;
                }
            }
        }
    }

    private record Presentation(ItemName name, ItemModel model, ItemRarity rarity, BreakSound sound) {}
    private record PresentationRegistry(List<String> sounds, Map<String,Integer> ids, List<Presentation> defaults) {}

    private static PresentationRegistry readPresentationDefaults(int items, int typeCount, Component[] byId,
                                                                 Map<Component,Integer> ids) throws IOException {
        var input = ScalarItemStacks.class.getResourceAsStream(STOCK_PRESENTATION);
        try (var in = new BufferedReader(new InputStreamReader(Objects.requireNonNull(input, STOCK_PRESENTATION), StandardCharsets.UTF_8))) {
            var header = fields(in.readLine(), 5);
            int soundCount = Integer.parseInt(header[4]);
            require(header[0].equals("R") && header[1].equals("26.4.1") && Integer.parseInt(header[2]) == items
                    && Integer.parseInt(header[3]) == typeCount && soundCount == 2049, "stock presentation fixture version");
            for (var key : List.of(Component.ITEM_NAME, Component.ITEM_MODEL, Component.RARITY, Component.BREAK_SOUND,
                    Component.DYE, Component.DYED_COLOR, Component.BASE_COLOR, Component.MAP_ID))
                readComponent(in, key, typeCount, byId, ids);
            for (var key : Component.values()) if (key != Component.CREATIVE_SLOT_LOCK && (key.wireOnly() || key.variant() != null || key.modelData() || key.brewData() || key.tuning() || key.utility() || key.ornament() || key.stockContents() || key.attributeData() || key.signText() || key.effectsData() || key.useData() || key.equipmentData() || key.combatData() || key.worldData() || key.blockFilter())) readComponent(in, key, typeCount, byId, ids);
            var sounds = new ArrayList<String>(soundCount);
            var soundIds = new LinkedHashMap<String,Integer>();
            for (int i = 0; i < soundCount; i++) {
                var f = fields(in.readLine(), 3);
                require(f[0].equals("S") && Integer.parseInt(f[1]) == i && stockModelId(f[2])
                        && soundIds.putIfAbsent(f[2],i) == null, "dense stock sound entry");
                sounds.add(f[2]);
            }
            var defaults = new ArrayList<Presentation>(items);
            for (int i = 0; i < items; i++) {
                var f = fields(in.readLine(), 7);
                require(f[0].equals("D") && Integer.parseInt(f[1]) == i
                        && (f[4].equals("translate") || f[4].equals("literal")), "dense stock presentation default");
                var name = new ItemName(f[5], f[4].equals("translate"));
                var rarity = ItemRarity.fromSaved(f[2]);
                var sound = soundIds.get(f[6]);
                require(itemNameAllowed(name) && stockModelId(f[3]) && rarity != null && sound != null, "typed item presentation");
                defaults.add(new Presentation(name, new ItemModel(f[3]), rarity, new BreakSound(sound)));
            }
            require(in.readLine() == null, "stock presentation fixture end");
            return new PresentationRegistry(List.copyOf(sounds), Map.copyOf(soundIds), List.copyOf(defaults));
        }
    }

    private static boolean[] readBookDefaults(int items, int typeCount, Component[] byId, Map<Component, Integer> ids)
            throws IOException {
        var input = ScalarItemStacks.class.getResourceAsStream(STOCK_BOOK);
        try (var in = new BufferedReader(new InputStreamReader(Objects.requireNonNull(input, STOCK_BOOK), StandardCharsets.UTF_8))) {
            var header = fields(in.readLine(), 4);
            require(header[0].equals("R") && header[1].equals("26.4.1") && Integer.parseInt(header[2]) == items
                    && Integer.parseInt(header[3]) == typeCount, "stock book fixture version");
            readComponent(in, Component.WRITABLE_BOOK, typeCount, byId, ids);
            readComponent(in, Component.WRITTEN_BOOK, typeCount, byId, ids);
            var defaults = new boolean[items];
            for (String row; (row = in.readLine()) != null;) {
                var f = fields(row, 2);
                int item = Integer.parseInt(f[1]);
                require(f[0].equals("E") && item >= 0 && item < items && !defaults[item], "unique writable book default");
                defaults[item] = true;
            }
            return defaults;
        }
    }

    private record HiveDefaults(int beeType, boolean[] defaults) {}

    private static HiveDefaults readHiveDefaults(int items, int typeCount, Component[] byId, Map<Component, Integer> ids)
            throws IOException {
        var input = ScalarItemStacks.class.getResourceAsStream(STOCK_HIVE);
        try (var in = new BufferedReader(new InputStreamReader(Objects.requireNonNull(input, STOCK_HIVE), StandardCharsets.UTF_8))) {
            var header = fields(in.readLine(), 4);
            require(header[0].equals("R") && header[1].equals("26.4.1") && Integer.parseInt(header[2]) == items
                    && Integer.parseInt(header[3]) == typeCount, "stock hive fixture version");
            readComponent(in, Component.BEES, typeCount, byId, ids);
            var bee = fields(in.readLine(), 4);
            int entities = Integer.parseInt(bee[1]), beeType = Integer.parseInt(bee[2]);
            require(bee[0].equals("B") && bee[3].equals("minecraft:bee") && entities == 163
                    && beeType >= 0 && beeType < entities, "pinned bee registry id");
            var defaults = new boolean[items];
            for (String row; (row = in.readLine()) != null;) {
                var f = fields(row, 2);
                int item = Integer.parseInt(f[1]);
                require(f[0].equals("E") && item >= 0 && item < items && !defaults[item], "unique stock hive default");
                defaults[item] = true;
            }
            return new HiveDefaults(beeType, defaults);
        }
    }

    private static boolean[] readPotionDefaults(int items, int typeCount, Component[] byId, Map<Component, Integer> ids)
            throws IOException {
        var input = ScalarItemStacks.class.getResourceAsStream(STOCK_POTION);
        try (var in = new BufferedReader(new InputStreamReader(Objects.requireNonNull(input, STOCK_POTION), StandardCharsets.UTF_8))) {
            var header = fields(in.readLine(), 4);
            require(header[0].equals("R") && header[1].equals("26.4.1") && Integer.parseInt(header[2]) == items
                    && Integer.parseInt(header[3]) == typeCount, "stock potion fixture version");
            readComponent(in, Component.POTION_CONTENTS, typeCount, byId, ids);
            var defaults = new boolean[items];
            for (String row; (row = in.readLine()) != null;) {
                var f = fields(row, 2);
                int item = Integer.parseInt(f[1]);
                require(f[0].equals("E") && item >= 0 && item < items && !defaults[item], "unique stock potion default");
                defaults[item] = true;
            }
            return defaults;
        }
    }

    private static FoodValue[] readFoodDefaults(int items, int typeCount, Component[] byId, Map<Component, Integer> ids)
            throws IOException {
        var input = ScalarItemStacks.class.getResourceAsStream(STOCK_FOOD);
        try (var in = new BufferedReader(new InputStreamReader(Objects.requireNonNull(input, STOCK_FOOD), StandardCharsets.UTF_8))) {
            var header = fields(in.readLine(), 4);
            require(header[0].equals("R") && header[1].equals("26.4.1") && Integer.parseInt(header[2]) == items
                    && Integer.parseInt(header[3]) == typeCount, "stock food fixture version");
            readComponent(in, Component.FOOD, typeCount, byId, ids);
            var defaults = new FoodValue[items];
            for (String row; (row = in.readLine()) != null;) {
                var f = fields(row, 5);
                int item = Integer.parseInt(f[1]);
                require(f[0].equals("D") && item >= 0 && item < items && defaults[item] == null
                        && (f[4].equals("true") || f[4].equals("false")), "unique stock food default");
                var food = new FoodValue(Integer.parseInt(f[2]), Float.intBitsToFloat(Integer.parseUnsignedInt(f[3])),
                        Boolean.parseBoolean(f[4]));
                require(valid(Component.FOOD, food), "typed stock food default");
                defaults[item] = food;
            }
            return defaults;
        }
    }

    private static boolean[] readLiteralDefaults(int items, int typeCount, Component[] byId, Map<Component, Integer> ids)
            throws IOException {
        var stream = ScalarItemStacks.class.getResourceAsStream(STOCK_LITERAL);
        try (var in = new BufferedReader(new InputStreamReader(Objects.requireNonNull(stream, STOCK_LITERAL), StandardCharsets.UTF_8))) {
            var header = fields(in.readLine(), 4);
            require(header[0].equals("R") && header[1].equals("26.4.1") && Integer.parseInt(header[2]) == items
                    && Integer.parseInt(header[3]) == typeCount, "stock literal item registry counts");
            readComponent(in, Component.CUSTOM_NAME, typeCount, byId, ids);
            readComponent(in, Component.LORE, typeCount, byId, ids);
            var lore = new boolean[items];
            java.util.Arrays.fill(lore, true);
            for (String row; (row = in.readLine()) != null;) {
                var markers = fields(row, 2);
                int id = Integer.parseInt(markers[1]);
                require(markers[0].equals("N") && id >= 0 && id < items && lore[id], "stock absent lore prototype");
                lore[id] = false;
            }
            return lore;
        }
    }

    private static Value readDefault(Component c, String s) {
        if (s.equals("-")) return null;
        return switch (c) {
            case DAMAGE, REPAIR_COST, MAX_STACK_SIZE, MAX_DAMAGE -> new NumberValue(Integer.parseInt(s));
            case UNBREAKABLE, WAXED -> {
                require(s.equals("unit"), "unit item default");
                yield UnitValue.INSTANCE;
            }
            case GLINT_OVERRIDE -> {
                require(s.equals("true") || s.equals("false"), "boolean item default");
                yield new FlagValue(Boolean.parseBoolean(s));
            }
            default -> throw new IllegalArgumentException("not a scalar default column");
        };
    }

    private static String[] fields(String line, int width) {
        require(line != null, "complete registry fixture");
        var fields = line.split("\t", -1);
        require(fields.length == width, "registry fixture fields");
        return fields;
    }

    private static void require(boolean valid, String why) {
        if (!valid) throw new IllegalArgumentException(why);
    }
}
