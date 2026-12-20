package calcite.world;

/** Nether portal rectangle search, as in BlockUtil. */
public final class PortalGeometry {
    private PortalGeometry() {}

    public record Rect(int x, int y, int z, int width, int height) {}

    /** Reads a block and checks whether it is the portal state being searched for. */
    @FunctionalInterface
    public interface Match { boolean at(int x, int y, int z); }

    public static Rect largestRectangle(Match match, int x, int y, int z, boolean alongX, int limit, int up) {
        int dx = alongX ? 1 : 0, dz = alongX ? 0 : 1;
        int back = reach(match, x, y, z, -dx, 0, -dz, limit);
        int ahead = reach(match, x, y, z, dx, 0, dz, limit);
        int count = back + 1 + ahead;
        int[] downs = new int[count], ups = new int[count], columns = new int[count];
        downs[back] = reach(match, x, y, z, 0, -1, 0, up);
        ups[back] = reach(match, x, y, z, 0, 1, 0, up);
        int centerDown = downs[back];
        for (int i = 1; i <= back; i++) {
            int last = back - i + 1, at = back - i;
            downs[at] = reach(match, x - dx*i, y, z - dz*i, 0, -1, 0, downs[last]);
            ups[at] = reach(match, x - dx*i, y, z - dz*i, 0, 1, 0, ups[last]);
        }
        for (int i = 1; i <= ahead; i++) {
            int last = back + i - 1, at = back + i;
            downs[at] = reach(match, x + dx*i, y, z + dz*i, 0, -1, 0, downs[last]);
            ups[at] = reach(match, x + dx*i, y, z + dz*i, 0, 1, 0, ups[last]);
        }
        int minAlong = 0, minUp = 0, width = 0, height = 0;
        for (int row = centerDown; row >= 0; row--) {
            for (int i = 0; i < count; i++) {
                int lo = centerDown - downs[i], hi = centerDown + ups[i];
                columns[i] = row >= lo && row <= hi ? hi + 1 - row : 0;
            }
            Span span = maxRectangle(columns);
            int along = 1 + span.end - span.start;
            if (along * span.height > width * height) {
                minAlong = span.start;
                minUp = row;
                width = along;
                height = span.height;
            }
        }
        return new Rect(x + dx*(minAlong-back), y + minUp-centerDown,
                z + dz*(minAlong-back), width, height);
    }

    private static int reach(Match match, int x, int y, int z, int dx, int dy, int dz, int limit) {
        int n = 0;
        while (n < limit && match.at(x + dx*(n+1), y + dy*(n+1), z + dz*(n+1))) n++;
        return n;
    }

    private record Span(int start, int end, int height) {}

    private static Span maxRectangle(int[] columns) {
        int start = 0, end = 0, height = 0, size = 1;
        int[] stack = new int[columns.length + 1];
        for (int col = 1; col <= columns.length; col++) {
            int h = col == columns.length ? 0 : columns[col];
            while (size > 0) {
                int old = columns[stack[size-1]];
                if (h >= old) {
                    stack[size++] = col;
                    break;
                }
                size--;
                int left = size == 0 ? 0 : stack[size-1] + 1;
                if (old * (col-left) > height * (end-start)) {
                    end = col;
                    start = left;
                    height = old;
                }
            }
            if (size == 0) stack[size++] = col;
        }
        return new Span(start, end-1, height);
    }

}
