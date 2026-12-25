package calcite.runtime;

import calcite.wire.*;
import calcite.world.StockGameRules;
import java.util.*;

public final class LiveClientRuleLoginTest {
    private static void eq(Object actual,Object expected){
        if(!Objects.equals(actual,expected))throw new AssertionError(actual+" != "+expected);
    }
    public static void main(String[] args)throws Exception {
        var spawn=new PlayJoinPackets.SpawnInfo(3,"minecraft:the_end",PlayJoinPackets.GameMode.CREATIVE,
                Optional.of(PlayJoinPackets.GameMode.SURVIVAL),false,Optional.empty(),8,64);
        var saved=new PlayJoinPackets.Login(107,false,List.of("minecraft:overworld","minecraft:the_end"),
                12,8,5,false,true,false,spawn,true,true);
        var rules=new StockGameRules(new NbtCodec.CompoundTag(Map.of()),false);
        // All combinations; only these three flags may change, keeping the rest of
        // the already admitted login and the pinned spawn/dimensions unchanged.
        for(int bits=0;bits<8;bits++){
            boolean debug=(bits&1)!=0,respawn=(bits&2)!=0,craft=(bits&4)!=0;
            rules.set("reduced_debug_info",debug?1:0);
            rules.set("immediate_respawn",respawn?1:0);
            rules.set("limited_crafting",craft?1:0);
            var actual=StockGameRuleCommands.currentLogin(saved,rules);
            eq(actual,new PlayJoinPackets.Login(107,false,saved.dimensions(),12,8,5,
                    debug,!respawn,craft,spawn,true,true));
        }
        System.out.println("live login rule snapshot: all 8 flag combinations, identical other fields");
    }
}
