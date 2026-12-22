package calcite.runtime;

import jdk.jfr.Category;
import jdk.jfr.Description;
import jdk.jfr.Event;
import jdk.jfr.EventType;
import jdk.jfr.FlightRecorder;
import jdk.jfr.Label;
import jdk.jfr.Name;
import jdk.jfr.StackTrace;
import jdk.jfr.Threshold;

@Name("calcite.TickPhase")
@Label("Calcite Tick Phase")
@Category({"Calcite","Tick"})
@Description("Wall time spent in one whole-owner tick phase.")
@StackTrace(false)
@Threshold("0 ns")
final class TickPhaseEvent extends Event {
    private static final EventType TYPE=FlightRecorder.isAvailable()?EventType.getEventType(TickPhaseEvent.class):null;

    @Label("Phase") String phase;
    @Label("Accepted") boolean accepted;

    static TickPhaseEvent start(String phase) {
        if(TYPE==null||!TYPE.isEnabled())return null;
        var event=new TickPhaseEvent();
        event.phase=phase;
        event.begin();
        return event;
    }

    void complete(boolean accepted) {
        this.accepted=accepted;
        end();
        commit();
    }
}
