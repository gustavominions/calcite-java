package calcite;

/** Paced-tick deadline for the stock world's metadata checkpoint, independent of game-time freeze. */
final class StockMetadataCheckpoint {
    private static final int SECONDS=300;
    private float rate=20;
    private int remaining=SECONDS*20;

    void rateChanged(float currentRate){
        if(currentRate==rate)return;
        rate=currentRate;
        remaining=Math.min(remaining,interval(rate));
    }

    boolean due(float currentRate,boolean sprinting){
        rateChanged(currentRate);
        if(remaining>0)remaining--;
        // Sprint cadence needs a measured tick average; defer the metadata write until pacing returns.
        if(remaining!=0 || sprinting)return false;
        remaining=interval(rate);
        return true;
    }

    private static int interval(float rate){return Math.max(100,(int)(rate*SECONDS));}
}
