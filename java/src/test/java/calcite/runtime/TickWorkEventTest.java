package calcite.runtime;

import jdk.jfr.FlightRecorder;
import jdk.jfr.Recording;
import jdk.jfr.consumer.RecordingFile;
import java.nio.file.Files;
import java.util.concurrent.atomic.AtomicInteger;

public final class TickWorkEventTest {
    public static void main(String[] args)throws Exception {
        assert TickWorkEvent.parse(" 12 34 5\n").equals(new TickWorkEvent.Sched(12,34));
        assert TickWorkEvent.parse("0 0 0")==null;
        assert TickWorkEvent.parse("bad 4")==null;
        assert TickWorkEvent.parse("8")==null;
        assert TickWorkEvent.delta(5,9)==0;
        assert TickWorkEvent.delta(19,9)==10;
        assert TickWorkEvent.delta(-1,0)==Long.MAX_VALUE;
        if(!FlightRecorder.isAvailable())System.exit(77);
        var path=Files.createTempFile("calcite-tick-work",".jfr");
        var turns=new AtomicInteger();
        var loop=new TickLoop[1];
        try(var recording=new Recording()) {
            recording.enable(TickWorkEvent.class).withoutThreshold().withoutStackTrace();
            recording.start();
            var rate=new TickRate();
            rate.setRate(200);
            loop[0]=new TickLoop(rate,now->{
                int count=turns.incrementAndGet();
                if(count==2)loop[0].requestStop();
                return count==2;
            });
            loop[0].start();
            loop[0].awaitStopped();
            assert loop[0].failure().isEmpty();
            assert loop[0].completedTicks()==1;
            recording.stop();
            recording.dump(path);
            var events=RecordingFile.readAllEvents(path).stream()
                    .filter(e->e.getEventType().getName().equals("calcite.TickWork")).toList();
            assert events.size()==2:events.size();
            assert !events.getFirst().getBoolean("accepted");
            assert events.getLast().getBoolean("accepted");
            for(var event:events) {
                assert event.getLong("runNanos")>=0;
                assert event.getLong("waitNanos")>=0;
            }
        } finally {
            if(loop[0]!=null)loop[0].close();
            Files.deleteIfExists(path);
        }
    }
}
