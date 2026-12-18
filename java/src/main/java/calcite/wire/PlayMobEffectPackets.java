package calcite.wire;

import static calcite.wire.PacketRegistry.Direction.CLIENTBOUND;
import static calcite.wire.PlayPacketSupport.*;

/** Clientbound potion-effect bodies. The active registry/simulation supplies effect IDs and state. */
public final class PlayMobEffectPackets {
    private static final int UPDATE=id(CLIENTBOUND,"update_mob_effect"), REMOVE=id(CLIENTBOUND,"remove_mob_effect");
    private PlayMobEffectPackets() {}

    public record Update(int entity, int effect, int amplifier, int duration, int flags) {
        public Update {
            if(flags<0||flags>255)throw new IllegalArgumentException("effect flags outside unsigned byte");
        }
        public boolean ambient(){return (flags&1)!=0;}
        public boolean particles(){return (flags&2)!=0;}
        public boolean icon(){return (flags&4)!=0;}
        public boolean blend(){return (flags&8)!=0;}
    }
    public record Remove(int entity,int effect) {}

    public static byte[] write(Update v)throws ProtocolException {
        validId(v.effect());
        return new PacketWriter(22).varInt(UPDATE).varInt(v.entity()).varInt(v.effect()).varInt(v.amplifier())
                .varInt(v.duration()).u8(v.flags()).toByteArray();
    }
    public static Update readUpdate(byte[] body)throws ProtocolException {
        var r=expect(body,UPDATE);
        var v=new Update(r.varInt(),r.varInt(),r.varInt(),r.varInt(),r.u8());
        r.finish();validId(v.effect());return v;
    }
    public static byte[] write(Remove v)throws ProtocolException {
        validId(v.effect());
        return new PacketWriter(11).varInt(REMOVE).varInt(v.entity()).varInt(v.effect()).toByteArray();
    }
    public static Remove readRemove(byte[] body)throws ProtocolException {
        var r=expect(body,REMOVE);
        var v=new Remove(r.varInt(),r.varInt());
        r.finish();validId(v.effect());return v;
    }
    private static void validId(int effect)throws ProtocolException {
        if(effect<0)throw new ProtocolException("negative mob effect registry ID");
    }
}
