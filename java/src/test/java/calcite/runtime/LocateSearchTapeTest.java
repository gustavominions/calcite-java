package calcite.runtime;

import calcite.game.BlockPos;
import calcite.world.ChunkPos;
import calcite.wire.NbtCodec;
import calcite.wire.ProtocolException;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import static calcite.runtime.LocateSearchTape.Stage.*;

/** Checks the CAL-3075 tag against bytes written by Calx's own write_nearest/scan/entries. */
public final class LocateSearchTapeTest {
    private static final String FOUND="01c8010101ffffffff0f408087a70e0103fcffffff0f126d696e6563726166743a666f7274726573730701010180e497d01202036f6e650374776f01057468726565b5b8f0fe2d01010007612073746172740201feffffff0ffdffffff0f0402050609030003000000000009f9ffffff0f081f0500080000001853746f7261676550726f7669646572457863657074696f6e";
    private static final String READ="020201000000ffffffff0f0000000000000001080900";
    private static final Optional<LocateSearchTape.Came> NONE=Optional.empty();
    private static void ok(boolean result){if(!result)throw new AssertionError();}
    private static LocateSearchTape.Found found(){
        return new LocateSearchTape.Found(Optional.of(new BlockPos(-1,64,30_000_000)),Optional.of(new ChunkPos(3,-4)),
                "minecraft:fortress",7,true,true,OptionalLong.of(5_000_000_000L),List.of("one","two"),List.of("three"),
                12_345_678_901L,List.of(new ReplayInputTape.LogLine(1,null,"a start")),List.of(new ChunkPos(1,-2),new ChunkPos(-3,4)),
                List.of(new LocateSearchTape.Scan(new ChunkPos(5,6),true,false,false,Optional.of(new NbtCodec.IntTag(9)),List.of()),
                        new LocateSearchTape.Scan(new ChunkPos(-7,8),false,true,true,Optional.empty(),List.of())));
    }
    private static LocateSearchTape.Found reads(){
        return new LocateSearchTape.Found(Optional.empty(),Optional.empty(),"",-1,false,false,OptionalLong.empty(),
                List.of(),List.of(),0,List.of(),List.of(new ChunkPos(8,9)),List.of());
    }
    public static void main(String[] args)throws Exception{
        Path dir=Files.createTempDirectory("locate-tape-");
        try{
            Path log=dir.resolve("tape");var late=Optional.<LocateSearchTape.Came>of(LocateSearchTape.Late.INSTANCE);
            try(var t=ReplayInputTape.record(log)){
                t.tick(600);ok(t.locateCame(ASKED,1,late).equals(late));ok(t.locateCame(ANSWERED,200,NONE).isEmpty());
                t.tick(650);t.locateCame(ANSWERED,200,Optional.of(found()));t.locateCame(READS,2,Optional.of(reads()));
            }
            var records=CalciteInputLog.decode(Files.readAllBytes(log)).records();ok(records.size()==5);
            ok(records.stream().map(CalciteInputLog.Record::tag).toList().equals(List.of(4,80,4,80,80)));
            ok(HexFormat.of().formatHex(records.get(1).body()).equals("000100"));
            ok(HexFormat.of().formatHex(records.get(3).body()).equals(FOUND));ok(HexFormat.of().formatHex(records.get(4).body()).equals(READ));
            try(var t=ReplayInputTape.replay(log)){
                ok(t.recordedLocateAnswers());ok(t.locateCame(ASKED,1,NONE).isEmpty());
                t.replayTicks((millis,input)->{
                    if(millis==600){ok(t.locateCame(ASKED,0,NONE).isEmpty());ok(t.locateCame(READS,1,NONE).isEmpty());
                        ok(t.locateCame(ASKED,1,NONE).equals(late));ok(t.locateCame(ANSWERED,200,NONE).isEmpty());}
                    else{ok(millis==650);for(int i=0;i<200;i++)ok(t.locateCame(ANSWERED,i,NONE).isEmpty());
                        ok(t.locateCame(ANSWERED,200,late).orElseThrow().equals(found()));
                        ok(t.locateCame(READS,2,NONE).orElseThrow().equals(reads()));}
                });ok(t.ticks()==2&&t.differences()==0);
            }
            // Until there's an actual command/search owner, never materialize a partial private replay.
            Path target=dir.resolve("never-created");try{
                ReplayDriver.run(log,target,null,(copy,tape)->{throw new AssertionError();});throw new AssertionError();
            }catch(IOException expected){ok(expected.getMessage().contains("locate replay requires"));}
            ok(!Files.exists(target));
            Path old=dir.resolve("old");try(var t=ReplayInputTape.record(old)){t.tick(700);}
            try(var t=ReplayInputTape.replay(old)){ok(!t.recordedLocateAnswers());
                t.replayTicks((ms,in)->{ok(ms==700);ok(t.locateCame(ASKED,1,late).isEmpty());});}
            int i=0;for(String bad:List.of("0001","00010000","00010100",FOUND+"00",FOUND.substring(0,FOUND.length()-2),READ.replace("080900","080901"))){
                boolean answer=bad.startsWith("01c801"),read=bad.startsWith("0202");
                var recording=new CalciteInputLog.Recording();recording.add(new CalciteInputLog.Record(80,HexFormat.of().parseHex(bad)));
                Path p=dir.resolve("bad"+i++);Files.write(p,recording.take());
                try(var t=ReplayInputTape.replay(p)){for(int repeat=0;repeat<2;repeat++)try{
                    t.locateCame(answer?ANSWERED:read?READS:ASKED,answer?200:read?2:1,NONE);throw new AssertionError();
                }catch(ProtocolException expected){}}
            }
            System.out.println("CAL-3075: 3 native stage bodies exact; 2 ordered ticks, 200 wrong-stage probes, 6 damaged cuts, old log and pre-copy refusal");
        }finally{try(var paths=Files.walk(dir)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}
