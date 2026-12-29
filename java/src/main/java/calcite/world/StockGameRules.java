package calcite.world;

import calcite.wire.NbtCodec.*;
import calcite.wire.PlayGameRulePackets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/** Stock game rules, their codecs, and the world-owned published values. */
public final class StockGameRules {
    private record Rule(String name, int initial, boolean number, int low, int high) {
        String show(int value) { return number ? Integer.toString(value) : Boolean.toString(value != 0); }
        Integer parse(String text) {
            if (!number) {
                if (text != null && text.length() >= 2
                        && (text.charAt(0) == '"' || text.charAt(0) == '\'')
                        && text.charAt(text.length() - 1) == text.charAt(0))
                    text = text.substring(1, text.length() - 1);
                if ("true".equals(text)) return 1;
                if ("false".equals(text)) return 0;
                return null;
            }
            if (text == null || !text.matches("-?[0-9]+")) return null;
            try { int n = Integer.parseInt(text); return n >= low && n <= high ? n : null; }
            catch (NumberFormatException invalid) { return null; }
        }
    }
    // Defaults and codec ranges from GameRules, in registry order. A colon introduces an integer range.
    private static final String DATA = """
            advance_time=1 advance_weather=1 allow_entering_nether_using_portals=1 block_drops=1
            block_explosion_drop_decay=1 command_blocks_work=1 command_block_output=1 drowning_damage=1
            elytra_movement_check=1 ender_pearls_vanish_on_death=1 entity_drops=1 fall_damage=1 fire_damage=1
            fire_spread_radius_around_player=128:-1:2147483647 forgive_dead_players=1 freeze_damage=1 global_sound_events=1
            immediate_respawn=0 keep_inventory=0 lava_source_conversion=0 limited_crafting=0 locator_bar=1 log_admin_commands=1
            max_block_modifications=32768:1:2147483647 max_command_forks=65536:0:2147483647
            max_command_sequence_length=65536:0:2147483647 max_entity_cramming=24:0:2147483647
            max_minecart_speed=8:1:1000 max_snow_accumulation_height=1:0:8 mob_drops=1 mob_explosion_drop_decay=1
            mob_griefing=1 natural_health_regeneration=1 player_movement_check=1
            players_nether_portal_creative_delay=0:0:2147483647 players_nether_portal_default_delay=80:0:2147483647
            players_sleeping_percentage=100:0:2147483647 projectiles_can_break_blocks=1 pvp=1 raids=1
            random_tick_speed=3:0:2147483647 reduced_debug_info=0 respawn_radius=10:0:2147483647
            send_command_feedback=1 show_advancement_messages=1 show_death_messages=1 spawner_blocks_work=1
            spawn_mobs=1 spawn_monsters=1 spawn_patrols=1 spawn_phantoms=1 spawn_wandering_traders=1 spawn_wardens=1
            spectators_generate_chunks=1 spread_vines=1 tnt_explodes=1 tnt_explosion_drop_decay=0 universal_anger=0
            water_source_conversion=1
            """;
    private static final Map<String,Rule> RULES = rules();
    private static Map<String,Rule> rules() {
        var out = new LinkedHashMap<String,Rule>();
        for (String row : DATA.strip().split("\\s+")) {
            String[] pair = row.split("="); String[] spec = pair[1].split(":");
            out.put(pair[0], new Rule(pair[0], Integer.parseInt(spec[0]), spec.length == 3,
                    spec.length == 3 ? Integer.parseInt(spec[1]) : 0,
                    spec.length == 3 ? Integer.parseInt(spec[2]) : 1));
        }
        return Collections.unmodifiableMap(out);
    }
    /** Immutable publication for readers and the save owner. */
    public record Snapshot(Map<String,Integer> values) {
        public Snapshot { values = Collections.unmodifiableMap(new LinkedHashMap<>(values)); }
        public CompoundTag pack() {
            var data = new LinkedHashMap<String,Tag>();
            values.forEach((name,value) -> data.put("minecraft:" + name, RULES.get(name).number()
                    ? new IntTag(value) : new ByteTag((byte)(value != 0 ? 1 : 0))));
            return new CompoundTag(data);
        }
    }
    private volatile Snapshot current;
    private record Shown(Snapshot source,Map<String,String> values){}
    private volatile Shown shown;
    private final boolean minecarts;
    private final boolean needsInitialSave;

