package calcite.runtime;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import jdk.jfr.Category;
import jdk.jfr.Event;
import jdk.jfr.EventType;
import jdk.jfr.FlightRecorder;
import jdk.jfr.Label;
import jdk.jfr.Name;
import jdk.jfr.StackTrace;
import jdk.jfr.Threshold;
import jdk.jfr.Timespan;

@Name("calcite.TickWork")
@Label("Calcite Tick Work")
@Category({"Calcite","Tick"})
@StackTrace(false)
@Threshold("0 ns")
final class TickWorkEvent extends Event {
    private static final EventType TYPE=FlightRecorder.isAvailable()?EventType.getEventType(TickWorkEvent.class):null;
    private static final boolean LINUX=System.getProperty("os.name","").toLowerCase(Locale.ROOT).equals("linux");
    private static final Path SCHEDSTAT=Path.of("/proc/thread-self/schedstat");

    @Label("Accepted") boolean accepted;
    @Label("Scheduler Counters Available") boolean schedAvailable;
    @Timespan(Timespan.NANOSECONDS) @Label("Thread On CPU") long runNanos;
    @Timespan(Timespan.NANOSECONDS) @Label("Thread Waiting For CPU") long waitNanos;
    private transient Sched before;

    record Sched(long run,long waitNanos) {}

    static Sched parse(String value) {
        String[] fields=value.trim().split("\\s+");
        if(fields.length<2)return null;
        try {
            long run=Long.parseUnsignedLong(fields[0]),wait=Long.parseUnsignedLong(fields[1]);
            return run==0?null:new Sched(run,wait);
        } catch(NumberFormatException invalid) {return null;}
    }

    private static Sched sample() {
        if(!LINUX)return null;
        try {return parse(Files.readString(SCHEDSTAT));}
        catch(IOException|SecurityException unavailable){return null;}
    }

    static long delta(long end,long start) {
        if(Long.compareUnsigned(end,start)<0)return 0;
        long diff=end-start;
        return diff<0?Long.MAX_VALUE:diff;
    }

    static TickWorkEvent start() {
        if(TYPE==null||!TYPE.isEnabled())return null;
        var event=new TickWorkEvent();
        event.before=sample();
        event.begin();
        return event;
    }

    void complete(boolean accepted) {
        end();
        this.accepted=accepted;
        var after=sample();
        if(before!=null&&after!=null) {
            schedAvailable=true;
            runNanos=delta(after.run,before.run);
            waitNanos=delta(after.waitNanos,before.waitNanos);
        }
        commit();
    }
}
