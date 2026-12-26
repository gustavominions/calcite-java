package calcite.wire;

import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.DyeColor;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.HashMap;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Objects;
import java.util.Set;

/** Pinned, passive ornament holders and map markers. */
public final class StockItemOrnaments {
    public static final int LIMIT = 32, ID_LIMIT = 256;
    private static final Limits MAP_WIRE = new Limits(2, 5 * LIMIT, 16 << 10, LIMIT);

    private StockItemOrnaments() {}

    public enum Registry {
        MATERIAL, PATTERN, INSTRUMENT, SONG, BANNER
    }
    private static List<String> names(Registry registry) {
        return switch (registry) {
            case MATERIAL -> List.of("amethyst", "copper", "diamond", "emerald", "gold", "iron", "lapis",
                    "netherite", "quartz", "redstone", "resin");
            case PATTERN -> List.of("bolt", "coast", "dune", "eye", "flow", "host", "raiser", "rib", "sentry",
                    "shaper", "silence", "snout", "spire", "tide", "vex", "ward", "wayfinder", "wild");
            case INSTRUMENT -> List.of("admire_goat_horn", "call_goat_horn", "dream_goat_horn", "feel_goat_horn",
                    "ponder_goat_horn", "seek_goat_horn", "sing_goat_horn", "yearn_goat_horn");
            case SONG -> List.of("11", "13", "5", "blocks", "bounce", "cat", "chirp", "creator",
                    "creator_music_box", "far", "flurry", "lava_chicken", "mall", "mellohi", "otherside",
                    "pigstep", "precipice", "relic", "stal", "strad", "tears", "wait", "ward");
            case BANNER -> List.of("base", "border", "bricks", "circle", "creeper", "cross", "curly_border",
                    "diagonal_left", "diagonal_right", "diagonal_up_left", "diagonal_up_right", "flow", "flower",
                    "globe", "gradient", "gradient_up", "guster", "half_horizontal", "half_horizontal_bottom",
                    "half_vertical", "half_vertical_right", "mojang", "piglin", "rhombus", "skull",
                    "small_stripes", "square_bottom_left", "square_bottom_right", "square_top_left",
                    "square_top_right", "straight_cross", "stripe_bottom", "stripe_center", "stripe_downleft",
                    "stripe_downright", "stripe_left", "stripe_middle", "stripe_right", "stripe_top",
                    "triangle_bottom", "triangle_top", "triangles_bottom", "triangles_top");
        };
    }
    public sealed interface Entry extends ScalarItemStacks.Value permits Named, Material, Pattern, Instrument, BannerPattern {
        Registry registry();
        Tag saved();
    }
    public record Named(Registry registry, int index) implements Entry {
        public Named {
            if (index < 0 || index >= names(registry).size()) throw new IllegalArgumentException("unknown stock holder");
        }
        public static Named parse(Registry registry, String key) {
            if (key == null) return null;
            if (key.startsWith("minecraft:")) key = key.substring(10);
            int index = names(registry).indexOf(key);
            return index < 0 ? null : new Named(registry, index);
        }
        public String name() { return "minecraft:" + names(registry).get(index); }
        public Tag saved() { return new StringTag(name()); }
    }
    public record Material(String palette, StockItemLabel description) implements Entry {
        public Material { requireId(palette); Objects.requireNonNull(description); }
        public Registry registry() { return Registry.MATERIAL; }
        public Tag saved() { return compound("palette_id", new StringTag(palette), "description", description.saved()); }
    }
    public record Pattern(String asset, StockItemLabel description, boolean decal) implements Entry {
        public Pattern { requireId(asset); Objects.requireNonNull(description); }
        public Registry registry() { return Registry.PATTERN; }
        public Tag saved() {
            return compound("asset_id", new StringTag(asset), "description", description.saved(), "decal", flag(decal));
        }
    }
    public record Instrument(String sound, float duration, float range, int durabilityDamage, StockItemLabel description,
                             boolean inlineSound, Float soundRange) implements Entry {
        public Instrument(String sound,float duration,float range,int durabilityDamage,StockItemLabel description) {
            this(sound,duration,range,durabilityDamage,description,false,null);
        }
        public Instrument {
            requireId(sound);
            if (!(duration >= 0 && Float.isFinite(duration) && range > 0 && Float.isFinite(range) && durabilityDamage >= 0)
                    || !inlineSound && soundRange != null)
                throw new IllegalArgumentException("stock instrument values outside bounds");
            Objects.requireNonNull(description);
        }
        public Registry registry() { return Registry.INSTRUMENT; }
        public Tag saved() {
            var fields = new HashMap<String,Tag>();
            fields.put("sound_event", !inlineSound ? new StringTag(sound)
                    : soundRange == null ? compound("sound_id",new StringTag(sound))
                    : compound("sound_id",new StringTag(sound),"range",new FloatTag(soundRange==0f?0f:soundRange)));
            fields.put("use_duration", new FloatTag(duration));
            fields.put("range", new FloatTag(range));
            if (durabilityDamage != 0) fields.put("durability_damage", new IntTag(durabilityDamage));
            fields.put("description", description.saved());
            return new CompoundTag(fields);
        }
    }
    public record BannerPattern(String asset, String translationKey) implements Entry {
        public BannerPattern {
            requireId(asset);
            if (translationKey.length() > ID_LIMIT || !ScalarItemStacks.stockModelId("minecraft:" + translationKey))
                throw new IllegalArgumentException("invalid stock banner label");
        }
        public Registry registry() { return Registry.BANNER; }
        public Tag saved() { return compound("asset_id", new StringTag(asset), "translation_key", new StringTag(translationKey)); }
    }
    public record Trim(Entry material, Entry pattern) implements ScalarItemStacks.Value {
        public Trim { require(material, Registry.MATERIAL); require(pattern, Registry.PATTERN); }
        public CompoundTag saved() { return compound("material", material.saved(), "pattern", pattern.saved()); }
    }
    public record Layer(Entry pattern, DyeColor color) {
        public Layer { require(pattern, Registry.BANNER); Objects.requireNonNull(color); }
        public CompoundTag saved() { return compound("pattern", pattern.saved(), "color", new StringTag(color.saved())); }
    }
    public record BannerOptions(StockItemUseData.References patterns) implements ScalarItemStacks.Value {
        public BannerOptions {
            if (patterns.registry() != StockItemUseData.Registry.BANNERS)
                throw new IllegalArgumentException("stock banner options require a pattern holder set");
        }
        public Tag saved() { return patterns.saved(); }
    }

