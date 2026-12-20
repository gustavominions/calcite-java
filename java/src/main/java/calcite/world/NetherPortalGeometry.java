package calcite.world;

import calcite.game.Vec3;

/** PortalShape's position mapping between the interiors of two nether portals. */
public final class NetherPortalGeometry {
    private NetherPortalGeometry() {}

    /** Least corner of the interior, with width along the portal axis and height upward. */
    public record Rectangle(int x, int y, int z, int width, int height) {}

    /** Fraction along the usable width, fraction up the usable height, and distance from the plane. */
    public record Offset(double along, double up, double forward) {}

    /** Equivalent to PortalShape.getRelativePosition. Position is the entity's bottom center. */
    public static Offset relativePosition(Rectangle portal, boolean alongX, Vec3 position,
                                          float width, float height) {
        double room = (double) portal.width() - width;
        double headroom = (double) portal.height() - height;
        double along = alongX ? position.x() : position.z();
        int start = alongX ? portal.x() : portal.z();
        double forward = alongX ? position.z() : position.x();
        int plane = alongX ? portal.z() : portal.x();
        double right = room > 0 ? Math.clamp((along - (start + (double) width / 2)) / room, 0, 1) : 0.5;
        double up = headroom > 0 ? Math.clamp((position.y() - portal.y()) / headroom, 0, 1) : 0;
        return new Offset(right, up, forward - (plane + 0.5));
    }

    /** Position in the destination portal before collision adjustment. */
    public static Vec3 exitTarget(Rectangle portal, boolean alongX, Offset offset,
                                  float width, float height) {
        double right = (double) width / 2 + ((double) portal.width() - width) * offset.along();
        double up = ((double) portal.height() - height) * offset.up();
        double forward = 0.5 + offset.forward();
        return new Vec3(portal.x() + (alongX ? right : forward), portal.y() + up,
                portal.z() + (alongX ? forward : right));
    }
}
