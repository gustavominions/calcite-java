package calcite.plugin;

/** Immutable view of the current admitted stock realm, using the native WorldState flag bits.
 * Dimension type is named in the trusted Java SPI; no guest handle is exposed. */
public record StockWorldState(long time,long day,String dimensionType,int dayLength,int moonPhase,int difficulty,int flags) {
    public static final int RAINING=1, THUNDERING=2, HAS_WEATHER=4,HAS_CLOCK=8,FIXED_TIME=16,
            TIME_RUNNING=32,HARDCORE=64,PVP=128,SPAWNING=256;
    public boolean has(int flag){return (flags&flag)!=0;}
}
