package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.FlowingFluid.Direction;
import calcite.game.MovementShapeCatalog;
import java.lang.management.ManagementFactory;
import java.util.Arrays;
import java.util.Random;

/** Static wall query replay; not a whole fluid simulation or TPS benchmark. */
public final class FluidFaceBench {
    private static long run(LiveFluidWorld fluids, Direction[] directions, int[] a, int[] b, boolean table) {
        long hash = 0;
        var pos = new BlockPos(-19, 72, 57);
        for (int i = 0; i < a.length; i++) {
            boolean result = table ? fluids.passesWall(directions[i],pos,a[i],b[i])
                    : fluids.passesWallGeometry(directions[i],pos,a[i],b[i]);
            hash = hash * 31 + (result ? 1 : 0);
        }
        return hash;
    }

    public static void main(String[] args) throws Exception {
        boolean table = args[0].equals("table");
        var shapes = MovementShapeCatalog.builtin();
        var representative = new int[shapes.shapeCount()];
        Arrays.fill(representative, -1);
        for (int state = 0; state < shapes.stateCount(); state++)
            if (!StockFluidFaces.moving(state)) representative[shapes.shapeId(state)] = state;
        var a = new int[100_000];
        var b = new int[a.length];
        var directions = new Direction[a.length];
        var rng = new Random(3184491);
        var all = Direction.values();
        for (int i = 0; i < a.length; i++) {
            a[i] = representative[rng.nextInt(representative.length)];
            b[i] = representative[rng.nextInt(representative.length)];
            directions[i] = all[rng.nextInt(all.length)];
        }
        var bean = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        bean.setThreadAllocatedMemoryEnabled(true);
        try (var level = ResidentWaterFallTest.level(0)) {
            var play = new LivePlayWorld(level,true,e -> {});
            var fluids = new LiveFluidWorld(play, shapes, new LiveFluidWorld.Effects() {
                public void destroyWithDrops(BlockPos p,int limit) { throw new AssertionError(); }
                public void event(BlockPos p,int id,int data) { throw new AssertionError(); }
                public void sound(BlockPos p,String id) { throw new AssertionError(); }
                public void blockChanged(BlockPos p) { throw new AssertionError(); }
            }, new Random(1),1,2,false,true,true);
            for (int i=0;i<5;i++) run(fluids,directions,a,b,table);
            for (int i=0;i<8;i++) {
                long bytes=bean.getCurrentThreadAllocatedBytes(), cpu=bean.getCurrentThreadCpuTime();
                long hash=run(fluids,directions,a,b,table);
                System.out.printf("%d %d %016x%n",bean.getCurrentThreadCpuTime()-cpu,
                        bean.getCurrentThreadAllocatedBytes()-bytes,hash);
            }
        }
    }
}
