package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.FlowingFluid.Direction;
import calcite.game.MovementShapeCatalog;
import java.util.Arrays;
import java.util.Random;

/** Compare the production static path directly against the original positional geometry. */
public final class StockFluidFaceTableTest {
    private static LiveFluidWorld world(LivePlayWorld play, MovementShapeCatalog shapes) {
        return new LiveFluidWorld(play, shapes, new LiveFluidWorld.Effects() {
            public void destroyWithDrops(BlockPos p,int limit) { throw new AssertionError(); }
            public void event(BlockPos p,int id,int data) { throw new AssertionError(); }
            public void sound(BlockPos p,String id) { throw new AssertionError(); }
            public void blockChanged(BlockPos p) { throw new AssertionError(); }
        }, new Random(1),1,2,false,true,true);
    }

    public static void main(String[] args) throws Exception {
        var shapes = MovementShapeCatalog.builtin();
        if (!shapes.pinnedStock()) throw new AssertionError("unexpected stock geometry");
        var representative = new int[shapes.shapeCount()];
        Arrays.fill(representative, -1);
        for (int state = 0; state < shapes.stateCount(); state++)
            if (!StockFluidFaces.moving(state)) representative[shapes.shapeId(state)] = state;
        try (var level = ResidentWaterFallTest.level(0)) {
            var play = new LivePlayWorld(level,true,e -> {});
            var fast = world(play, shapes);
            var p = new BlockPos(-17, 61, 32);
            long checked = 0;
            for (int a : representative) for (int b : representative) for (var dir : Direction.values()) {
                if (a < 0 || b < 0) throw new AssertionError("missing stock shape");
                boolean nativeTable = StockFluidFaces.passes(dir.ordinal(), shapes.shapeId(a), shapes.shapeId(b));
                boolean geometric = fast.passesWallGeometry(dir,p,a,b);
                if (nativeTable != geometric || fast.passesWall(dir,p,a,b) != geometric)
                    throw new AssertionError("face mismatch " + a + " " + b + " " + dir);
                checked++;
            }
            if (checked != 677376) throw new AssertionError(checked);
            // The 52 dynamic states must continue to use the old positional geometry.
            for (int state = 0; state < shapes.stateCount(); state++) {
                if (!StockFluidFaces.moving(state)) continue;
                for (var pos : new BlockPos[]{p,new BlockPos(36,-32,-49)})
                    for (var dir : Direction.values()) for (int other : representative) {
                        if (fast.passesWall(dir,pos,state,other) != fast.passesWallGeometry(dir,pos,state,other)
                                || fast.passesWall(dir,pos,other,state) != fast.passesWallGeometry(dir,pos,other,state))
                            throw new AssertionError("dynamic face mismatch");
                    }
            }
            try (var stream = MovementShapeCatalog.class.getResourceAsStream(MovementShapeCatalog.RESOURCE)) {
                var unverified = MovementShapeCatalog.read(stream);
                if (unverified.pinnedStock()) throw new AssertionError("unverified shape gate");
                var slow = world(play, unverified);
                for (int a : representative) for (var dir : Direction.values())
                    if (slow.passesWall(dir,p,a,0) != slow.passesWallGeometry(dir,p,a,0))
                        throw new AssertionError("non-pinned fallback mismatch");
            }
            System.out.println("static face matches: " + checked);
        }
    }
}
