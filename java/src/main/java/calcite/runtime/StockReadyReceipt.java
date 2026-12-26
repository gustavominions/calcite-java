package calcite.runtime;

import calcite.wire.PacketReader;
import calcite.wire.PacketWriter;
import calcite.wire.ProtocolException;
import calcite.world.ChunkPos;
import java.util.Objects;

/** A FULL publication after light admission and durable writes, not a worker result or an output packet. */
public record StockReadyReceipt(String dimension,ChunkPos position,long holder,long epoch,long order) {
    public static final int TAG=249;
    public StockReadyReceipt {
        Objects.requireNonNull(position);
        if(!valid(dimension)||holder<=0||epoch<=0||order<=0)throw new IllegalArgumentException("invalid stock FULL receipt");
    }
    private static boolean valid(String dimension){
        return dimension!=null&&dimension.length()<=256&&dimension.matches("[a-z0-9_.-]+:[a-z0-9/._-]+");
    }
    byte[] encode(){
        return new PacketWriter().string(dimension,256).i32(position.x()).i32(position.z())
                .varLong(holder).varLong(epoch).varLong(order).toByteArray();
    }
    public static StockReadyReceipt decode(byte[] body)throws ProtocolException{
        var r=new PacketReader(body);String realm=r.string(256);var pos=new ChunkPos(r.i32(),r.i32());
        long holder=r.varLong(),epoch=r.varLong(),order=r.varLong();r.finish();
        if(!valid(realm)||holder<=0||epoch<=0||order<=0)throw new ProtocolException("invalid stock FULL receipt");
        return new StockReadyReceipt(realm,pos,holder,epoch,order);
    }
}
