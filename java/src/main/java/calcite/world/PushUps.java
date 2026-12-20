package calcite.world;

import calcite.game.Aabb;
import calcite.game.ShapeCollision;
import java.util.List;

/** The part of a block's collision shape that grows into the space above it. */
public interface PushUps {
    default void addPushUp(Aabb slab) {
        addPushShape(List.of(slab));
    }

    void addPushShape(List<Aabb> cells);

    static Aabb shapeBounds(List<Aabb> cells) {
        Aabb bounds = cells.getFirst();
        for (Aabb cell : cells) bounds = bounds.union(cell);
        return bounds;
    }

    static double liftBy(List<Aabb> cells, Aabb body) {
        var shape = new ShapeCollision.Shape(cells);
        return 1.0 + ShapeCollision.clipShape(shape, 1, body.move(0.0, 1.0, 0.0), -1.0);
    }
}
