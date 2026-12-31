package calcite.world;

import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.ByteArrayTag;
import calcite.wire.NbtCodec.ByteTag;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.DoubleTag;
import calcite.wire.NbtCodec.FloatTag;
import calcite.wire.NbtCodec.IntArrayTag;
import calcite.wire.NbtCodec.IntTag;
import calcite.wire.NbtCodec.ListTag;
import calcite.wire.NbtCodec.LongArrayTag;
import calcite.wire.NbtCodec.LongTag;
import calcite.wire.NbtCodec.ShortTag;
import calcite.wire.NbtCodec.StringTag;
import calcite.wire.NbtCodec.Tag;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** Primary world metadata in 26.4.1, separate from migrated dimension data and world locking. */
public record LevelData(String name, int gameType, Difficulty difficulty, boolean allowCommands, long time,
                        Spawn spawn, boolean initialized, List<String> brands, boolean modded,
                        List<String> removedFeatures, List<Integer> versionHistory, Optional<UUID> player,
                        Optional<DataPacks> packs, int features) {
    public static final int FORMAT = 19133, MCREGION_FORMAT = 19132, VANILLA_FEATURES = 1;
    private static final List<String> FEATURE_ORDER = List.of(
            "vanilla", "trade_rebalance", "redstone_experiments", "minecart_improvements");
    private static final List<String> DIFFICULTIES = List.of("peaceful", "easy", "normal", "hard");
    private static final Spawn DEFAULT_SPAWN = new Spawn("minecraft:overworld", new BlockPos(0, 0, 0), 0F, 0F);
    private static final Difficulty DEFAULT_DIFFICULTY = new Difficulty("normal", false, false);

    public record Difficulty(String name, boolean hardcore, boolean locked) {
        public Difficulty {
            if (!DIFFICULTIES.contains(name)) throw new IllegalArgumentException("unsupported world difficulty");
        }
    }
    public record Spawn(String dimension, BlockPos pos, float yaw, float pitch) {
        public Spawn {
            Objects.requireNonNull(pos, "position");
            String id = qualify(dimension);
            if (id == null || !(yaw >= -180F && yaw <= 180F && pitch >= -90F && pitch <= 90F)) {
                throw new IllegalArgumentException("invalid world spawn");
            }
            dimension = id;
            yaw = positiveZero(yaw);
            pitch = positiveZero(pitch);
        }
    }
    public record DataPacks(List<String> enabled, List<String> disabled) {
        public DataPacks { enabled = List.copyOf(enabled); disabled = List.copyOf(disabled); }
    }

    public LevelData {
        Objects.requireNonNull(name, "world name");
        Objects.requireNonNull(difficulty, "difficulty");
        Objects.requireNonNull(spawn, "spawn");
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(packs, "packs");
        if (gameType < 0 || gameType > 3 || (features & ~15) != 0) {
            throw new IllegalArgumentException("invalid game mode or world feature bits");
        }
        brands = List.copyOf(brands);
        removedFeatures = List.copyOf(removedFeatures);
        versionHistory = List.copyOf(versionHistory);
    }

    public static LevelData parse(CompoundTag data) {
        return parseValues(((SnbtText.Compound)fromTag(data)).entries());
    }

    /** Native LevelData.parse reads only its selected fields of the
     * already-decoded current level. Keep the general-purpose SNBT bridge
     * for existing migration/recovery callers; ordinary clock publication
     * can read these exact typed values without rebuilding opaque subtrees. */
    static LevelData parseCurrentOrdinary(CompoundTag source){
        var data=source.children();
        int game=typedInt(data.get("GameType"),0);if(game<0||game>3)game=0;
        var removed=new HashSet<String>();removed.addAll(typedStrings(data.get("removed_features"),false));
        var brands=List.copyOf(new LinkedHashSet<>(typedStrings(data.get("ServerBrands"),false)));
        var history=typedInts(data.get("version_history"),-1);
        var versions=new ArrayList<Integer>(history==null?0:history.length);
        if(history!=null)for(int version:history)versions.add(version);
        var player=typedInts(data.get("singleplayer_uuid"),null);
        var playerId=player!=null&&player.length==4
                ?Optional.of(new UUID(join(player[0],player[1]),join(player[2],player[3]))):Optional.<UUID>empty();
        var time=ChunkSidecarNbt.number(data.get("Time"));
        return new LevelData(typedText(data.get("LevelName"),""),game,typedDifficulty(data.get("difficulty_settings")),
                typedBool(data.get("allowCommands"),game==1),time==null?0L:time.longValue(),typedSpawn(data.get("spawn")),
                typedBool(data.get("initialized"),true),brands,typedBool(data.get("WasModded"),false),
                List.copyOf(removed),versions,playerId,typedPacks(data.get("DataPacks")),typedFeatures(data.get("enabled_features")));
    }
    private static String typedText(Tag tag,String fallback){return tag instanceof StringTag s?s.value():fallback;}
    private static int typedInt(Tag tag,int fallback){var n=ChunkSidecarNbt.number(tag);return n==null?fallback:n.intValue();}
    private static boolean typedBool(Tag tag,boolean fallback){var n=ChunkSidecarNbt.number(tag);return n==null?fallback:n.doubleValue()!=0;}
    private static Difficulty typedDifficulty(Tag tag){
        if(!(tag instanceof CompoundTag c))return DEFAULT_DIFFICULTY;
        var m=c.children();String name=typedText(m.get("difficulty"),"");
        var hardcore=ChunkSidecarNbt.number(m.get("hardcore"));var locked=ChunkSidecarNbt.number(m.get("locked"));
        return DIFFICULTIES.contains(name)&&hardcore!=null&&locked!=null
                ?new Difficulty(name,hardcore.doubleValue()!=0,locked.doubleValue()!=0):DEFAULT_DIFFICULTY;
    }
    private static Spawn typedSpawn(Tag tag){
        if(!(tag instanceof CompoundTag c))return DEFAULT_SPAWN;
        var m=c.children();String dim=qualify(typedText(m.get("dimension"),null));
        var pos=typedInts(m.get("pos"),null);var yaw=ChunkSidecarNbt.number(m.get("yaw"));var pitch=ChunkSidecarNbt.number(m.get("pitch"));
        if(dim==null||pos==null||pos.length!=3||yaw==null||pitch==null)return DEFAULT_SPAWN;
        try{return new Spawn(dim,new BlockPos(pos[0],pos[1],pos[2]),yaw.floatValue(),pitch.floatValue());}
        catch(IllegalArgumentException invalid){return DEFAULT_SPAWN;}
    }
    private static Optional<DataPacks> typedPacks(Tag tag){
        if(!(tag instanceof CompoundTag c))return Optional.empty();
        var enabled=typedStrings(c.children().get("Enabled"),true);var disabled=typedStrings(c.children().get("Disabled"),true);
        return enabled!=null&&disabled!=null?Optional.of(new DataPacks(enabled,disabled)):Optional.empty();
    }
    private static int typedFeatures(Tag tag){
        var names=typedStrings(tag,true);if(names==null)return VANILLA_FEATURES;
        int bits=0;
        for(String name:names){
            String id=qualify(name);if(id==null||!id.startsWith("minecraft:"))return VANILLA_FEATURES;
            int index=FEATURE_ORDER.indexOf(id.substring(10));if(index<0)return VANILLA_FEATURES;
            bits|=1<<index;
        }
        return bits;
    }
    private static List<String> typedStrings(Tag tag,boolean strict){
        if(tag instanceof ListTag list){
            var out=new ArrayList<String>();
            for(int i=0;i<list.elements().size();i++){
                if(ChunkSidecarNbt.item(list,i) instanceof StringTag text)out.add(text.value());
                else if(strict)return null;
            }
            return out;
        }
        if(!strict)return List.of();
        if(tag instanceof ByteArrayTag b&&b.length()==0||tag instanceof IntArrayTag i&&i.length()==0
                ||tag instanceof LongArrayTag l&&l.length()==0)return List.of();
        return null;
    }
    private static int[] typedInts(Tag tag,Integer fallback){
        if(tag instanceof IntArrayTag a)return a.value();
        if(tag instanceof ByteArrayTag a){var out=new int[a.length()];for(int i=0;i<out.length;i++)out[i]=a.get(i);return out;}
        if(tag instanceof LongArrayTag a){var out=new int[a.length()];for(int i=0;i<out.length;i++)out[i]=(int)a.get(i);return out;}
        if(!(tag instanceof ListTag list))return null;
        var out=new int[list.elements().size()];
        for(int i=0;i<out.length;i++){
            var number=ChunkSidecarNbt.number(ChunkSidecarNbt.item(list,i));
            if(number==null&&fallback==null)return null;out[i]=number==null?fallback:number.intValue();
        }
        return out;
    }

    static LevelData parseSnbt(String data) {
        return parseValues(SnbtText.compound(data).entries());
    }

    private static LevelData parseValues(Map<String, SnbtText.Value> data) {
        int game = integer(data.get("GameType"), 0);
        if (game < 0 || game > 3) game = 0;
        // Calcite follows Java HashSet iteration for obsolete flags and insertion for the brands.
        var removed = new HashSet<String>();
        removed.addAll(filteredStrings(data.get("removed_features")));
        var brands = List.copyOf(new LinkedHashSet<>(filteredStrings(data.get("ServerBrands"))));
        var history = history(data.get("version_history"));
        int[] player = integers(data.get("singleplayer_uuid"), null);
        var playerId = player != null && player.length == 4
                ? Optional.of(new UUID(join(player[0], player[1]), join(player[2], player[3])))
                : Optional.<UUID>empty();
        return new LevelData(textOr(data.get("LevelName"), ""), game, difficulty(data.get("difficulty_settings")),
                booleanOr(data.get("allowCommands"), game == 1), longOr(data.get("Time"), 0L),
                spawn(data.get("spawn")), booleanOr(data.get("initialized"), true), brands,
                booleanOr(data.get("WasModded"), false), List.copyOf(removed), history, playerId,
                dataPacks(data.get("DataPacks")), features(data.get("enabled_features")));
    }

    LevelData withTime(long gameTime) {
        return new LevelData(name, gameType, difficulty, allowCommands, gameTime, spawn, initialized,
                brands, modded, removedFeatures, versionHistory, player, packs, features);
    }

    LevelData initializedAt(Spawn position) {
        return new LevelData(name, gameType, difficulty, allowCommands, time, position, true,
                brands, modded, removedFeatures, versionHistory, player, packs, features);
    }

    /** Canonical write of the Data compound; LastPlayed comes from the caller, not an ambient clock. */
    public CompoundTag write(long lastPlayed) {
        // Insertion order before HashMap bucket iteration is observable in file bytes.
        var tags = new HashMap<String, Tag>();
        tags.put("ServerBrands", stringsTag(brands));
        tags.put("WasModded", flag(modded));
        if (!removedFeatures.isEmpty()) tags.put("removed_features", stringsTag(removedFeatures));
        tags.put("Version", currentVersionTag(null));
        tags.put("version_history", historyTag(versionHistory));
        tags.put("DataVersion", new IntTag(MinecraftProtocol.DATA_VERSION));
        tags.put("GameType", new IntTag(gameType));

        var pos = new HashMap<String, Tag>();
        pos.put("dimension", new StringTag(spawn.dimension()));
        pos.put("pos", new IntArrayTag(new int[]{spawn.pos().x(), spawn.pos().y(), spawn.pos().z()}));
        pos.put("yaw", new FloatTag(spawn.yaw()));
        pos.put("pitch", new FloatTag(spawn.pitch()));
        tags.put("spawn", new CompoundTag(pos));
        tags.put("Time", new LongTag(time));
        tags.put("LastPlayed", new LongTag(lastPlayed));
        tags.put("LevelName", new StringTag(name));
        tags.put("version", new IntTag(FORMAT));
        tags.put("allowCommands", flag(allowCommands));
        tags.put("initialized", flag(initialized));

        tags.put("difficulty_settings", difficultyTag(null,difficulty));

        player.ifPresent(id -> tags.put("singleplayer_uuid", new IntArrayTag(new int[]{
                (int)(id.getMostSignificantBits() >>> 32), (int)id.getMostSignificantBits(),
                (int)(id.getLeastSignificantBits() >>> 32), (int)id.getLeastSignificantBits()})));
        packs.ifPresent(value -> {
            var packTags = new HashMap<String, Tag>();
            packTags.put("Enabled", stringsTag(value.enabled()));
            packTags.put("Disabled", stringsTag(value.disabled()));
            tags.put("DataPacks", new CompoundTag(packTags));
        });
        if (features != VANILLA_FEATURES) {
            var names = new HashSet<IdentifierKey>();
            for (int i = 0; i < FEATURE_ORDER.size(); i++) {
                if ((features & (1 << i)) != 0) names.add(new IdentifierKey("minecraft", FEATURE_ORDER.get(i)));
            }
            var encoded = new ArrayList<String>();
            for (var key : names) encoded.add(key.namespace() + ":" + key.path());
            tags.put("enabled_features", stringsTag(encoded));
        }
        return new CompoundTag(tags);
    }

    /** Preserve fields belonging to other readers when updating an existing level. */
    CompoundTag writePreserving(CompoundTag previous,long lastPlayed) {
        var updated=write(lastPlayed);
        var fields=new LinkedHashMap<>(previous.children());
        for (String key:List.of("removed_features","singleplayer_uuid","DataPacks","enabled_features"))
            if (!updated.children().containsKey(key)) fields.remove(key);
        updated.children().forEach((key,value)->{
            if (value instanceof CompoundTag replacement && fields.get(key) instanceof CompoundTag old) {
                var nested=new LinkedHashMap<>(old.children());
                nested.putAll(replacement.children());
                fields.put(key,new CompoundTag(nested));
            } else fields.put(key,value);
        });
        return new CompoundTag(fields);
    }

    public static int dataVersion(CompoundTag data) {
        return integer(fromTagOrNull(data.children().get("DataVersion")), -1);
    }

    /** Preconditions for editing an already current world, not a substitute for its data fixer. */
    public static void requireCurrent(CompoundTag data) {
        int version = integer(fromTagOrNull(data.children().get("version")), 0);
        if (version == MCREGION_FORMAT) throw new IllegalArgumentException("McRegion requires a prior conversion");
        if (version != FORMAT) throw new IllegalArgumentException("unsupported level format: " + Integer.toHexString(version));
        if (data.children().get("Version") instanceof CompoundTag versionFields
                && versionFields.children().get("Series") instanceof StringTag series
                && !series.value().equals("main")) {
            throw new IllegalArgumentException("world belongs to incompatible version series");
        }
        if (dataVersion(data) != MinecraftProtocol.DATA_VERSION) {
            throw new IllegalArgumentException("world metadata requires a data-version conversion");
        }
    }

    private static Difficulty difficulty(SnbtText.Value value) {
        if (!(value instanceof SnbtText.Compound fields)) return DEFAULT_DIFFICULTY;
        var m = fields.entries();
        String name = textOr(m.get("difficulty"), "");
        var hardcore = number(m.get("hardcore"));
        var locked = number(m.get("locked"));
        return DIFFICULTIES.contains(name) && hardcore != null && locked != null
                ? new Difficulty(name, hardcore.doubleValue() != 0, locked.doubleValue() != 0) : DEFAULT_DIFFICULTY;
    }

    static CompoundTag currentDifficultyTag(Tag saved,String changed) {
        var resolved = difficulty(fromTagOrNull(saved));
        if (changed != null) resolved = new Difficulty(changed,resolved.hardcore(),resolved.locked());
        return difficultyTag(saved,resolved);
    }

    private static CompoundTag difficultyTag(Tag saved,Difficulty settings) {
        Map<String,Tag> fields = saved instanceof CompoundTag prior
                ? new LinkedHashMap<>(prior.children()) : new HashMap<>();
        fields.put("difficulty",new StringTag(settings.name()));
        fields.put("hardcore",flag(settings.hardcore()));
        fields.put("locked",flag(settings.locked()));
        return new CompoundTag(fields);
    }

    private static Spawn spawn(SnbtText.Value value) {
        if (!(value instanceof SnbtText.Compound data)) return DEFAULT_SPAWN;
        var m = data.entries();
        String dim = qualify(textOr(m.get("dimension"), null));
        int[] pos = integers(m.get("pos"), null);
        var yaw = number(m.get("yaw")); var pitch = number(m.get("pitch"));
        if (dim == null || pos == null || pos.length != 3 || yaw == null || pitch == null) return DEFAULT_SPAWN;
        try { return new Spawn(dim, new BlockPos(pos[0], pos[1], pos[2]), yaw.floatValue(), pitch.floatValue()); }
        catch (IllegalArgumentException invalid) { return DEFAULT_SPAWN; }
    }

    private static Optional<DataPacks> dataPacks(SnbtText.Value value) {
        if (!(value instanceof SnbtText.Compound data)) return Optional.empty();
        var enabled = strictStrings(data.entries().get("Enabled"));
        var disabled = strictStrings(data.entries().get("Disabled"));
        return enabled != null && disabled != null ? Optional.of(new DataPacks(enabled, disabled)) : Optional.empty();
    }

    private static int features(SnbtText.Value value) {
        var names = strictStrings(value);
        if (names == null) return VANILLA_FEATURES;
        int bits = 0;
        for (String name : names) {
            String id = qualify(name);
            if (id == null || !id.startsWith("minecraft:")) return VANILLA_FEATURES;
            int index = FEATURE_ORDER.indexOf(id.substring(10));
            if (index < 0) return VANILLA_FEATURES;
            bits |= 1 << index;
        }
        return bits;
    }

    private static String qualify(String name) {
        if (name == null) return null;
        int colon = name.indexOf(':');
        String ns = colon <= 0 ? "minecraft" : name.substring(0, colon);
        String path = colon < 0 ? name : name.substring(colon + 1);
        if (ns.equals("..") || !ns.matches("[a-z0-9_.-]+") || !path.matches("[a-z0-9/._-]*")) return null;
        return ns + ":" + path;
    }

    /** Identifier hashing follows its namespace/path pair, not the colon-delimited text. */
    private record IdentifierKey(String namespace, String path) {
        @Override public int hashCode() { return 31 * namespace.hashCode() + path.hashCode(); }
    }

    private static long join(int hi, int lo) { return ((long)hi << 32) | Integer.toUnsignedLong(lo); }
    private static float positiveZero(float value) { return value == 0F ? 0F : value; }
    private static ByteTag flag(boolean b) { return new ByteTag((byte)(b ? 1 : 0)); }
    private static ListTag stringsTag(List<String> data) {
        List<Tag> tags = data.stream().<Tag>map(StringTag::new).toList();
        return new ListTag(tags.isEmpty() ? 0 : 8, tags);
    }

    private static String textOr(SnbtText.Value value, String fallback) {
        return value instanceof SnbtText.Text s ? s.value() : fallback;
    }
    private static Number number(SnbtText.Value value) {
        return value instanceof SnbtText.Number n ? n.value() : null;
    }
    private static int integer(SnbtText.Value value, int fallback) {
        var n = number(value);
        return n == null ? fallback : n.intValue();
    }
    private static long longOr(SnbtText.Value value, long fallback) {
        var n = number(value);
        return n == null ? fallback : n.longValue();
    }
    private static boolean booleanOr(SnbtText.Value value, boolean fallback) {
        var n = number(value);
        return n == null ? fallback : n.doubleValue() != 0;
    }
    private static List<String> filteredStrings(SnbtText.Value value) {
        if (!(value instanceof SnbtText.Sequence seq) || seq.arrayKind() != 0) return List.of();
        var out = new ArrayList<String>();
        for (var item : seq.values()) if (item instanceof SnbtText.Text text) out.add(text.value());
        return out;
    }
    private static List<String> strictStrings(SnbtText.Value value) {
        if (!(value instanceof SnbtText.Sequence seq)) return null;
        var out = new ArrayList<String>();
        for (var item : seq.values()) {
            if (!(item instanceof SnbtText.Text text)) return null;
            out.add(text.value());
        }
        return out;
    }
    private static List<Integer> history(SnbtText.Value value) {
        var versions = integers(value, -1);
        if (versions == null) return List.of();
        var result = new ArrayList<Integer>(versions.length);
        for (int version : versions) result.add(version);
        return result;
    }

    static CompoundTag currentVersionTag(Tag saved) {
        Map<String,Tag> version = saved instanceof CompoundTag prior
                ? new LinkedHashMap<>(prior.children()) : new HashMap<>();
        version.put("Name", new StringTag(MinecraftProtocol.VERSION_NAME));
        version.put("Id", new IntTag(MinecraftProtocol.DATA_VERSION));
        version.put("Snapshot", flag(false));
        version.put("Series", new StringTag("main"));
        return new CompoundTag(version);
    }

    static ListTag currentHistoryTag(Tag saved) {
        return historyTag(history(fromTagOrNull(saved)));
    }

    private static ListTag historyTag(List<Integer> versions) {
        var result = new ArrayList<Tag>(versions.size()+1);
        for (int version : versions) result.add(new IntTag(version));
        if (versions.isEmpty() || versions.getLast() != MinecraftProtocol.DATA_VERSION)
            result.add(new IntTag(MinecraftProtocol.DATA_VERSION));
        return new ListTag(3,result);
    }

    private static int[] integers(SnbtText.Value value, Integer fallback) {
        if (!(value instanceof SnbtText.Sequence seq)) return null;
        int[] out = new int[seq.values().size()];
        for (int i = 0; i < out.length; i++) {
            var number = number(seq.values().get(i));
            if (number == null && fallback == null) return null;
            out[i] = number == null ? fallback : number.intValue();
        }
        return out;
    }

    private static SnbtText.Value fromTagOrNull(Tag tag) { return tag == null ? null : fromTag(tag); }
    private static SnbtText.Value fromTag(Tag tag) {
        return switch (tag) {
            case ByteTag t -> new SnbtText.Number(t.value(), 'b');
            case ShortTag t -> new SnbtText.Number(t.value(), 's');
            case IntTag t -> new SnbtText.Number(t.value(), 'i');
            case LongTag t -> new SnbtText.Number(t.value(), 'l');
            case FloatTag t -> new SnbtText.Number(t.value(), 'f');
            case DoubleTag t -> new SnbtText.Number(t.value(), 'd');
            case StringTag t -> new SnbtText.Text(t.value());
            case CompoundTag t -> {
                var entries = new LinkedHashMap<String, SnbtText.Value>();
                t.children().forEach((key, child) -> entries.put(key, fromTag(child)));
                yield new SnbtText.Compound(entries);
            }
            case ListTag t -> {
                var values = new ArrayList<SnbtText.Value>();
                for (Tag item : t.elements()) {
                    // NbtOps exposes heterogeneous list values without their empty-key wrapper.
                    if (item instanceof CompoundTag wrapped && wrapped.children().size() == 1
                            && wrapped.children().containsKey("")) item = wrapped.children().get("");
                    values.add(fromTag(item));
                }
                yield new SnbtText.Sequence(values, (char)0);
            }
            case ByteArrayTag t -> {
                var values = new ArrayList<SnbtText.Value>();
                for (byte n : t.value()) values.add(new SnbtText.Number(n, 'b'));
                yield new SnbtText.Sequence(values, 'b');
            }
            case IntArrayTag t -> {
                var values = new ArrayList<SnbtText.Value>();
                for (int n : t.value()) values.add(new SnbtText.Number(n, 'i'));
                yield new SnbtText.Sequence(values, 'i');
            }
            case LongArrayTag t -> {
                var values = new ArrayList<SnbtText.Value>();
                for (long n : t.value()) values.add(new SnbtText.Number(n, 'l'));
                yield new SnbtText.Sequence(values, 'l');
            }
            case NbtCodec.End ignored -> throw new IllegalArgumentException("end tag cannot be a level data value");
        };
    }
}
