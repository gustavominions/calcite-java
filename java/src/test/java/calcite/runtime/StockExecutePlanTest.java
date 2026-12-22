package calcite.runtime;

import calcite.game.AuthoritativeMovement;
import calcite.game.Vec3;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public final class StockExecutePlanTest {
    private static PreparedCohortService.Player player(int id) {
        var zero=new Vec3(0,0,0);
        var pos=new Vec3(id,64,0);
        var physics=new AuthoritativeMovement.Physics(pos,zero,false,false,false,false,null,false);
        var motion=new AuthoritativeMovement.Snapshot(physics,new AuthoritativeMovement.Angles(0,0),
                AuthoritativeMovement.Profile.SURVIVAL,pos,pos,zero,0,0,0,false,0,true,false);
        return new PreparedCohortService.Player(new UUID(0,id),"peer"+id,id,"minecraft:overworld",motion);
    }

    public static void main(String[] args)throws Exception {
        var a=player(1);
        var b=player(2);
        var list=List.of(a,b);
        var trace=new ArrayList<String>();
        StockExecuteCommand.Dispatcher dispatch=(command,source,players)-> {
            String row=source.name()+" "+source.motion().position().x()+" "+command;
            trace.add(row);
            return Optional.of(List.of(row.getBytes(StandardCharsets.UTF_8)));
        };
        var packets=StockExecuteCommand.execute("execute as @a run execute at @a run say  hello",4,true,
                a,list,null,dispatch).orElseThrow();
        var expected=List.of("peer1 1.0 say  hello","peer1 2.0 say  hello",
                             "peer2 1.0 say  hello","peer2 2.0 say  hello");
        assert trace.equals(expected):trace;
        assert packets.stream().map(p->new String(p,StandardCharsets.UTF_8)).toList().equals(expected);
        trace.clear();
        assert StockExecuteCommand.execute("execute as @a run execute unknown run say no",4,true,
                a,list,null,dispatch).isEmpty();
        assert trace.isEmpty();
        assert StockExecuteCommand.execute("execute run ".repeat(17)+"say yes",4,true,
                a,list,null,dispatch).orElseThrow().size()==1;
        trace.clear();
        assert StockExecuteCommand.execute("execute run ".repeat(18)+"say no",4,true,
                a,list,null,dispatch).isEmpty();
        assert trace.isEmpty();
        assert StockExecuteCommand.execute("execute run say no",1,true,a,list,null,dispatch).isEmpty();
        assert trace.isEmpty();
    }
}
