package calcite.wire;

import calcite.wire.ScalarItemStacks.Stack;
import static calcite.wire.PacketRegistry.Direction.CLIENTBOUND;
import static calcite.wire.PlayPacketSupport.*;

/** Item entity presentation in protocol 779. */
public final class PlayItemEntityPackets {
    private static final int TAKE=id(CLIENTBOUND,"take_item_entity");
    private PlayItemEntityPackets() {}
    public record Take(int item,int collector,int amount) {}

    public static byte[] writeTake(Take take){
        return new PacketWriter(16).varInt(TAKE).varInt(take.item()).varInt(take.collector()).varInt(take.amount()).toByteArray();
    }

    public static Take readTake(byte[] body)throws ProtocolException{
        var r=expect(body,TAKE);
        var take=new Take(r.varInt(),r.varInt(),r.varInt());
        r.finish();
        return take;
    }
    public static byte[] metadata(int entity, Stack stack) throws ProtocolException {
        return metadata(entity,stack,false);
    }

    public static byte[] metadata(int entity, Stack stack, boolean noGravity) throws ProtocolException {
        return metadata(entity,stack,noGravity,0);
    }

    /** ThrownItem's own nondefault Entity fields precede its separately packed item stack. */
    public static byte[] metadata(int entity, Stack stack, boolean noGravity,int frozenTicks) throws ProtocolException {
        int packet = PacketRegistry.id(MinecraftProtocol.State.PLAY, PacketRegistry.Direction.CLIENTBOUND, "set_entity_data");
        var writer = new PacketWriter().varInt(packet).varInt(entity);
        if(noGravity)writer.u8(PlayEntityMetadata.NO_GRAVITY_SLOT).varInt(8).bool(true);
        if(frozenTicks!=0)writer.u8(7).varInt(1).varInt(frozenTicks);
        writer.u8(8).varInt(7);
        ScalarItemStacks.builtin().stockMapCodec().write(writer, stack);
        return writer.u8(255).toByteArray();
    }
}
