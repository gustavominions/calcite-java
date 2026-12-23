package calcite.runtime;

import calcite.game.Aabb;
import calcite.game.BodyKinematics;
import calcite.game.ExperienceOrb;
import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlayEntityPackets;
import calcite.wire.TcpFrameCodec;
import calcite.world.ChunkPos;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.*;

public final class OrbFollowerWireTest {
    private static final ChunkPos CHUNK=new ChunkPos(0,0);
    private static final class Air implements LiveItemEntities.World,ExperienceOrb.World {
        public boolean available(ChunkPos pos){return CHUNK.equals(pos);}
        public LiveItemEntities.Move move(Vec3 p,Vec3 v){return new LiveItemEntities.Move(p,v,false);}
        public LiveItemEntities.Fluid fluid(Vec3 p){return LiveItemEntities.Fluid.NONE;}
        public double groundFriction(Vec3 p){return .6;}
        public int minY(){return -64;}
        public List<BodyKinematics.Contact> blocks(Aabb box){return List.of();}
    }
    private static ListTag xyz(double x,double y,double z){
        return new ListTag(6,List.of(new DoubleTag(x),new DoubleTag(y),new DoubleTag(z)));
    }
    private static ExperienceOrb.Player body(double x,long life){
        return new ExperienceOrb.Player(9,life,new Vec3(x,64,.5),0,false,false);
    }
    public static void main(String[] args)throws Exception{
        var roster=new LiveExperienceOrbs.Roster();
        var here=new LiveExperienceOrbs(new Air(),()->11,UUID::randomUUID,new HashSet<>());
        var there=new LiveExperienceOrbs(new Air(),()->12,UUID::randomUUID,new HashSet<>());
        here.bindRoster(roster,"minecraft:overworld");there.bindRoster(roster,"minecraft:the_nether");
        var root=new CompoundTag(Map.of("id",new StringTag("minecraft:experience_orb"),
                "UUID",new IntArrayTag(new int[]{1,2,3,4}),"Pos",xyz(4.5,64,.5),"Motion",xyz(0,0,0),
                "Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))),"NoGravity",new ByteTag((byte)1),
                "Value",new ShortTag((short)3)));
        require(here.load(root,CHUNK),"stock orb load");
        var tracker=new LiveOrbTracker(1);var witness=new Vec3(8,64,8);
        var frame=TcpFrameCodec.uncompressed();var loop=InetAddress.getLoopbackAddress();
        try(var server=new ServerSocket(0,1,loop);var client=new Socket(loop,server.getLocalPort());var peer=server.accept()){
            client.setSoTimeout(3000);
            var out=peer.getOutputStream();var in=client.getInputStream();
            for(byte[] packet:tracker.refresh(here.views(),List.of(),witness,c->true))frame.write(out,packet);
            require(PlayEntityPackets.read(frame.read(in)) instanceof PlayEntityPackets.Spawn,"paired");
            require(frame.read(in)!=null,"metadata");
            double speed=0;
            for(int i=0;i<5;i++){
                switch(i){
                    case 0 -> here.viewer(body(.5,3));
                    case 1 -> {there.viewer(body(6,3));here.forgetPlayer(9);} // delayed release from old level
                    case 2 -> {} // retained in the other level
                    case 3 -> there.forgetPlayer(9);
                    case 4 -> there.viewer(body(4,4)); // reused id, never a new local target
                }
                here.tick(List.of(CHUNK),List.of(),i,c->{throw new AssertionError("unexpected chunk migration");});
                var packets=tracker.refresh(here.views(),List.of(),witness,c->true);
                require(packets.size()==2,"position & velocity "+i);
                for(byte[] packet:packets)frame.write(out,packet);
                require(PlayEntityPackets.read(frame.read(in)) instanceof PlayEntityPackets.Sync,"sync");
                double now=((PlayEntityPackets.Velocity)PlayEntityPackets.read(frame.read(in))).motion().x();
                if(i==0)require(now<0,"pulled west");
                if(i==1)require(now>0,"reversed in departure tick");
                if(i==2)require(now>speed,"keeps following across levels");
                if(i>=3)require(now>0&&now<speed,"coasts without removed body or distant replacement");
                speed=now;
            }
        }
        System.out.println("orb follower: 12 TCP frames, same-tick cross-level turn, removal and replacement");
    }
    private static void require(boolean ok,String reason){if(!ok)throw new AssertionError(reason);}
}
