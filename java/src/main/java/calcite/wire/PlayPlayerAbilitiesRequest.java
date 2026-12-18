package calcite.wire;

import static calcite.wire.PacketRegistry.Direction.SERVERBOUND;

/** Pinned serverbound ability byte. Only bit 1 is a flight request, not authorization. */
public record PlayPlayerAbilitiesRequest(int flags) {
    public static final int ID=PlayPacketSupport.id(SERVERBOUND,"player_abilities");
    private static final int FLYING=2;

    public PlayPlayerAbilitiesRequest{
        if(flags<0||flags>255)throw new IllegalArgumentException("ability flags outside unsigned byte");
    }
    public boolean wantsFlight(){return (flags&FLYING)!=0;}
    public byte[] encode(){return new PacketWriter(2).varInt(ID).u8(flags).toByteArray();}
    public static PlayPlayerAbilitiesRequest read(byte[] body)throws ProtocolException{
        var input=PlayPacketSupport.expect(body,ID);
        var request=new PlayPlayerAbilitiesRequest(input.u8());
        input.finish();
        return request;
    }
}
