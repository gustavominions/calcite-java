package calcite.runtime;

import calcite.wire.PacketWriter;
import calcite.wire.ProtocolException;
import java.nio.file.*;
import java.util.*;

public final class RecordedLevelSeedTapeTest {
    private static final String OVER="minecraft:overworld",END="minecraft:the_end",NETHER="minecraft:the_nether";
    public static void main(String[] args)throws Exception{
        Path dir=Files.createTempDirectory("level-seed-tape");
        try{
            Path path=dir.resolve("seeds");
            try(var tape=ReplayInputTape.record(path)){
                tape.tick(10);eq(tape.levelSeed(OVER,()->Long.MIN_VALUE),Long.MIN_VALUE);
                eq(tape.levelSeed(END,()->0L),0L);eq(tape.levelSeed(NETHER,()->Long.MAX_VALUE),Long.MAX_VALUE);
                try{tape.levelSeed(OVER,()->99);throw new AssertionError("duplicate runtime seed accepted");}catch(IllegalStateException expected){}
                tape.tick(20);
            }
            var records=CalciteInputLog.decode(Files.readAllBytes(path)).records();
            eq(records.stream().map(CalciteInputLog.Record::tag).toList(),List.of(4,247,247,247,4));
            for(int i=0;i<3;i++){
                var name=List.of(OVER,END,NETHER).get(i);var seed=new long[]{Long.MIN_VALUE,0,Long.MAX_VALUE}[i];
                if(!Arrays.equals(records.get(i+1).body(),body(name,seed)))throw new AssertionError("runtime seed bytes");
            }
            try(var tape=ReplayInputTape.replay(path)){
                reject(()->tape.levelSeed(NETHER,RecordedLevelSeedTapeTest::unexpectedEntropy));
                eq(tape.levelSeed(OVER,RecordedLevelSeedTapeTest::unexpectedEntropy),Long.MIN_VALUE);
                reject(()->tape.levelSeed(OVER,RecordedLevelSeedTapeTest::unexpectedEntropy));
                eq(tape.levelSeed(END,RecordedLevelSeedTapeTest::unexpectedEntropy),0L);
                eq(tape.levelSeed(NETHER,RecordedLevelSeedTapeTest::unexpectedEntropy),Long.MAX_VALUE);
                reject(()->tape.levelSeed("minecraft:missing",RecordedLevelSeedTapeTest::unexpectedEntropy));
                var ticks=new ArrayList<Long>();tape.replayTicks((ms,input)->ticks.add(ms));
                eq(ticks,List.of(10L,20L));eq(tape.differences(),0L);
            }
            try(var tape=ReplayInputTape.replay(path)){
                tape.levelSeed(OVER,RecordedLevelSeedTapeTest::unexpectedEntropy);
                tape.replayTicks((ms,input)->{});
                eq(tape.differences(),1L);
                eq(tape.firstDifference().orElseThrow().message(),"unconsumed recorded level seed");
            }
            // Legacy logs remain readable; absence is not a claim of deterministic seed replay.
            Path old=dir.resolve("old");try(var tape=ReplayInputTape.record(old)){tape.tick(30);}
            try(var tape=ReplayInputTape.replay(old)){
                eq(tape.levelSeed(OVER,()->42L),42L);tape.replayTicks((ms,input)->eq(ms,30L));
            }
            Path late=dir.resolve("late");try(var tape=ReplayInputTape.record(late)){
                tape.playJoined(1,new UUID(0,1));
                try{tape.levelSeed(OVER,()->13);throw new AssertionError("late seed accepted");}catch(IllegalStateException expected){}
            }
            int i=0;
            for(var bad:List.of(
                    List.of(new CalciteInputLog.Record(247,body(OVER,1)),new CalciteInputLog.Record(247,body(OVER,2))),
                    List.of(new CalciteInputLog.Record(247,body("bad dimension",1))),
                    List.of(new CalciteInputLog.Record(247,Arrays.copyOf(body(OVER,3),5))),
                    List.of(new CalciteInputLog.Record(241,new byte[0]),new CalciteInputLog.Record(247,body(OVER,4))))){
                var written=new CalciteInputLog.Recording();for(var rec:bad)written.add(rec);
                var dest=dir.resolve("invalid"+i++);Files.write(dest,written.take());
                reject(()->{try(var tape=ReplayInputTape.replay(dest)){}});
            }
            System.out.println("runtime seed metadata: three signed 64-bit values/ordered startup, two original ticks, no replay entropy, duplicates/missing/order/late/malformed/unused refused, legacy readable");
        }finally{try(var paths=Files.walk(dir)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
    private static long unexpectedEntropy(){throw new AssertionError("replay sampled system entropy");}
    private static byte[] body(String dimension,long seed){return new PacketWriter().string(dimension,256).i64(seed).toByteArray();}
    private interface Checked {void run()throws Exception;}
    private static void reject(Checked work)throws Exception{try{work.run();throw new AssertionError("expected refusal");}catch(ProtocolException wanted){}}
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
}
