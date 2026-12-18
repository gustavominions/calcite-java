package calcite.wire;

import java.util.Objects;
import static calcite.wire.PacketRegistry.Direction.CLIENTBOUND;
import static calcite.wire.PacketRegistry.Direction.SERVERBOUND;
import static calcite.wire.PlayPacketSupport.*;

/** Pinned 779 respawn, client command, and player vitals packet bodies. No world or session side effects. */
public final class PlayRespawnPackets {
    private static final int RESPAWN=id(CLIENTBOUND,"respawn"), CLIENT_COMMAND=id(SERVERBOUND,"client_command"),
            SET_HEALTH=id(CLIENTBOUND,"set_health"), SET_EXPERIENCE=id(CLIENTBOUND,"set_experience");
    public static final int KEEP_ATTRIBUTE_MODIFIERS=1, KEEP_ENTITY_DATA=2, KEEP_ALL_DATA=3;
    private PlayRespawnPackets() {}

    /** The client keeps only the respective bits; higher bits are preserved by the wire format. */
    public record Respawn(PlayJoinPackets.SpawnInfo spawn, int dataToKeep) {
        public Respawn {
            Objects.requireNonNull(spawn);
            if (dataToKeep<0 || dataToKeep>255) throw new IllegalArgumentException("respawn flags outside unsigned byte");
        }
        public boolean keepsAttributeModifiers() { return (dataToKeep & KEEP_ATTRIBUTE_MODIFIERS)!=0; }
        public boolean keepsEntityData() { return (dataToKeep & KEEP_ENTITY_DATA)!=0; }
        public static Respawn afterDeath(PlayJoinPackets.SpawnInfo spawn) { return new Respawn(spawn,0); }
        public static Respawn afterCredits(PlayJoinPackets.SpawnInfo spawn) { return new Respawn(spawn,KEEP_ATTRIBUTE_MODIFIERS); }
        public static Respawn changeDimension(PlayJoinPackets.SpawnInfo spawn) { return new Respawn(spawn,KEEP_ALL_DATA); }
    }
    /** An action request, not authority to perform a transition or access stats or rules. */
    public enum ClientCommand { PERFORM_RESPAWN, REQUEST_STATS, REQUEST_GAMERULE_VALUES }
    public record Health(float health, int food, float saturation) {}
    /** Level precedes total on the wire, unlike the official Java packet constructor's argument order. */
    public record Experience(float progress, int level, int total) {}

    public static byte[] writeRespawn(Respawn value) throws ProtocolException {
        checkDimension(value.spawn());
        var w=new PacketWriter(64).varInt(RESPAWN);
        PlayJoinPackets.writeSpawnInfo(w,value.spawn());
        return finish(w.u8(value.dataToKeep()));
    }
    public static Respawn readRespawn(byte[] body) throws ProtocolException {
        var r=expect(body,RESPAWN);
        var spawn=PlayJoinPackets.readSpawnInfo(r);
        checkDimension(spawn);
        var value=new Respawn(spawn,r.u8());
        r.finish();
        return value;
    }
    private static void checkDimension(PlayJoinPackets.SpawnInfo spawn) throws ProtocolException {
        // Non-negative wire position only; an owner still resolves this ID against the active registry.
        if(spawn.dimensionType()<0)throw new ProtocolException("negative dimension type registry ID");
    }
    public static byte[] writeClientCommand(ClientCommand value) {
        return new PacketWriter(2).varInt(CLIENT_COMMAND).varInt(value.ordinal()).toByteArray();
    }
    public static ClientCommand readClientCommand(byte[] body) throws ProtocolException {
        var r=expect(body,CLIENT_COMMAND);
        int action=r.varInt();r.finish();
        return switch(action) {
            case 0 -> ClientCommand.PERFORM_RESPAWN;
            case 1 -> ClientCommand.REQUEST_STATS;
            case 2 -> ClientCommand.REQUEST_GAMERULE_VALUES;
            default -> throw new ProtocolException("Failed to decode packet 'serverbound/minecraft:client_command': Index "
                    +action+" out of bounds for length 3");
        };
    }
    public static byte[] writeHealth(Health value) {
        return new PacketWriter(14).varInt(SET_HEALTH).f32(value.health()).varInt(value.food()).f32(value.saturation()).toByteArray();
    }
    public static Health readHealth(byte[] body) throws ProtocolException {
        var r=expect(body,SET_HEALTH);
        var value=new Health(r.f32(),r.varInt(),r.f32()); r.finish(); return value;
    }
    public static byte[] writeExperience(Experience value) {
        return new PacketWriter(15).varInt(SET_EXPERIENCE).f32(value.progress()).varInt(value.level()).varInt(value.total()).toByteArray();
    }
    public static Experience readExperience(byte[] body) throws ProtocolException {
        var r=expect(body,SET_EXPERIENCE);
        var value=new Experience(r.f32(),r.varInt(),r.varInt()); r.finish(); return value;
    }
}
