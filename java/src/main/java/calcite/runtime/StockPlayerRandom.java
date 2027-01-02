package calcite.runtime;

import calcite.world.WorldgenRandom.Legacy;
import java.util.Objects;
import java.util.random.RandomGenerator;

/** The ordinary stock Player.random retained after Ready.spawn's
 * constructor. Level sound/loot, replay and worldgen streams are not this
 * player's private LegacyRandom. This value is transient, never player NBT. */
final class StockPlayerRandom implements RandomGenerator {
    record Constructed(float yaw,Legacy.State state){}
    static Constructed construct(long seed){
        var random=new Legacy(seed);
        // Native Entity UUID (ignored in favor of profile UUID), then
        // LivingEntity's constructor yaw. Respawn uses these same draws
        // on the discarded freshly allocated constructor ID.
        random.nextLong();random.nextLong();
        float yaw=random.nextFloat()*360F;
        return new Constructed(yaw,random.snapshot());
    }

    private final Thread owner=Thread.currentThread();
    private Legacy current;
    private BodyLoan lent;
    private boolean precise=true;
    StockPlayerRandom(Legacy.State state){current=Legacy.fromState(Objects.requireNonNull(state));}
    private void check(){if(Thread.currentThread()!=owner)throw new IllegalStateException("foreign stock player random owner");}
    private Legacy stream(){
        check();if(lent!=null)throw new IllegalStateException("player random lent to its body");
        if(current==null)throw new IllegalStateException("retired stock player random");return current;
    }
    Legacy.State snapshot(){return stream().snapshot();}
    boolean available(){check();return current!=null;}
    boolean precise(){return available()&&precise;}
    // Still the same current private stream, but an older approximate
    // player algorithm may have consumed a different number of draws.
    void unproved(){check();precise=false;}
    void replace(Legacy.State state){check();if(lent!=null)throw new IllegalStateException("player body still lent");current=Legacy.fromState(Objects.requireNonNull(state));precise=true;}
    void retire(){check();if(lent!=null)throw new IllegalStateException("player body still lent");current=null;precise=false;}

    /** Native body_of copies the current private random and body_back
     * restores the resulting cursor before the player's later callbacks.
     * A dry body never draws, so no second Legacy allocation is needed. */
    BodyLoan lendBody(){
        stream();return lent=new BodyLoan();
    }
    final class BodyLoan implements AutoCloseable,RandomGenerator {
        private Legacy borrowed;
        private boolean closed;
        private void active(){check();if(closed||lent!=this)throw new IllegalStateException("stale stock player body random");}
        private Legacy draw(){
            active();if(borrowed==null)borrowed=Legacy.fromState(current.snapshot());return borrowed;
        }
        void bodyBack(){
            active();if(borrowed!=null)current.restore(borrowed.snapshot());
            closed=true;lent=null;
        }
        @Override public void close(){
            check();if(closed)return;active();closed=true;lent=null;
        }
        @Override public int nextInt(){return draw().nextInt();}
        @Override public int nextInt(int bound){return draw().nextInt(bound);}
        @Override public long nextLong(){return draw().nextLong();}
        @Override public boolean nextBoolean(){return draw().nextBoolean();}
        @Override public float nextFloat(){return draw().nextFloat();}
        @Override public double nextDouble(){return draw().nextDouble();}
        @Override public double nextGaussian(){return draw().nextGaussian();}
    }
    @Override public int nextInt(){return stream().nextInt();}
    @Override public int nextInt(int bound){return stream().nextInt(bound);}
    @Override public long nextLong(){return stream().nextLong();}
    @Override public boolean nextBoolean(){return stream().nextBoolean();}
    @Override public float nextFloat(){return stream().nextFloat();}
    @Override public double nextDouble(){return stream().nextDouble();}
    @Override public double nextGaussian(){return stream().nextGaussian();}
    @Override public void nextBytes(byte[] bytes){
        Objects.requireNonNull(bytes);
        var random=stream();
        for(int i=0;i<bytes.length;){
            int bits=random.nextInt(),n=Math.min(bytes.length-i,Integer.BYTES);
            while(n-->0){bytes[i++]=(byte)bits;bits>>=8;}
        }
    }
}
