package calcite.wire;

import calcite.wire.ConfigurationPackets.ClientInformation;

import static calcite.wire.PacketRegistry.Direction.SERVERBOUND;

/** The pinned common client_information payload at its serverbound Play opcode. */
public final class PlayClientInformationPacket {
    private static final int PLAY_ID=PlayPacketSupport.id(SERVERBOUND,"client_information");
    private static final int PAYLOAD_ID=PlayPacketSupport.id(SERVERBOUND,"custom_payload");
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

    /** Validate the common Play payload envelope, returning the optional client brand. */
    public static java.util.Optional<String> readPayload(byte[] body)throws ProtocolException {
        var input=new PacketReader(body);
        if(input.varInt()!=PAYLOAD_ID)throw new ProtocolException("expected Play custom payload");
        String channel=ConfigurationPackets.id(input.string(32767));
        if(channel.equals("minecraft:brand")){
            String brand=input.string(32767);input.finish();return java.util.Optional.of(brand);
        }
        input.rest(32767);return java.util.Optional.empty();
    }
}
