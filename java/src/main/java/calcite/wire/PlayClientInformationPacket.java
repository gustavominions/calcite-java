package calcite.wire;

import calcite.wire.ConfigurationPackets.ClientInformation;

import static calcite.wire.PacketRegistry.Direction.SERVERBOUND;

/** The pinned common client_information payload at its serverbound Play opcode. */
public final class PlayClientInformationPacket {
    private static final int PLAY_ID=PlayPacketSupport.id(SERVERBOUND,"client_information");
    private PlayClientInformationPacket(){}

    public static byte[] write(ClientInformation value){
        return ConfigurationPackets.writeClientInformationFields(new PacketWriter().varInt(PLAY_ID),value).toByteArray();
    }

    public static ClientInformation read(byte[] body)throws ProtocolException{
        var input=PlayPacketSupport.expect(body,PLAY_ID);
        var value=ConfigurationPackets.readClientInformationFields(input);
        input.finish();
        return value;
    }
}
