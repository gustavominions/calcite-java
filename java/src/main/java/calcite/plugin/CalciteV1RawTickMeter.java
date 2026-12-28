package calcite.plugin;

import java.util.function.LongSupplier;

/** Optional raw-wall fallback of the native shared tick budget. CPU groups, service/held clocks
 * and host cutoff are deliberately not inferred from a monotonic reading. */
final class CalciteV1RawTickMeter {
    static final long LIMIT=10_000_000L, SOFT=9_000_000L, BACKSTOP=50_000_000L;
    private final LongSupplier clock;
    private final boolean realAnchor;
    private long tick=-1,spent;
    private boolean mailed;
    CalciteV1RawTickMeter(LongSupplier clock,boolean realAnchor){this.clock=clock;this.realAnchor=realAnchor;}
    void begin(long tick){this.tick=tick;spent=0;mailed=false;}
    void end(){tick=-1;}
    boolean active(long tick){return this.tick==tick;}
    boolean hardSpent(){return spent>=LIMIT;}
    long remainingBackstop(){return Math.max(1,BACKSTOP-spent);}
    long sample(long anchor){return realAnchor?anchor:clock.getAsLong();}
    boolean finish(long from,long ended){
        long elapsed=Math.max(0,sample(ended)-from);
        spent=Math.min(Long.MAX_VALUE-spent,elapsed)+spent;
        return spent>LIMIT;
    }
    long spent(){return spent;}
    boolean allowMail(boolean crowded,boolean behind){
        return !hardSpent()&&(!mailed||spent<SOFT||crowded&&behind);
    }
    void mailed(){mailed=true;}
}
