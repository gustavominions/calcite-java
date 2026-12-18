package calcite.game;

import calcite.wire.PlayPlayerAbilitiesRequest;
import calcite.wire.ProtocolException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Objects;

import static calcite.game.AuthoritativeMovement.*;

public final class PlayFlightIngressTest {
    public static void main(String[] args)throws Exception{
        var survival=new AuthoritativeMovement(new Idle(),new Vec3(.5,64,.5),new Angles(0,0));
        var allowed=new AuthoritativeMovement(new Idle(),new Vec3(.5,64,.5),new Angles(0,0));
        var survivalRoute=new PlayMotionBinding(survival,()->Rules.DEFAULT,()->true,false,true);
        var creativeRoute=new PlayMotionBinding(allowed,()->Rules.DEFAULT,()->true,false,true);
        var off=new PlayMotionBinding(allowed,()->Rules.DEFAULT,()->true);
        if(off.ownsFlightInput()||PlayMotionBinding.supports(PlayPlayerAbilitiesRequest.ID))
            throw new AssertionError("flight ingress should not have a default motion dispatch route");
        int count=0;
        try(var input=PlayFlightIngressTest.class.getResourceAsStream("/calcite/wire/flight-ingress-779.txt")){
            for(String line:new String(Objects.requireNonNull(input).readAllBytes(),StandardCharsets.UTF_8).lines().toList()){
                var row=line.split(" ");
                int raw=Integer.parseInt(row[0]);
                same(raw,count++);
                byte[] wire=HexFormat.of().parseHex(row[1]);
                var request=PlayPlayerAbilitiesRequest.read(wire);
                same(request.flags(),raw);
                same(Arrays.equals(request.encode(),wire),true);
                same(request.wantsFlight(),Boolean.valueOf(row[3]));
                // Both initial values prove overwrite without trusting any other client flag.
                for(boolean wasFlying:new boolean[]{false,true}){
                    apply(survival,survivalRoute,wire,false,wasFlying,Boolean.parseBoolean(row[2]));
                    apply(allowed,creativeRoute,wire,true,wasFlying,Boolean.parseBoolean(row[3]));
                }
            }
        }
        same(count,256);
        byte[] valid=new PlayPlayerAbilitiesRequest(255).encode();
        for(int n=0;n<valid.length;n++){byte[] truncated=Arrays.copyOf(valid,n);reject(()->creativeRoute.receiveFlightRequest(truncated));}
        reject(()->creativeRoute.receiveFlightRequest(Arrays.copyOf(valid,valid.length+1)));
        reject(()->creativeRoute.receiveFlightRequest(new byte[]{0,2}));
        var before=allowed.snapshot();
        try{off.receiveFlightRequest(valid);throw new AssertionError("disabled owner accepted flight request");}
        catch(IllegalStateException disabled){same(allowed.snapshot(),before);}
        System.out.println("Play flight request: 256 exact native flag bodies, 1,024 authority transitions, no opt-in by default or extra packet data.");
    }

    private static void apply(AuthoritativeMovement m,PlayMotionBinding route,byte[] wire,boolean mayFly,
                              boolean wasFlying,boolean expected)throws Exception{
        var profile=new Profile(mayFly?Mode.CREATIVE:Mode.SURVIVAL,new Abilities(wasFlying,mayFly,.5f),
                new Posture(false,false,false,false,true),Body.PLAYER);
        m.profile(profile);
        var prior=m.snapshot();
        var receive=route.receiveFlightRequest(wire);
        same(receive.snapshot().profile(),new Profile(profile.mode(),new Abilities(expected,mayFly,.5f),profile.posture(),profile.body()));
        same(receive.result(),null);same(receive.correctionPacket(),null);same(receive.disconnectKey(),null);
        same(receive.snapshot().physics(),prior.physics());
        same(receive.snapshot().loaded(),false);
        same(receive.snapshot().tick(),prior.tick());
        same(receive.snapshot().awaitingTeleport(),prior.awaitingTeleport());
    }

    private static final class Idle implements World {
        public Physics simulate(Snapshot o,Vec3 d,boolean g){throw new AssertionError("an ability request cannot simulate a move");}
        public boolean boxFree(Snapshot s,Aabb b){throw new AssertionError("an ability request cannot touch collision");}
        public boolean collidesWithAnythingNew(Snapshot s,Aabb old,Vec3 to){throw new AssertionError("an ability request cannot touch collision");}
        public boolean noBlocksAround(Snapshot s){throw new AssertionError("an ability request cannot touch collision");}
    }
    @FunctionalInterface private interface Checked{void run()throws Exception;}
    private static void reject(Checked code)throws Exception{
        try{code.run();throw new AssertionError("malformed ability request accepted");}
        catch(ProtocolException expected){/* rejected before mutating movement */}
    }
    private static void same(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
}
