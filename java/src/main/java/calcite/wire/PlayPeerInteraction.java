package calcite.wire;

/** Serverbound entity interaction bodies for protocol 779. */
public final class PlayPeerInteraction {
    private static final int ATTACK=PacketRegistry.id(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.SERVERBOUND,"attack");
    private static final int INTERACT=PacketRegistry.id(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.SERVERBOUND,"interact");
    private PlayPeerInteraction(){}
    public enum Kind { ATTACK, INTERACT }
    public record Request(Kind kind,int entity,int hand,PackedVelocity.Vec point,boolean secondary) {}
    public static boolean supports(int id){return id==ATTACK||id==INTERACT;}
    public static Request read(byte[] body)throws ProtocolException {
        var r=new PacketReader(body);
        int id=r.varInt(),entity=r.varInt();
        Request request;
        if(id==ATTACK)request=new Request(Kind.ATTACK,entity,0,new PackedVelocity.Vec(0,0,0),false);
        else if(id==INTERACT){
            int hand=r.varInt();
            var point=PackedVelocity.read(r);
            request=new Request(Kind.INTERACT,entity,hand==1?1:0,point,r.bool());
        }else throw new ProtocolException("not an entity interaction packet");
        r.finish();return request;
    }
}
