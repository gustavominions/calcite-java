package calcite.runtime;

import calcite.wire.PacketWriter;
import calcite.wire.ProtocolException;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;

/** Native startup tag 77 is an empty metadata frame, not a pending owner event. */
public final class RegionalReplaySettingTest {
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("regional-replay-setting");
        try{
            for(boolean enabled:new boolean[]{false,true}){
                var file=root.resolve(enabled?"on":"off");
                try(var tape=ReplayInputTape.record(file)){eq(tape.parallelRegions(enabled),enabled);tape.tick(42);}
                var read=CalciteInputLog.decode(Files.readAllBytes(file));eq(read.parallelRegions(),enabled);
                eq(read.records().stream().map(CalciteInputLog.Record::tag).toList(),List.of(ReplayInputTape.TICK));
                try(var tape=ReplayInputTape.replay(file)){
                    eq(tape.recordedParallelRegions(),enabled);eq(tape.parallelRegions(!enabled),enabled);eq(tape.nextInput().orElseThrow().time(),42L);
                }
                if(enabled){
                    var destination=root.resolve("must-not-copy");
                    try{ReplayDriver.run(file,destination,null,(path,tape)->{throw new AssertionError("created replay environment");});
                        throw new AssertionError("regional replay silently used whole owner");}
                    catch(IOException expected){eq(expected.getMessage(),"parallel-regions replay requires the regional world executor");}
                    eq(Files.exists(destination),false);
                }
            }
            var raw=new CalciteInputLog.Recording();byte[] header=raw.take();
            var valid=new PacketWriter().raw(header).u8(77).varInt(0).u8(77).varInt(0).toByteArray();
            eq(CalciteInputLog.decode(valid).parallelRegions(),true); // native parser accepts repeated empty markers
            var bad=new PacketWriter().raw(header).u8(77).varInt(1).u8(1).toByteArray();
            try{CalciteInputLog.decode(bad);throw new AssertionError("nonempty marker accepted");}
            catch(ProtocolException expected){eq(expected.getMessage(),"invalid parallel regions record");}
            var on=new CalciteInputLog.Recording();on.startupParallelRegions(true);
            eq(Arrays.equals(on.take(),new PacketWriter().raw(header).u8(77).varInt(0).toByteArray()),true);
            System.out.println("native tag 77 exact bytes, legacy absence off, replay takes recorded setting, invalid enabled replay refused before copy");
        }finally{try(var walk=Files.walk(root)){for(var path:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(path);}}
    }
}
