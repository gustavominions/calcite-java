package calcite.wire;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import static calcite.wire.PacketRegistry.Direction.CLIENTBOUND;
import static calcite.wire.PacketRegistry.Direction.SERVERBOUND;
import static calcite.wire.PlayPacketSupport.*;

/** 779 game-rule screen and difficulty request bodies. No request is applied by these codecs. */
public final class PlayGameRulePackets {
    private static final int SHOW = id(CLIENTBOUND,"game_rule_values");
    private static final int EDIT = id(SERVERBOUND,"set_game_rule");
    private static final int DIFFICULTY = id(SERVERBOUND,"change_difficulty");
    private static final int LOCK = id(SERVERBOUND,"lock_difficulty");
    public static final int MAX_EDITS = 256;
    public static final int MAX_EDIT_UNITS = 64;

    private PlayGameRulePackets() {}
    /** Stock supported state edits; the separate lock-setting ingress is not implied. */
    public static boolean supportsStateEdit(int opcode){return opcode==EDIT||opcode==DIFFICULTY;}

    /** Stock game_rule registry order, not the alphabetical screen order of another server. */
    public enum Rule {
        ADVANCE_TIME, ADVANCE_WEATHER, ALLOW_ENTERING_NETHER_USING_PORTALS, BLOCK_DROPS, BLOCK_EXPLOSION_DROP_DECAY,
        COMMAND_BLOCKS_WORK, COMMAND_BLOCK_OUTPUT, DROWNING_DAMAGE, ELYTRA_MOVEMENT_CHECK, ENDER_PEARLS_VANISH_ON_DEATH,
        ENTITY_DROPS, FALL_DAMAGE, FIRE_DAMAGE, FIRE_SPREAD_RADIUS_AROUND_PLAYER, FORGIVE_DEAD_PLAYERS,
        FREEZE_DAMAGE, GLOBAL_SOUND_EVENTS, IMMEDIATE_RESPAWN, KEEP_INVENTORY, LAVA_SOURCE_CONVERSION,
        LIMITED_CRAFTING, LOCATOR_BAR, LOG_ADMIN_COMMANDS, MAX_BLOCK_MODIFICATIONS, MAX_COMMAND_FORKS,
        MAX_COMMAND_SEQUENCE_LENGTH, MAX_ENTITY_CRAMMING, MAX_MINECART_SPEED, MAX_SNOW_ACCUMULATION_HEIGHT, MOB_DROPS,
        MOB_EXPLOSION_DROP_DECAY, MOB_GRIEFING, NATURAL_HEALTH_REGENERATION, PLAYER_MOVEMENT_CHECK, PLAYERS_NETHER_PORTAL_CREATIVE_DELAY,
        PLAYERS_NETHER_PORTAL_DEFAULT_DELAY, PLAYERS_SLEEPING_PERCENTAGE, PROJECTILES_CAN_BREAK_BLOCKS, PVP, RAIDS,
        RANDOM_TICK_SPEED, REDUCED_DEBUG_INFO, RESPAWN_RADIUS, SEND_COMMAND_FEEDBACK, SHOW_ADVANCEMENT_MESSAGES,
        SHOW_DEATH_MESSAGES, SPAWNER_BLOCKS_WORK, SPAWN_MOBS, SPAWN_MONSTERS, SPAWN_PATROLS,
        SPAWN_PHANTOMS, SPAWN_WANDERING_TRADERS, SPAWN_WARDENS, SPECTATORS_GENERATE_CHUNKS, SPREAD_VINES,
        TNT_EXPLODES, TNT_EXPLOSION_DROP_DECAY, UNIVERSAL_ANGER, WATER_SOURCE_CONVERSION;
        public String key() { return "minecraft:" + name().toLowerCase(Locale.ROOT); }
    }
    private static final Rule[] RULES = Rule.values();

