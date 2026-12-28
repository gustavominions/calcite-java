package calcite.runtime;

import calcite.wire.PacketReader;
import calcite.wire.PacketWriter;
import calcite.wire.ProtocolException;
import calcite.wire.LoginConfigurationSession.Result;
import java.util.Objects;
import java.util.UUID;
import java.util.Arrays;

/** Owner-side placement and Play opening, independent of the wire thread's final options. */
public record StockPlayReceipt(long connection,UUID player,Kind kind,byte[] fields) {
    public static final int TAG=252;
    public enum Kind { BEGIN,POLL,POLLED,COMMIT,OPEN,TRANSIENT }
    public StockPlayReceipt {
        if(connection<0)throw new IllegalArgumentException("negative connection");
        Objects.requireNonNull(player);Objects.requireNonNull(kind);fields=fields.clone();
    }
    @Override public byte[] fields(){return fields.clone();}
    boolean matches(StockPlayReceipt other){
        return connection==other.connection&&player.equals(other.player)&&kind==other.kind&&Arrays.equals(fields,other.fields);
    }
    byte[] encode(){return new PacketWriter().varLong(connection).uuid(player).u8(kind.ordinal()).raw(fields).toByteArray();}
    public static StockPlayReceipt decode(byte[] bytes)throws ProtocolException {
        var r=new PacketReader(bytes);long connection=r.varLong();UUID player=r.uuid();int k=r.u8();
        if(connection<0||k>=Kind.values().length)throw new ProtocolException("invalid stock Play receipt");
        var receipt=new StockPlayReceipt(connection,player,Kind.values()[k],r.rest(1_100_000));
        var f=new PacketReader(receipt.fields);
        switch(receipt.kind()){
            case BEGIN,POLL,OPEN -> f.finish();
            case TRANSIENT -> {if(f.count(1_100_000)==0)throw new ProtocolException("empty transient Play output");f.bytes(32);if(f.u8()>1)throw new ProtocolException("invalid transient acceptance");f.finish();}
            case POLLED -> {int state=f.u8();if(state>=PlayerPlacement.State.values().length)throw new ProtocolException("invalid placement state");f.finish();}
            case COMMIT -> {
                var source=ReplayAdmission.decode(f.byteArray(1_048_576));
                int entity=f.varInt();String dimension=f.string(256);
                double x=f.f64(),y=f.f64(),z=f.f64();float yaw=f.f32(),pitch=f.f32();f.finish();
                if(!source.profile().id().equals(player)||entity<0||!dimension.matches("[a-z0-9_.-]+:[a-z0-9/._-]+")||
                        !Double.isFinite(x)||!Double.isFinite(y)||!Double.isFinite(z)||!Float.isFinite(yaw)||!Float.isFinite(pitch))
                    throw new ProtocolException("invalid committed placement");
            }
        }
        return receipt;
    }
    static byte[] commit(Result source,PlayerPlacement.Join joined){
        return new PacketWriter().byteArray(ReplayAdmission.encode(source),1_048_576).varInt(joined.entityId()).string(joined.dimension(),256)
                .f64(joined.position().x()).f64(joined.position().y()).f64(joined.position().z())
                .f32(joined.rotation().yaw()).f32(joined.rotation().pitch()).toByteArray();
    }
    static byte[] transientFields(byte[] body,boolean accepted){
        if(body.length==0||body.length>1_100_000)throw new IllegalArgumentException("invalid transient Play body");
        try{
            byte[] digest=java.security.MessageDigest.getInstance("SHA-256").digest(body);
            return new PacketWriter().varInt(body.length).raw(digest).bool(accepted).toByteArray();
        }catch(java.security.NoSuchAlgorithmException impossible){throw new AssertionError(impossible);}
    }
    boolean transientAccepted(byte[] actual)throws ProtocolException{
        if(kind!=Kind.TRANSIENT)throw new ProtocolException("not a transient receipt");
        boolean accepted=fields[fields.length-1]!=0;
        if(!Arrays.equals(fields,transientFields(actual,accepted)))
            throw new ProtocolException("different actual transient Play body");
        return accepted;
    }
    Result admission()throws ProtocolException{
        if(kind!=Kind.COMMIT)throw new ProtocolException("not a placement commit");
        return ReplayAdmission.decode(new PacketReader(fields).byteArray(1_048_576));
    }
}
