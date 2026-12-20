package calcite.runtime;

import calcite.wire.PlayBlockActionPackets;
import calcite.wire.PlayLevelInfoPackets;
import calcite.world.BlockPos;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

public final class LiveWorldAgePhaseTest {
    private static final long AGE=5_000_000_019L;
    private static final PlayBlockActionPackets.Update BLOCK=new PlayBlockActionPackets.Update(new BlockPos(1,64,2).pack(),1);
    private static final class World implements PreparedCohortService.TicketedWorld {
        final List<String> trace=new ArrayList<>();
        final List<byte[]> outbound=new ArrayList<>();
        long age=AGE;
        boolean frozen;
        byte[] block;
        @Override public TicketedStockLevel level(){throw new AssertionError("use the world owner settle");}
        @Override public void settleBeforeGlobalPhase(){trace.add("settle");}
        @Override public Optional<byte[]> periodicTime(long tick)throws IOException {
            trace.add("age");
            return PlayWorldAgeSync.packet(tick,age);
        }
        @Override public void tick()throws IOException {
            trace.add("world");
            if(!frozen){
                age++;
                block=PlayBlockActionPackets.writeResponse(BLOCK);
            }
        }
        @Override public void close(){}
        void runAt(long tick)throws IOException {
            PreparedCohortService.runWorldPhase(this,tick,batch->{
                trace.add("publish age");
                outbound.addAll(batch);
            });
            // A scheduled block update from the world is drained in its publication phase.
            if(block!=null){
                trace.add("publish block");
                outbound.add(block);
            }
        }
    }

    private static void eq(Object got,Object expected){
        if(!Objects.equals(got,expected))throw new AssertionError(got+" != "+expected);
    }
    private static void periodic(long tick,boolean frozen)throws IOException {
        var world=new World();
        world.frozen=frozen;
        world.runAt(tick);
        eq(world.trace,frozen?List.of("settle","age","publish age","world")
                :List.of("settle","age","publish age","world","publish block"));
        eq(world.outbound.size(),frozen?1:2);
        eq(HexFormat.of().formatHex(world.outbound.getFirst()),"74000000012a05f21300");
        eq(PlayLevelInfoPackets.readTime(world.outbound.getFirst()),new PlayLevelInfoPackets.Time(AGE,List.of()));
        eq(world.age,frozen?AGE:AGE+1);
        if(!frozen)eq(PlayBlockActionPackets.readResponse(world.outbound.getLast()),BLOCK);
    }
    public static void main(String[] args)throws Exception {
        periodic(20,false);
        periodic(40,true);
        var ordinary=new World();
        ordinary.runAt(21);
        eq(ordinary.trace,List.of("settle","age","world","publish block"));
        eq(ordinary.outbound.size(),1);
        System.out.println("live age phase: pinned periodic age precedes same-turn scheduled block publication");
    }
}