    public record Banner(List<Layer> layers) implements ScalarItemStacks.Value {
        public static final Banner EMPTY = new Banner(List.of());
        public Banner {
            layers = List.copyOf(layers);
            if (layers.size() > LIMIT) throw new IllegalArgumentException("too many stock banner layers");
        }
        public boolean namedLayers() {
            return layers.stream().allMatch(layer -> layer.pattern() instanceof Named);
        }
        public ListTag saved() {
            return new ListTag(layers.isEmpty() ? 0 : 10, layers.stream().map(x -> (Tag)x.saved()).toList());
        }
    }

    private static final List<String> MARK_TYPES = List.of(
            "player", "frame", "red_marker", "blue_marker", "target_x", "target_point", "player_off_map",
            "player_off_limits", "mansion", "monument", "banner_white", "banner_orange", "banner_magenta",
            "banner_light_blue", "banner_yellow", "banner_lime", "banner_pink", "banner_gray",
            "banner_light_gray", "banner_cyan", "banner_purple", "banner_blue", "banner_brown", "banner_green",
            "banner_red", "banner_black", "red_x", "village_desert", "village_plains", "village_savanna",
            "village_snowy", "village_taiga", "jungle_temple", "swamp_hut", "trial_chambers", "abandoned_camp",
            "ancient_city", "desert_pyramid", "mineshaft", "ocean_ruin_warm"
    );

    public static boolean mapMarkType(String type) {
        return mapMarkTypeId(type)>=0;
    }
    /** Exact stock map_decoration_type ordinal. Custom registries aren't admitted here. */
    public static int mapMarkTypeId(String type) {
        return type.startsWith("minecraft:")?MARK_TYPES.indexOf(type.substring(10)):-1;
    }
    public record Mark(String type, double x, double z, float rotation) {
        public Mark {
            if (!mapMarkType(type) || !Double.isFinite(x) || !Double.isFinite(z) || !Float.isFinite(rotation))
                throw new IllegalArgumentException("invalid stock map symbol");
        }
        public CompoundTag saved() {
            return compound("type", new StringTag(type), "x", new DoubleTag(x), "z", new DoubleTag(z), "rotation", new FloatTag(rotation));
        }
    }
    public record MapMarks(Map<String,Mark> marks) implements ScalarItemStacks.Value {
        public static final MapMarks EMPTY = new MapMarks(Map.of());
        public MapMarks {
            if (marks.size() > LIMIT) throw new IllegalArgumentException("too many stock map symbols");
            var copy = new HashMap<String,Mark>();
            marks.forEach((name, mark) -> {
                if (!ScalarItemStacks.itemLiteralAllowed(name)) throw new IllegalArgumentException("invalid stock map symbol label");
                copy.put(name, Objects.requireNonNull(mark));
            });
            marks = Collections.unmodifiableMap(copy);
        }
        public CompoundTag saved() {
            var out = new HashMap<String,Tag>();
            marks.forEach((name, mark) -> out.put(name, mark.saved()));
            return new CompoundTag(out);
        }
        static MapMarks read(PacketReader r) throws ProtocolException {
            Tag raw;
            try {raw=NbtCodec.readNetwork(r,MAP_WIRE);}
            catch(IOException invalid){throw StockItemWireDiagnostic.nbtFailure(invalid);}
            try {
                if (raw instanceof CompoundTag map) {
                    var out = new HashMap<String,Mark>();
                    for (var e : map.children().entrySet()) {
                        if (!(e.getValue() instanceof CompoundTag point)) throw new IllegalArgumentException();
                        var fields = point.children();
                        if (!(fields.get("type") instanceof StringTag type && fields.get("x") instanceof DoubleTag x
                                && fields.get("z") instanceof DoubleTag z && fields.get("rotation") instanceof FloatTag rotation))
                            throw new IllegalArgumentException();
                        out.put(e.getKey(), new Mark(type.value(), x.value(), z.value(), rotation.value()));
                    }
                    return new MapMarks(out);
                }
            } catch (IllegalArgumentException invalid) { }
            throw new ProtocolException("unsupported stock map decoration payload");
        }
        void write(PacketWriter w) throws ProtocolException {
            try { w.raw(NbtCodec.writeNetwork(saved())); }
            catch (IOException invalid) { throw new ProtocolException("cannot write stock map decorations"); }
        }
    }

