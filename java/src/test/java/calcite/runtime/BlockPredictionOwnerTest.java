package calcite.runtime;

import calcite.game.AuthoritativeMovement.Mode;
import calcite.game.BlockPos;
import calcite.game.Mining;
import calcite.game.PlayerBlockUse;
import calcite.game.PlayerDigging;
import calcite.game.PlayerPose;
import calcite.game.Vec3;
import calcite.wire.PlayBlockActionPackets;
import calcite.wire.PlayBlockUsePackets;
import java.util.ArrayList;
import java.util.Objects;
import java.util.OptionalInt;

/** Both wire ingress bindings can receive in one owner tick, while the client sees only the max ACK. */
public final class BlockPredictionOwnerTest {
    private static final BlockPos DISTANT=new BlockPos(100,0,100);
    private static final Vec3 FEET=new Vec3(.5,0,.5);

    public static void main(String[] args)throws Exception{
        var mining=Mining.Blocks.builtin();
        var route=new PlayDigIngress(effects->new PlayerDigging(new PlayerDigging.World(){
            public PlayerDigging.View player(){
                return new PlayerDigging.View(7,0,true,FEET,PlayerPose.STANDING,1,4.5,Mode.SURVIVAL,false,true,0);
            }
            public PlayerDigging.Equipment equipment(){throw new AssertionError("distant dig cannot inspect equipment");}
            public PlayerDigging.Cell state(int dimension,BlockPos p){throw new AssertionError("distant dig cannot inspect block");}
            public int maximumY(int dimension){return 319;}
            public PlayerDigging.BreakOutcome breakBlock(PlayerDigging.Target target){throw new AssertionError("distant dig cannot break");}
            public void sendAck(PlayerDigging.View player,int sequence){effects.acknowledge(sequence);}
        },mining),effects->new PlayerBlockUse<Integer,Void>(new PlayerBlockUse.World<>(){
            public PlayerBlockUse.View player(){return new PlayerBlockUse.View(0,true,FEET,PlayerPose.STANDING,1,4.5,Mode.SURVIVAL,false,false,false);}
            public Integer held(PlayerBlockUse.Hand hand){return null;}
            public OptionalInt blockAt(int dimension,BlockPos p){throw new AssertionError("distant use cannot inspect block");}
            public int minimumY(int dimension){return -64;}
            public int maximumY(int dimension){return 319;}
            public String itemId(Integer stack){throw new AssertionError("distant use cannot resolve item");}
            public Void preparePlacement(PlayerBlockUse.Interaction<Integer> click){throw new AssertionError("distant use cannot prepare");}
            public PlayerBlockUse.BlockResult useWithItem(PlayerBlockUse.Interaction<Integer> click,Void p,PlayerBlockUse.Effects<Integer> e){throw new AssertionError();}
            public PlayerBlockUse.BlockResult useWithoutItem(PlayerBlockUse.Interaction<Integer> click,Void p,PlayerBlockUse.Effects<Integer> e){throw new AssertionError();}
            public boolean useItem(PlayerBlockUse.Interaction<Integer> click,Void p,PlayerBlockUse.Effects<Integer> e){throw new AssertionError();}
            public void sendBlockIn(int dimension,BlockPos p){throw new AssertionError("distant use cannot restate block");}
            public void acknowledge(int sequence){effects.acknowledge(sequence);}
        }));
        var bodies=new ArrayList<byte[]>();
        route.attach();route.beginNetworkTick(bodies::add,p->true);
        route.receive(PlayBlockUsePackets.USE_ITEM_ON_PACKET_ID,PlayBlockUsePackets.write(
                new PlayBlockUsePackets.UseItemOn(0,DISTANT.pack(),1,.5f,1,.5f,false,false,104)),bodies::add,p->true);
        route.receive(PlayBlockActionPackets.ACTION_PACKET_ID,PlayBlockActionPackets.writeAction(
                new PlayBlockActionPackets.PlayerAction(0,DISTANT.pack(),1,102)),bodies::add,p->true);
        equal(bodies.size(),0);
        route.beginNetworkTick(bodies::add,p->true);
        equal(bodies.size(),1);
        equal(PlayBlockActionPackets.readResponse(bodies.getFirst()),new PlayBlockActionPackets.Ack(104));
        route.beginNetworkTick(bodies::add,p->true);
        equal(bodies.size(),1);
        System.out.println("Mixed owner block prediction: one max sequence ACK after digging and placement, no repeat");
    }
    private static void equal(Object actual,Object want){
        if(!Objects.equals(actual,want))throw new AssertionError(actual+" != "+want);
    }
}
