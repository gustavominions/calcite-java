package calcite.game;

import calcite.game.BlockPos.ChunkPos;
import calcite.game.ScheduledBlockTicks.Saved;
import java.util.*;

/** Native #1739 TickQueues idle drain witness, through Java's actual whole-level
 * queue. The native region mode is deliberately not simulated here. */
public final class IdleScheduledDrainOrderTest {
    public static void main(String[] args){
        var q=new ScheduledBlockTicks();
        int[] insert={0,-64,63,64,-65,2};
        // Actual native OpenHashSet iteration recorded by the native witness.
        int[] iteration={0,63,64,-64,-65,2};
        Set<ChunkPos> ticking=new HashSet<>();
        for(int x:insert){var pos=new ChunkPos(x,0);q.register(pos);ticking.add(pos);}
        for(int x:iteration)eq(q.unload(new ChunkPos(x,0),0),Optional.of(List.of()));
        var trace=new ArrayList<String>();
        trace.add("regional=false,trim=false");
        for(int x:iteration){
            var pos=new ChunkPos(x,0);
            trace.add("input,"+pos.pack());
            q.register(pos,List.of(new Saved(1,new BlockPos(x*16,64,0),1,0)));
            q.unpack(pos,10);
        }
        for(int turn=0;turn<3;turn++){
            for(var owned:q.collect(11,2,ticking,true)){
                var t=owned.tick();
                trace.add("drain,"+turn+","+owned.chunk().pack()+","+t.kind()+","+t.position().x()+","+
                        t.position().y()+","+t.position().z()+","+t.trigger()+","+t.priority()+","+t.order());
            }
        }
        eq(q.count(),0L);
        eq(q.nextTicks(),List.of());
        var got=String.join("\n",trace)+"\n";
        String nativeWhole="""
                regional=false,trim=false
                input,0
                input,63
                input,64
                input,4294967232
                input,4294967231
                input,2
                drain,0,0,1,0,64,0,11,0,-1
                drain,0,2,1,32,64,0,11,0,-1
                drain,1,63,1,1008,64,0,11,0,-1
                drain,1,4294967231,1,-1040,64,0,11,0,-1
                drain,2,64,1,1024,64,0,11,0,-1
                drain,2,4294967232,1,-1024,64,0,11,0,-1
                """;
        eq(got,nativeWhole);
        if(args.length==1&&args[0].equals("--trace"))System.out.print(got);
        else System.out.println("native capped drain: 6 exact saved ticks after idle unload and reload");
    }
    private static void eq(Object actual,Object expected){
        if(!Objects.equals(actual,expected))throw new AssertionError(actual+" != "+expected);
    }
}
