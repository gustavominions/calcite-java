package calcite.runtime;

import calcite.game.AuthoritativeMovement;
import calcite.game.PlayerInventory.Equipment;
import calcite.game.Vec3;
import calcite.wire.PlayEntityPackets;
import calcite.wire.PlayEquipmentPackets;
import calcite.wire.PlayJoinPackets.GameMode;
import calcite.wire.PlayPlayerListPacket;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.wire.SharedPlayPackets;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;

public final class PeerMovementFanoutTest {
    private static final Vec3 ZERO=new Vec3(0,0,0);

    private static final class Peer {
        final int id;
        final PlayPlayerListPacket.Entry tab;
        double x;
        float yaw;
        boolean hidden,refuse;
        Stack stack;
        List<byte[]> last=List.of();
        Peer(int id){
            this.id=id;
            tab=new PlayPlayerListPacket.Entry(new UUID(0,id),"peer"+id,List.of(),Optional.empty(),
                    GameMode.SURVIVAL,true,0,Optional.empty(),0,true);
        }

        PreparedWorldPlay.PeerState state(){
            var pos=new Vec3(x,64,0);
            var physics=new AuthoritativeMovement.Physics(pos,ZERO,false,false,false,false,null,false);
            var motion=new AuthoritativeMovement.Snapshot(physics,new AuthoritativeMovement.Angles(yaw,0),
                    AuthoritativeMovement.Profile.SURVIVAL,pos,pos,ZERO,0,0,0,false,0,true,false);
            return new PreparedWorldPlay.PeerState(id,"minecraft:overworld",tab,motion,
                    stack==null?Map.of():Map.of(Equipment.MAINHAND,stack),LiveConsumableEffects.Presentation.EMPTY,
                    0,20,0,0,20);
        }
    }
    private static final PreparedPeerTracking.PeerView<Peer> VIEW=new PreparedPeerTracking.PeerView<>(){
        public OptionalInt listed(Peer p){return OptionalInt.of(p.id);}
        public Optional<PreparedWorldPlay.PeerState> state(Peer p){return Optional.of(p.state());}
        public boolean inLevel(Peer p){return true;}
        public boolean sees(Peer p,PreparedWorldPlay.PeerState target){
            return (p.id==2||p.id==3) && (target.entity()==4||target.entity()==1&&!p.hidden);
        }
        public boolean send(Peer p,List<byte[]> packets){p.last=packets;return !p.refuse;}
    };

    public static void main(String[] args)throws Exception{
        var tracking=new PreparedPeerTracking();
        var a=new Peer(1);var b=new Peer(2);var c=new Peer(3);var d=new Peer(4);
        var peers=List.of(a,b,c,d);
        tracking.update(peers,VIEW);
        tracking.update(peers,VIEW);
        a.x=.25;a.yaw=90;
        tracking.update(peers,VIEW);
        if(b.last!=c.last||!(b.last instanceof SharedPlayPackets))throw new AssertionError("not one shared movement batch");
        packets(b,move(1,1024,64),head(1,64));
        b.last.getFirst()[0]^=7;
        packets(c,move(1,1024,64),head(1,64));

        tracking.update(peers,VIEW);
        c.refuse=true;a.x=.5;a.yaw=180;d.x=.25;d.yaw=90;
        a.stack=new Stack(1,1,List.of());d.stack=new Stack(1,2,List.of());
        tracking.update(peers,VIEW);
        var combined=new byte[][]{move(1,1024,-128),head(1,-128),equipment(a),
                move(4,1024,64),head(4,64),equipment(d)};
        packets(b,combined);packets(c,combined);
        c.refuse=false;
        tracking.update(peers,VIEW);
        packets(b);packets(c,combined); // rejected viewer resumes from its last accepted state

        a.x=.75;a.yaw=270;
        tracking.update(peers,VIEW);
        packets(b,move(1,1024,-64),head(1,-64));packets(c);
        c.hidden=true;
        tracking.update(peers,VIEW);
        packets(b);packets(c,PlayEntityPackets.write(new PlayEntityPackets.Remove(List.of(1))));
        c.hidden=false;
        tracking.update(peers,VIEW);
        if(!tracking.paired(3,1)||!(PlayEntityPackets.read(c.last.get(1)) instanceof PlayEntityPackets.Spawn spawned)
                ||spawned.entity()!=1)throw new AssertionError("re-pair should spawn, not send a cached delta");
        System.out.println("PeerMovementFanoutTest: two subjects, matching recipients, private ordering, rejected sends and re-pair");
    }

    private static byte[] move(int entity,int dx,int yaw)throws Exception{
        var step=new PlayEntityPackets.TrackedDeltaStep(2,new PlayEntityPackets.Offset((short)dx,(short)0,(short)0));
        return PlayEntityPackets.write(new PlayEntityPackets.Delta(entity,false,
                new PlayEntityPackets.SteppedDelta(false,List.of(step)),
                Optional.of(new PlayEntityPackets.PackedAngles((byte)yaw,(byte)0))));
    }
    private static byte[] head(int entity,int yaw)throws Exception{
        return PlayEntityPackets.write(new PlayEntityPackets.Head(entity,(byte)yaw));
    }
    private static byte[] equipment(Peer p)throws Exception{
        return PlayEquipmentPackets.write(p.id,List.of(new PlayEquipmentPackets.Slot(Equipment.MAINHAND,p.stack)));
    }
    private static void packets(Peer p,byte[]... expected){
        if(p.last.size()!=expected.length)throw new AssertionError("peer "+p.id+": "+p.last.size()+" instead of "+expected.length);
        for(int i=0;i<expected.length;i++)if(!Arrays.equals(expected[i],p.last.get(i)))
            throw new AssertionError("peer "+p.id+" packet "+i+": "+java.util.HexFormat.of().formatHex(p.last.get(i))
                    +" instead of "+java.util.HexFormat.of().formatHex(expected[i]));
    }
}