    public StockGameRules(CompoundTag saved, boolean minecarts) {
        this.minecarts = minecarts;
        var values = new LinkedHashMap<String,Integer>();
        boolean changed = false;
        for (var entry : saved.children().entrySet()) {
            String name = entry.getKey();
            if (name.startsWith("minecraft:")) name = name.substring(10);
            else if (name.indexOf(':') >= 0) { changed = true; continue; }
            Rule rule = RULES.get(name);
            if (rule == null || !enabled(name)) { changed = true; continue; }
            Integer value = numeric(entry.getValue());
            if (value == null || rule.number() && (value < rule.low() || value > rule.high())) {
                changed = true; continue;
            }
            if (values.putIfAbsent(name, rule.number() ? value : value != 0 ? 1 : 0) != null) changed = true;
            if (!entry.getKey().equals("minecraft:" + name)) changed = true;
        }
        for (Rule rule : RULES.values()) if (enabled(rule.name()) && !values.containsKey(rule.name())) {
            values.put(rule.name(), rule.initial()); changed = true;
        }
        current = new Snapshot(values); needsInitialSave = changed;
    }
    private static Integer numeric(Tag tag) {
        return switch (tag) {
            case ByteTag n -> (int)n.value(); case ShortTag n -> (int)n.value(); case IntTag n -> n.value();
            case LongTag n -> (int)n.value(); case FloatTag n -> (int)n.value(); case DoubleTag n -> (int)n.value();
            default -> null;
        };
    }
    private boolean enabled(String name) { return minecarts || !name.equals("max_minecart_speed"); }
    public Snapshot snapshot() { return current; }
    public boolean needsInitialSave() { return needsInitialSave; }
    public int value(String name) {
        Integer value = current.values().get(name);
        if (value == null) throw new IllegalArgumentException("unknown or disabled game rule: " + name);
        return value;
    }
    public boolean flag(String name) { return value(name) != 0; }
    public String shown(String name) { return RULES.get(name).show(value(name)); }
    /** Native rules_now: shared immutable shown strings for the current owner
     * publication, built only when a world-state reader actually asks. */
    public Map<String,String> shownSnapshot(){
        Snapshot source=current;Shown existing=shown;
        if(existing!=null&&existing.source()==source)return existing.values();
        var values=new LinkedHashMap<String,String>();
        for(var entry:RULES.entrySet()){
            var value=source.values().get(entry.getKey());
            if(value!=null)values.put(entry.getKey(),entry.getValue().show(value));
        }
        var made=new Shown(source,Collections.unmodifiableMap(values));
        shown=made;return made.values();
    }
    public boolean known(String name) { return name != null && RULES.containsKey(name) && enabled(name); }
    public boolean number(String name) {
        if (!known(name)) throw new IllegalArgumentException("unknown or disabled game rule: " + name);
        return RULES.get(name).number();
    }
    public Integer parse(String name, String text) {
        return known(name) ? RULES.get(name).parse(text) : null;
    }
    /** Native screen parses before checking whether the stock feature enables the rule. */
    public static Integer parseScreen(String name,String text){
        var rule=RULES.get(name);return rule==null?null:rule.parse(text);
    }
    public static String showScreen(String name,int value){return RULES.get(name).show(value);}
    /** Returns false for an unchanged value; all writers are serialized. */
    public synchronized boolean set(String name, int value) {
        if (!known(name)) throw new IllegalArgumentException("unknown or disabled game rule: " + name);
        Rule rule = RULES.get(name);
        if (rule.number() ? value < rule.low() || value > rule.high() : value != 0 && value != 1)
            throw new IllegalArgumentException("game rule outside codec range");
        if (value(name) == value) return false;
        var next = new LinkedHashMap<>(current.values()); next.put(name, value); current = new Snapshot(next);
        return true;
    }
    /** Apply a game-master screen request in packet order, ignoring invalid values. */
    public synchronized List<String> apply(PlayGameRulePackets.EditRules edits) {
        var changed = new ArrayList<String>();
        for (var edit : edits.edits()) {
            String name = edit.rule().name().toLowerCase(Locale.ROOT);
            Integer value = parse(name, edit.value());
            if (value != null) { set(name, value); changed.add(name); }
        }
        return List.copyOf(changed);
    }
    public PlayGameRulePackets.Values screen() {
        var values = new ArrayList<PlayGameRulePackets.RuleValue>();
        for (String name : RULES.keySet()) if (known(name)) values.add(new PlayGameRulePackets.RuleValue("minecraft:" + name, shown(name)));
        return new PlayGameRulePackets.Values(values);
    }
}
