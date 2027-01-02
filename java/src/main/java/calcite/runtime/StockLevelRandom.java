package calcite.runtime;

import calcite.world.WorldgenRandom.Legacy;
import java.util.Objects;
import java.util.random.RandomGenerator;

/** The stock level's authoritative legacy source (D311). Position draws begin independently
 * at the low 32 bits of its initializer; reserve no level random bits for that initial value.
 * The owner keeps this object. Future region work can borrow a detached State, never the stream. */
public final class StockLevelRandom implements RandomGenerator {
    private final Thread owner=Thread.currentThread();
    private final Legacy random;
    private final int blockRandom;

    public StockLevelRandom(long seed){
        random=new Legacy(seed);
        blockRandom=(int)seed;
    }
    /** Native level_random_seed: an explicit base, not ordinarily the world-generation seed. */
    public static long dimensionSeed(long base,String dimension){
        return RegionCounters.mix(base^(long)Objects.requireNonNull(dimension).hashCode());
    }

    public int initialBlockRandom(){check();return blockRandom;}
    public Legacy.State snapshot(){check();return random.snapshot();}
    /** Commit a private verified live-tree trial into this actual owner. */
    void commitTreeState(Legacy.State before,Legacy.State after){
        check();
        if(!random.snapshot().equals(before)||before.hasGaussian()!=after.hasGaussian()||
                Double.doubleToRawLongBits(before.gaussian())!=Double.doubleToRawLongBits(after.gaussian()))
            throw new IllegalStateException("tree random lost its live source");
        random.restore(after);
    }
    /** One admitted dropper's detached selection, after its actual row receipt.
     * The bounded int draws never alter the cached Gaussian. */
    void commitDropperState(Legacy.State before,Legacy.State after){
        check();
        if(!random.snapshot().equals(before)||before.hasGaussian()!=after.hasGaussian()||
                Double.doubleToRawLongBits(before.gaussian())!=Double.doubleToRawLongBits(after.gaussian()))
            throw new IllegalStateException("dropper random lost its live source");
        random.restore(after);
    }
    /** A selected ordinary crop's bounded draws, committed only after its
     * real held source reads were accepted and before any physical setter. */
    void commitCropState(Legacy.State before,Legacy.State after){
        check();
        if(!random.snapshot().equals(before)||before.hasGaussian()!=after.hasGaussian()||
                Double.doubleToRawLongBits(before.gaussian())!=Double.doubleToRawLongBits(after.gaussian()))
            throw new IllegalStateException("crop random lost its live source");
        random.restore(after);
    }
    @Override public int nextInt(){check();return random.nextInt();}
    @Override public int nextInt(int bound){check();return random.nextInt(bound);}
    @Override public long nextLong(){check();return random.nextLong();}
    @Override public boolean nextBoolean(){check();return random.nextBoolean();}
    @Override public float nextFloat(){check();return random.nextFloat();}
    @Override public double nextDouble(){check();return random.nextDouble();}
    @Override public double nextGaussian(){check();return random.nextGaussian();}

    /** Preserve java.util.Random's byte grouping for existing RandomGenerator consumers. */
    @Override public void nextBytes(byte[] bytes){
        check();Objects.requireNonNull(bytes);
        for(int i=0;i<bytes.length;){
            int bits=random.nextInt(),n=Math.min(bytes.length-i,Integer.BYTES);
            while(n-->0){bytes[i++]=(byte)bits;bits>>=8;}
        }
    }
    private void check(){if(Thread.currentThread()!=owner)throw new IllegalStateException("stock level random requires its owner");}
}
