package calcite.runtime;

import calcite.wire.PlayJoinPackets;
import calcite.wire.PlayJoinPackets.*;
import calcite.wire.NbtCodec.*;
import calcite.world.BlockPos;
import java.util.*;

public final class JoinWirePrefixTest {
    static void eq(Object x,Object want){if(!Objects.equals(x,want))throw new AssertionError(x+" != "+want);}
    public static void main(String[] args)throws Exception{
        var dims=List.of(new JoinWirePrefix.Dimension("overworld",0,-63,Difficulty.EASY,true,false),
                new JoinWirePrefix.Dimension("the_end",2,0,Difficulty.HARD,false,true),
                new JoinWirePrefix.Dimension("the_nether",1,32,Difficulty.NORMAL,false,false));
        var settings=new JoinWirePrefix.Settings(false,72,10,4,false,true,true,true,false);
        var fields=new CompoundTag(Map.of("PortalCooldown", new IntTag(51), "LastDeathLocation",
                new CompoundTag(Map.of("dimension", new StringTag("the_end"), "pos",new IntArrayTag(new int[]{-19,67,124})))));
        var player=new PlayerPlacement.Join(new UUID(3,5),77,"minecraft:the_nether",new SavedPlayerPosition.Position(8.0,64.0,2.0),
                new SavedPlayerPosition.Rotation(10,0),GameMode.CREATIVE,Optional.of(GameMode.SURVIVAL),7,
                Abilities.of(GameMode.CREATIVE),true,fields);
        var encoded=JoinWirePrefix.of(player,dims,settings).encode();
        var login=PlayJoinPackets.readLogin(encoded.get(0));
        eq(login,new Login(77,false,List.of("minecraft:overworld","minecraft:the_nether"),72,10,4,false,false,true,
                new SpawnInfo(1,"minecraft:the_nether",GameMode.CREATIVE,Optional.of(GameMode.SURVIVAL),true,
                Optional.of(new GlobalPos("minecraft:the_end",new BlockPos(-19,67,124))),51,32),true,true));
        eq(PlayJoinPackets.readDifficulty(encoded.get(1)),new DifficultyChange(Difficulty.NORMAL,false));
        eq(PlayJoinPackets.readAbilities(encoded.get(2)),Abilities.of(GameMode.CREATIVE));
        eq(PlayJoinPackets.readHeldSlot(encoded.get(3)),7);
        System.out.println("Join wire prefix: active levels, overworld flat flag in Nether, saved death/cooldown, exact packet order passed");
    }
}
