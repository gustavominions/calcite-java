package calcite.runtime;

import calcite.wire.PacketReader;
import calcite.wire.PacketWriter;
import calcite.wire.ProtocolException;
import calcite.world.ChunkPos;
import java.util.Objects;

/** A job's actual admission and the owner's observations of that very Future.
 * A receipt never carries a worker result or a packet. */
public record StockCompletionReceipt(String dimension,long serial,StockWorkReceipt.JobKind kind,
                                     ChunkPos position,long holder,long epoch,State state) {
    public static final int TAG=251;
    public enum State { ISSUED,ADMITTED,PENDING,SUCCEEDED,FAILED,CANCELLED }
    public StockCompletionReceipt {
        Objects.requireNonNull(kind);Objects.requireNonNull(position);Objects.requireNonNull(state);
        if(dimension==null||dimension.length()>256||!dimension.matches("[a-z0-9_.-]+:[a-z0-9/._-]+")
                ||serial<=0||holder<=0||epoch<=0)throw new IllegalArgumentException("invalid stock job identity");
    }
    StockCompletionReceipt state(State next){return new StockCompletionReceipt(dimension,serial,kind,position,holder,epoch,next);}
    boolean sameJob(StockCompletionReceipt other){
        return serial==other.serial&&holder==other.holder&&epoch==other.epoch&&kind==other.kind
                &&position.equals(other.position)&&dimension.equals(other.dimension);
    }
    byte[] encode(){
        return new PacketWriter().string(dimension,256).varLong(serial).u8(kind.ordinal())
                .i32(position.x()).i32(position.z()).varLong(holder).varLong(epoch).u8(state.ordinal()).toByteArray();
    }
    public static StockCompletionReceipt decode(byte[] body)throws ProtocolException{
        var r=new PacketReader(body);String dimension=r.string(256);long serial=r.varLong();int kind=r.u8();
        var position=new ChunkPos(r.i32(),r.i32());long holder=r.varLong(),epoch=r.varLong();int state=r.u8();r.finish();
        if(kind>=StockWorkReceipt.JobKind.values().length||state>=State.values().length)
            throw new ProtocolException("invalid stock job state/kind");
        try{return new StockCompletionReceipt(dimension,serial,StockWorkReceipt.JobKind.values()[kind],
                position,holder,epoch,State.values()[state]);}
        catch(IllegalArgumentException invalid){throw new ProtocolException("invalid stock job receipt");}
    }
}
