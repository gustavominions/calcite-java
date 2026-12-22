package calcite.wire;

import java.util.Arrays;
import java.util.Random;

public final class DirectMovementDecodeTest {
    private static final String[] NAMES={"move_player_pos","move_player_pos_rot","move_player_rot","move_player_status_only","client_tick_end"};
    private static final int[] SIZES={26,34,10,2,1};

    private static byte[] wide(byte[] input){
        byte[] out=new byte[input.length+1];
        out[0]=(byte)(input[0] | 128);
        System.arraycopy(input,1,out,2,input.length-1);
        return out;
    }
    private static String failure(byte[] body)throws Exception {
        try {PlayMovementPackets.read(body);throw new AssertionError("unexpected movement success");}
        catch(ProtocolException invalid){return invalid.getMessage();}
    }
    public static void main(String[] args)throws Exception {
        int good=0;
        var random=new Random(779);
        for(int family=0;family<NAMES.length;family++) {
            int id=PacketRegistry.id(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.SERVERBOUND,NAMES[family]);
            if(id<0||id>=128)throw new AssertionError(NAMES[family]);
            for(int n=0;n<256;n++) {
                byte[] body=new byte[SIZES[family]];
                random.nextBytes(body);
                body[0]=(byte)id;
                if(family!=4)body[body.length-1]=(byte)n;
                if(n==0&&family<=1) {
                    var edge=new PacketWriter().i64(0x8000000000000000L).i64(0x7ff0000000000000L).i64(0x7ff8000000000779L).toByteArray();
                    System.arraycopy(edge,0,body,1,edge.length);
                }
                if(n==1&&(family==1||family==2)){
                    byte[] edge=new PacketWriter().i32(0x80000000).i32(0x7fc00779).toByteArray();
                    System.arraycopy(edge,0,body,family==1?25:1,edge.length);
                }
                byte[] fast=PlayMovementPackets.write(PlayMovementPackets.read(body));
                byte[] slow=PlayMovementPackets.write(PlayMovementPackets.read(wide(body)));
                if(!Arrays.equals(fast,body)||!Arrays.equals(fast,slow))throw new AssertionError(NAMES[family]+" "+n);
                good++;
            }
            byte[] valid=new byte[SIZES[family]];
            valid[0]=(byte)id;
            for(int len=1;len<valid.length;len++) {
                var cut=Arrays.copyOf(valid,len);
                if(!failure(cut).equals(failure(wide(cut))))throw new AssertionError("prefix "+len);
            }
            byte[] tail=Arrays.copyOf(valid,valid.length+1);
            if(!failure(tail).equals(failure(wide(tail))))throw new AssertionError("extra byte");
        }
        failure(new byte[0]);
        for(var v:java.util.List.of(new PlayMovementPackets.TeleportAccepted(513,-0.0,1,2,3,4),new PlayMovementPackets.PlayerLoaded())){
            var bytes=PlayMovementPackets.write(v);
            if(!Arrays.equals(PlayMovementPackets.write(PlayMovementPackets.read(wide(bytes))),bytes))throw new AssertionError("fallback "+v);
        }
        System.out.println("Direct movement: "+good+" byte-exact canonical/VarInt pairs, flags, IEEE edge values, fallback and frame boundaries");
    }
}