    /** The outbound screen names rules by resource key, not by numeric network ID. */
    public record RuleValue(String key, String value) {
        public RuleValue {
            try { key = identifier(Objects.requireNonNull(key)); }
            catch (ProtocolException invalid) { throw new IllegalArgumentException("invalid game-rule identifier",invalid); }
            Objects.requireNonNull(value);
            if(value.length()>MAX_STRING)throw new IllegalArgumentException("game-rule display value exceeds string limit");
        }
    }
    /** Remember the sent order. A valid stock rules screen contains each key only once. */
    public record Values(List<RuleValue> rules) {
        public Values {
            rules = List.copyOf(rules);
            var seen=new HashSet<String>();
            for(var rule:rules) if(!seen.add(rule.key()))throw new IllegalArgumentException("duplicate game-rule key");
        }
        public byte[] encode() throws ProtocolException {
            var w=new PacketWriter().varInt(SHOW);
            if(rules.size()>(MAX_PAYLOAD-w.size())/2)throw new ProtocolException("rule values exceed packet budget");
            w.varInt(rules.size());
            for (var rule:rules) {
                w.string(rule.key(),MAX_STRING).string(rule.value(),MAX_STRING);
                if(w.size()>MAX_PAYLOAD)throw new ProtocolException("rule values exceed packet budget");
            }
            return finish(w);
        }
    }

    public sealed interface Request permits ChangeDifficulty, LockDifficulty, EditRules {
        byte[] encode() throws ProtocolException;
    }
    /** The permission and saved-lock decisions are not part of the protocol parser. */
    public record ChangeDifficulty(PlayJoinPackets.Difficulty value) implements Request {
        public ChangeDifficulty { Objects.requireNonNull(value); }
        @Override public byte[] encode() throws ProtocolException {
            return finish(new PacketWriter(2).varInt(DIFFICULTY).varInt(value.ordinal()));
        }
    }
    public record LockDifficulty(boolean value) implements Request {
        @Override public byte[] encode() throws ProtocolException {
            return finish(new PacketWriter(2).varInt(LOCK).bool(value));
        }
    }
    /** Brigadier value syntax, range and feature checks belong to the authorised owner. */
    public record Edit(Rule rule, String value) {
        public Edit {
            Objects.requireNonNull(rule); Objects.requireNonNull(value);
            if(value.length()>MAX_EDIT_UNITS)throw new IllegalArgumentException("game-rule edit exceeds 64 UTF-16 units");
        }
    }
    /** Keep order and repeated keys, since the pinned server processes edits in list order. */
    public record EditRules(List<Edit> edits) implements Request {
        public EditRules {
            edits=List.copyOf(edits);
            if(edits.size()>MAX_EDITS)throw new IllegalArgumentException("more than 256 game-rule edits");
        }
        @Override public byte[] encode() throws ProtocolException {
            var w=new PacketWriter().varInt(EDIT).varInt(edits.size());
            for(var edit:edits)w.varInt(edit.rule().ordinal()).string(edit.value(),MAX_EDIT_UNITS);
            return finish(w);
        }
    }

    public static Values decodeValues(byte[] body) throws ProtocolException {
        var r=expect(body,SHOW);
        int n=count(r,MAX_PAYLOAD,2);
        var values=new ArrayList<RuleValue>(Math.min(n,RULES.length));
        var seen=new HashSet<String>();
        for(int i=0;i<n;i++){
            String key=identifier(r.string(MAX_STRING));
            if(!seen.add(key))throw new ProtocolException("duplicate game-rule key");
            values.add(new RuleValue(key,r.string(MAX_STRING)));
        }
        r.finish();
        return new Values(values);
    }

    public static Request decodeRequest(byte[] body) throws ProtocolException {
        var r=reader(body);
        int opcode=r.varInt();
        Request request;
        if(opcode==DIFFICULTY)request=new ChangeDifficulty(PlayJoinPackets.Difficulty.byId(r.varInt()));
        else if(opcode==LOCK)request=new LockDifficulty(r.bool());
        else if(opcode==EDIT){
            int n=count(r,MAX_EDITS,2);
            var edits=new ArrayList<Edit>(n);
            for(int i=0;i<n;i++){
                int id=r.varInt();
                if(id<0||id>=RULES.length)throw new ProtocolException("No value with id "+id);
                edits.add(new Edit(RULES[id],r.string(MAX_EDIT_UNITS)));
            }
            request=new EditRules(edits);
        }else throw new ProtocolException("not a game-rule or difficulty request: "+opcode);
        r.finish();
        return request;
    }
    private static String identifier(String id) throws ProtocolException {
        if(id.length()>MAX_STRING)throw new ProtocolException("game-rule identifier exceeds string limit");
        String key=ConfigurationPackets.id(id);
        if(key.length()>MAX_STRING)throw new ProtocolException("game-rule identifier exceeds string limit");
        return key;
    }
}
