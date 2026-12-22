package calcite.world;

import calcite.wire.NbtCodec;
import calcite.wire.PacketReader;
import calcite.wire.PlayParticlePackets;
import calcite.wire.ProtocolException;
import java.io.ByteArrayOutputStream;
import java.io.IOException;

interface StockMetadataFields {
    void state(PacketReader r,boolean optional)throws ProtocolException;
    void item(PacketReader r)throws ProtocolException;
    void particle(PacketReader r)throws ProtocolException;
}

/** Edit only state VarInts at known wire boundaries, leaving the shared entity/particle packet untouched. */
final class StockParticleStates implements StockMetadataFields {
    private final StockChunkBlockView view;
    private final byte[] input;
    private final PacketReader r;
    private ByteArrayOutputStream patched;
    private int copied;
    StockParticleStates(StockChunkBlockView view,byte[] input,PacketReader r){this.view=view;this.input=input;this.r=r;}
    private byte[] result(){
        if(patched==null)return input;
        patched.write(input,copied,input.length-copied);
        return patched.toByteArray();
    }
    public void state(PacketReader r,boolean optional)throws ProtocolException {
        int at=r.position(),id=r.varInt();
        int mapped=optional&&id==0?0:view.clientState(id);
        if(id==mapped)return;
        if(patched==null)patched=new ByteArrayOutputStream(input.length);
        patched.write(input,copied,at-copied);
        while((mapped&~127)!=0){patched.write((mapped&127)|128);mapped>>>=7;}
        patched.write(mapped);copied=r.position();
    }
    byte[] particle()throws ProtocolException {particle(r);return result();}
    public void particle(PacketReader r)throws ProtocolException {
        var type=PlayParticlePackets.Type.byId(r.varInt()).orElse(null);
        if(type!=null&&type.layout()==PlayParticlePackets.Layout.BLOCK)state(r,false);
    }
    byte[] metadata()throws ProtocolException {
        walk(r,this);
        return result();
    }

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
    public void item(PacketReader r)throws ProtocolException {
        if(r.varInt()<=0)return;
        r.varInt();
        int added=r.count(r.remaining()),removed=r.count(r.remaining());
        if(added!=0)throw new ProtocolException("metadata item requires registered component codecs");
        for(int i=0;i<removed;i++)r.varInt();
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
