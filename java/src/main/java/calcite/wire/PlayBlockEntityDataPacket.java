package calcite.wire;

import calcite.world.BlockPos;
import java.io.IOException;
import java.util.Objects;
import static calcite.wire.PacketRegistry.Direction.CLIENTBOUND;
import static calcite.wire.PlayPacketSupport.*;

/**
 * Protocol 779 standalone block-entity update. This is not the chunk-local block entity record
 * or a disk save: the caller supplies the projected update tag and block_entity_type network ID.
 */
public record PlayBlockEntityDataPacket(BlockPos position, int type, NbtCodec.CompoundTag updateTag) {
    private static final int ID = id(CLIENTBOUND,"block_entity_data");
    public PlayBlockEntityDataPacket {
        Objects.requireNonNull(position);Objects.requireNonNull(updateTag);
        if(type<0)throw new IllegalArgumentException("negative block entity registry ID");
    }
    public byte[] encode()throws IOException{
        return finish(new PacketWriter().varInt(ID).i64(position.pack()).varInt(type).raw(NbtCodec.writeNetwork(updateTag)));
    }
    public static PlayBlockEntityDataPacket decode(byte[] body)throws IOException{
        var r=expect(body,ID);
        var pos=BlockPos.unpack(r.i64());
        int type=r.varInt();
        if(type<0)throw new ProtocolException("negative block entity registry ID");
        var root=NbtCodec.readNetwork(r,NbtCodec.DEFAULT_LIMITS);
        if(!(root instanceof NbtCodec.CompoundTag tag))throw new ProtocolException("not a block entity update compound");
        r.finish();
        return new PlayBlockEntityDataPacket(pos,type,tag);
    }
}
