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
    @Label("Split eligible dimensions")
    @Description("World phase only: dimensions with players in separate regions in the previous barrier layout. This is topology, not dispatched parallel work. -1 for other phases.")
    int splitEligibleDimensions;

    static TickPhaseEvent start(String phase,int splitEligibleDimensions) {
        if(TYPE==null||!TYPE.isEnabled())return null;
        var event=new TickPhaseEvent();
        event.phase=phase;
        event.splitEligibleDimensions=splitEligibleDimensions;
        event.begin();
        return event;
    }

    void complete(boolean accepted) {
        this.accepted=accepted;
        end();
        commit();
    }
}