    static Entry readEntry(ScalarItemStacks items, PacketReader r, Registry registry) throws ProtocolException {
        int id = r.count(names(registry).size());
        if (id != 0) return new Named(registry, id - 1);
        try {
            return switch (registry) {
                case MATERIAL -> new Material(r.string(ID_LIMIT), StockItemLabel.read(r));
                case PATTERN -> new Pattern(r.string(ID_LIMIT), StockItemLabel.read(r), r.bool());
                case INSTRUMENT -> {
                    int index = r.varInt();
                    if (index < 0) throw new ProtocolException("invalid stock instrument sound holder");
                    boolean inline = index == 0;
                    String sound = inline ? ConfigurationPackets.id(r.string(ID_LIMIT)) : items.stockBreakSoundName(index - 1);
                    Float fixedRange = inline && r.bool() ? r.f32() : null;
                    yield new Instrument(sound, r.f32(), r.f32(), r.varInt(), StockItemLabel.read(r), inline, fixedRange);
                }
                case BANNER -> new BannerPattern(r.string(ID_LIMIT), r.string(ID_LIMIT));
                case SONG -> throw new ProtocolException("only named stock songs are projected");
            };
        } catch (IllegalArgumentException | IndexOutOfBoundsException invalid) {
            throw new ProtocolException("invalid stock ornament holder");
        }
    }

    static void writeEntry(ScalarItemStacks items, PacketWriter w, Entry entry) throws ProtocolException {
        if (entry instanceof Named named) {
            w.varInt(named.index() + 1);
            return;
        }
        w.varInt(0);
        switch (entry) {
            case Material m -> { w.string(m.palette(), ID_LIMIT); m.description().write(w); }
            case Pattern p -> { w.string(p.asset(), ID_LIMIT); p.description().write(w); w.bool(p.decal()); }
            case Instrument i -> {
                if(i.inlineSound()) {
                    Float range=i.soundRange();
                    w.varInt(0).string(i.sound(),ID_LIMIT).bool(range!=null);
                    if(range!=null)w.f32(range);
                } else {
                    int sound=items.stockSoundId(i.sound());
                    if(sound<0)throw new ProtocolException("unknown stock instrument sound");
                    w.varInt(sound+1);
                }
                w.f32(i.duration()).f32(i.range()).varInt(i.durabilityDamage());
                i.description().write(w);
            }
            case BannerPattern b -> w.string(b.asset(), ID_LIMIT).string(b.translationKey(), ID_LIMIT);
            case Named ignored -> throw new IllegalStateException();
        }
    }

    private static void requireId(String id) {
        if (!ScalarItemStacks.stockModelId(id)) throw new IllegalArgumentException("invalid stock ornament ID");
    }
    private static void require(Entry entry, Registry registry) {
        if (entry.registry() != registry) throw new IllegalArgumentException("wrong stock ornament registry");
    }
    private static CompoundTag compound(Object... pairs) {
        var fields = new HashMap<String,Tag>();
        for (int i = 0; i < pairs.length; i += 2) fields.put((String)pairs[i], (Tag)pairs[i + 1]);
        return new CompoundTag(fields);
    }
    private static ByteTag flag(boolean value) { return new ByteTag((byte)(value ? 1 : 0)); }
}
