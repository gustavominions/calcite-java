package calcite.world;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;

public final class SharedSurfaceLevelsTest {
    public static void main(String[] args) throws InterruptedException {
        var levels=new SharedSurfaceLevels();
        int miss=SharedSurfaceLevels.MISS;
        for(int z=-128;z<128;z++) for(int x=-128;x<128;x++) {
            eq(miss,levels.get(x,z));
            levels.put(x,z,x+z*256);
        }
        for(int z=-128;z<128;z++) for(int x=-128;x<128;x++) eq(x+z*256,levels.get(x,z));

        levels.put(0,256,-1_000_000_000);
        eq(miss,levels.get(0,0));
        eq(-1_000_000_000,levels.get(0,256));
        levels.put(0,256,1_000_000_001);
        eq(-1_000_000_000,levels.get(0,256));
        levels.put(-8388608,8388607,1_000_000_000);
        eq(1_000_000_000,levels.get(-8388608,8388607));
        levels.put(8388608,-8388609,7);
        eq(miss,levels.get(8388608,-8388609));
        eq(1_000_000_000,levels.get(-8388608,8388607));

        var start=new CountDownLatch(1);
        var error=new AtomicReference<Throwable>();
        Thread[] writers=new Thread[4];
        for(int i=0;i<writers.length;i++) {
            int x=256*(i-2)+7, z=256*(2-i)+7, val=100+i;
            writers[i]=Thread.ofPlatform().start(()->{
                try {
                    start.await();
                    for(int j=0;j<50000;j++) {
                        levels.put(x,z,val);
                        int found=levels.get(x,z);
                        if(found!=miss) eq(val,found);
                    }
                } catch(Throwable failure) { error.compareAndSet(null,failure); }
            });
        }
        start.countDown();
        for(var writer:writers) writer.join();
        if(error.get()!=null) throw new AssertionError(error.get());

        var fields=new TerrainDensity("overworld",13);
        var other=new TerrainDensity("overworld",14);
        ClimateRouter.BlendAccess blend=new ClimateRouter.BlendAccess() {
            public float alpha(int x,int z) { return 0f; }
            public float offset(int x,int z) { return 0.1f; }
            public float density(int x,int y,int z,float v) { return v+0.1f; }
        };
        make(fields,blend);
        eq(miss,fields.sharedBulkLevels().get(0,0));
        var first=make(fields,null);
        int expected=(int)Math.floor(fields.aquiferVolumePoint(fields.context(),TerrainDensity.AQUIFER_SURFACE,0,0));
        eq(expected,fields.sharedBulkLevels().get(0,0));
        eq(miss,other.sharedBulkLevels().get(0,0));
        var second=make(fields,null);
        for(int x=0;x<16;x+=3) for(int z=0;z<16;z+=3) for(int y=-62;y<96;y+=5) {
            eq(first.substance(x,y,z,-0.15f),second.substance(x,y,z,-0.15f));
            if(first.marksFluid()!=second.marksFluid()) throw new AssertionError("fluid mark changed");
        }
        // Cell checks sample outside the initial rectangle in point mode, not bulk mode.
        for(int i=9;i<32;i++) eq(miss,fields.sharedBulkLevels().get(i,0));
    }

    private static TerrainAquifer make(TerrainDensity fields,ClimateRouter.BlendAccess blend) {
        return new TerrainAquifer(fields,13,63,0,1,2,3,0,-64,0,15,95,15,blend);
    }

    private static void eq(int want,int got) {
        if(want!=got) throw new AssertionError("expected "+want+", got "+got);
    }
}
