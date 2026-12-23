package calcite.runtime;

import calcite.game.Aabb;
import calcite.game.AuthoritativeMovement.Snapshot;
import calcite.game.BlockPos;
import calcite.game.BlockRaycast;
import calcite.game.BodyKinematics.Contact;
import calcite.game.MovementCollisionWorld;
import calcite.game.MovementShapeCatalog;
import calcite.game.ShapeCollision;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.OptionalInt;
import java.util.function.Function;
import java.util.function.Supplier;

/** Collision geometry read from the same owner as block edits and chunk publication. */
public final class LiveMovementGeometry implements MovementCollisionWorld.Geometry {
    private final Function<BlockPos, OptionalInt> blocks;
    private final MovementShapeCatalog shapes;
    private final Supplier<BlockRaycast.Border> border;
    private final int minY, maxY;

    public LiveMovementGeometry(Function<BlockPos, OptionalInt> blocks, MovementShapeCatalog shapes,
                                BlockRaycast.Border border) {
        this(blocks, shapes, border, -2032, 2032);
    }
    public LiveMovementGeometry(Function<BlockPos, OptionalInt> blocks, MovementShapeCatalog shapes,
                                BlockRaycast.Border border, int minY, int maxY) {
        this(blocks, shapes, () -> border, minY, maxY);
        Objects.requireNonNull(border);
    }
    public LiveMovementGeometry(Function<BlockPos, OptionalInt> blocks, MovementShapeCatalog shapes,
                                Supplier<BlockRaycast.Border> border, int minY, int maxY) {
        this.blocks = Objects.requireNonNull(blocks);
        this.shapes = Objects.requireNonNull(shapes);
        this.border = Objects.requireNonNull(border);
        if (minY >= maxY) throw new IllegalArgumentException("invalid dimension bounds");
        this.minY = minY; this.maxY = maxY;
    }

    @Override public BlockRaycast.Border border(Snapshot state) { return border.get(); }
    @Override public boolean isAir(Snapshot state, BlockPos at) {
        return at.y() < minY || at.y() >= maxY || blocks.apply(at).orElse(-1) == 0;
    }
    @Override public List<Contact> blocks(Snapshot state, Aabb area, MovementCollisionWorld.Query context) {
        var result = new ArrayList<Contact>();
        anyBlockContact(state,area,context,contact->{result.add(contact);return false;});
        return List.copyOf(result);
    }
    @Override public boolean anyBlockContact(Snapshot state,Aabb area,MovementCollisionWorld.Query context,
                                              java.util.function.Predicate<Contact> predicate) {
        // Some shapes extend beyond their owning cell, including fences and moving blocks.
        int x0 = floor(area.minX()) - 1, x1 = floor(area.maxX()) + 1;
        int y0 = floor(area.minY()) - 1, y1 = floor(area.maxY()) + 1;
        int z0 = floor(area.minZ()) - 1, z1 = floor(area.maxZ()) + 1;
        for (int y = y0; y <= y1; y++) for (int z = z0; z <= z1; z++) for (int x = x0; x <= x1; x++) {
            var at = new BlockPos(x, y, z);
            if (y < minY || y >= maxY) continue;
            var id = blocks.apply(at);
            // Unloaded columns are impassable until their authoritative shapes arrive.
            var shape = id.isPresent() ? shapes.byState(id.getAsInt()).move(x, y, z)
                    : ShapeCollision.Shape.of(new Aabb(x, y, z, x + 1, y + 1, z + 1));
            if (ShapeCollision.meetsBlock(shape,at,area)&&predicate.test(new Contact(at,shape)))return true;
        }
        return false;
    }
    private static int floor(double n) { return (int)Math.floor(n); }
}
