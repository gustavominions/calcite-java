package calcite.world;

public final class ColumnCornerBulkTest {
    public static void main(String[] args) {
        long count=0;
        for(long seed:new long[]{0,42,-1,Long.MIN_VALUE}) {
            var zoom=BiomeZoom.forSeed(seed);
            for(int[] pos:new int[][]{{0,0},{-16,32},{29_999_984,-30_000_000}}) {
                var local=zoom.new ColumnCorners(pos[0],-64,pos[1],320);
                for(int x=pos[0];x<pos[0]+16;x++)for(int z=pos[1];z<pos[1]+16;z++)
                    for(int y=-64;y<320;y++) {
                        int index=local.cornerIndex(x,y,z);
                        var expected=zoom.corner(x,y,z);
                        if(index<0||local.quartX(index)!=expected.x()||local.quartY(index)!=expected.y()
                                ||local.quartZ(index)!=expected.z())
                            throw new AssertionError("corner mismatch at "+x+","+y+","+z);
                        count++;
                    }
            }
        }
        System.out.println(count+" exact scalar and bulk corner choices");
    }
}
