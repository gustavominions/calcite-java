package calcite.runtime;

import jdk.jfr.FlightRecorder;
import jdk.jfr.Recording;
import jdk.jfr.consumer.RecordingFile;
import java.io.IOException;
import java.nio.file.Files;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

public final class TickPhaseEventTest {
    public static void main(String[] args)throws Exception {
        if(!FlightRecorder.isAvailable())System.exit(77);
        var path=Files.createTempFile("calcite-tick-phases",".jfr");
        try(var recording=new Recording()) {
            recording.enable(TickPhaseEvent.class).withoutThreshold().withoutStackTrace();
            recording.start();
            var calls=new AtomicInteger();
            var owner=new WholeRegions<>(new Object(),new WholeRegions.Work<Object>() {
                public boolean packets(Object ignored,long now){return calls.incrementAndGet()>1;}
                public void global(Object ignored,long now){}
                public void world(Object ignored,long now)throws IOException {
                    if(now==3)throw new IOException("failed world");
                }
                public RegionScheduler.Placement barrier(Object ignored){return RegionScheduler.Placement.empty();}
            });
            assert !owner.tick(1);
            assert owner.tick(2);
            try {
                owner.tick(3);
                throw new AssertionError("world failure lost");
            } catch(IOException expected){assert expected.getMessage().equals("failed world");}
            recording.stop();
            recording.dump(path);
            var actual=RecordingFile.readAllEvents(path).stream()
                    .filter(e->e.getEventType().getName().equals("calcite.TickPhase"))
                    .map(e->e.getString("phase")+":"+e.getBoolean("accepted")).toList();
            assert actual.equals(List.of("packets:false","packets:true","global:true","world:true","barrier:true",
                    "finish:true","packets:true","global:true","world:false")):actual;
        } finally {Files.deleteIfExists(path);}
    }
}
