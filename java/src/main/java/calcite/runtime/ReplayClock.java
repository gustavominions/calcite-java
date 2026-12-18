package calcite.runtime;

/** Wall vs server-driven time for rig/session replay, from rig/tick_clock.calx. */
public final class ReplayClock {
    public static final long TICK_NS=50_000_000, EDGE_NS=1_000_000;
    private final boolean unpaced;
    private boolean playing,closed;
    private long start,ticks,atClose,closedWall;
    public ReplayClock(boolean unpaced){this.unpaced=unpaced;}
    public void play(long wall){if(!playing){start=wall+2*EDGE_NS;playing=true;}}
    public void ticked(){ticks++;}
    public boolean byTicks(){return unpaced&&playing&&!closed;}
    public long heard(long wall){return closed?atClose+(wall-closedWall):byTicks()?start+ticks*TICK_NS+EDGE_NS:wall;}
    public long due(long wall){return byTicks()?start+ticks*TICK_NS-EDGE_NS:heard(wall);}
    public void close(long wall){if(byTicks()){atClose=heard(wall);closedWall=wall;closed=true;}}
    public static final class JoinTimes {
        private int read;
        public boolean timed(boolean loaded){if(loaded&&read<2)read++;return read>=2;}
    }
}
