package calcite;

/** Server-tick deadline for the stock world's metadata checkpoint, independent of freeze. */
final class StockMetadataCheckpoint {
    private int remaining=6000;

    void bringForward(int interval){
        remaining=Math.min(remaining,interval);
    }

    boolean due(int nextInterval){
        if(--remaining>0)return false;
        remaining=nextInterval;
        return true;
    }
}
