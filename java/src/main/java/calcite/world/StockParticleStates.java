package calcite.world;

import calcite.wire.NbtCodec;
import calcite.wire.PacketReader;
import calcite.wire.PlayParticlePackets;
import calcite.wire.ProtocolException;
import java.io.IOException;

interface StockMetadataFields {
    void state(PacketReader r,boolean optional)throws ProtocolException;
    void item(PacketReader r)throws ProtocolException;
    void particle(PacketReader r)throws ProtocolException;
}

/** Native ordered metadata walk. A serializer without a known boundary ends this pass. */
final class StockParticleStates {
    private StockParticleStates(){}
    enum End { MARKER,CLOUD,OPAQUE }
    static End walk(PacketReader r,StockMetadataFields fields)throws ProtocolException {
        r.varInt(); // entity ID
        while(r.u8()!=255) {
            switch(r.varInt()) {
                case 0,8 -> r.u8();
                case 1,12,20,42 -> r.varInt();
                case 3 -> r.i32();
                case 4 -> r.string(32767);
                case 5 -> nbt(r);
                case 6 -> {if(r.bool())nbt(r);}
                case 7 -> fields.item(r);
                case 11 -> {if(r.bool())r.i64();}
                case 14 -> fields.state(r,false);
                case 15 -> fields.state(r,true);
                case 16 -> {fields.particle(r);return End.CLOUD;}
                case 17 -> {if(!effectParticles(r))return End.OPAQUE;}
                case 18 -> {r.varInt();r.varInt();r.varInt();}
                case 39 -> {r.i32();r.i32();r.i32();}
                case 40 -> {r.i64();r.i64();}
                default -> {return End.OPAQUE;}
            }
        }
        return End.MARKER;
    }
    private static void nbt(PacketReader r)throws ProtocolException {
        try {NbtCodec.readNetwork(r,NbtCodec.DEFAULT_LIMITS);}
        catch(IOException malformed){throw new ProtocolException("invalid entity metadata component",malformed);}
    }
    private static boolean effectParticles(PacketReader r)throws ProtocolException {
        int n=r.count(r.remaining());
        for(int i=0;i<n;i++) {
            var kind=PlayParticlePackets.Type.byId(r.varInt()).orElse(null);
            if(kind==null)return false;
            switch(kind) {
                case ENTITY_EFFECT -> r.i32();
                case TRIAL_OMEN,RAID_OMEN,SMALL_GUST,ITEM_COBWEB,ITEM_SLIME,INFESTED,FREEZING -> {}
                default -> {return false;}
            }
        }
        return true;
    }
}
