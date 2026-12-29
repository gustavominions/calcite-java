package calcite.plugin;

import java.util.function.LongSupplier;

/** Optional raw-wall fallback of the native shared tick budget. CPU groups, service/held clocks
 * and host cutoff are deliberately not inferred from a monotonic reading. */
final class CalciteV1RawTickMeter {
    static final long LIMIT=10_000_000L, SOFT=9_000_000L, BACKSTOP=50_000_000L;
    private final LongSupplier clock;
    private final boolean realAnchor;
    private long tick=-1,spent,cpuSpent;
    private boolean cpuKnown;
    private boolean mailed;
    CalciteV1RawTickMeter(LongSupplier clock,boolean realAnchor){this.clock=clock;this.realAnchor=realAnchor;}
    void begin(long tick){this.tick=tick;spent=0;cpuSpent=0;cpuKnown=realAnchor;mailed=false;}
    void end(){tick=-1;}
    boolean active(long tick){return this.tick==tick;}
    boolean hardSpent(){return spent>=LIMIT;}
    long remainingBackstop(){return Math.max(1,BACKSTOP-spent);}
    long sample(long anchor){return realAnchor?anchor:clock.getAsLong();}
    boolean realDiagnostics(){return realAnchor;}
    CalciteV1Core.RawTickTiming diagnostics(){
        return realAnchor?new CalciteV1Core.RawTickTiming(spent,cpuKnown?cpuSpent:-1,LIMIT,BACKSTOP):null;
    }
    boolean finish(long from,long ended,long cpuBegan,long cpuEnded){
        long elapsed=Math.max(0,sample(ended)-from);
        spent=Math.min(Long.MAX_VALUE-spent,elapsed)+spent;
        // Separate diagnostic only. The original raw wall verdict above is
        // never adjusted with CPU credit and synthetic clocks never provide it.
        if(cpuKnown){
            if(cpuBegan<0||cpuEnded<cpuBegan)cpuKnown=false;
            else cpuSpent+=Math.min(Long.MAX_VALUE-cpuSpent,Math.min(elapsed,cpuEnded-cpuBegan));
        }
        return spent>LIMIT;
    }
    long spent(){return spent;}
    boolean allowMail(boolean crowded,boolean behind){
        return !hardSpent()&&(!mailed||spent<SOFT||crowded&&behind);
    }
    void mailed(){mailed=true;}
}
