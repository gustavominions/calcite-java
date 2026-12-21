import calcite.world.*;
import java.security.MessageDigest;
import java.util.HexFormat;

public class TerrainBench {
    private static volatile NoiseTerrain.Chunk[] retain;
    public static void main(String[] args) throws Exception {
        String setting = args[0];
        int height = setting.equals("overworld") ? 384 : 128;
        int minY = setting.equals("overworld") ? -64 : 0;
        var level = new NoiseTerrain.Level(minY, height);
        var generator = new NoiseTerrain("minecraft:" + setting, 42);
        int[][] positions = {{-9,6},{0,0},{-35,19},{29,-64},{-2,3},{43,-7}};
        int warmup = args.length > 1 ? Integer.parseInt(args[1]) : 3;
        int measured = args.length > 2 ? Integer.parseInt(args[2]) : 5;
        int count = args.length > 3 ? Integer.parseInt(args[3]) : 3;
        var digest = MessageDigest.getInstance("SHA-256");
        for (int round=0; round<warmup+measured; round++) {
            var chunks = new NoiseTerrain.Chunk[count];
            long start = System.nanoTime();
            for (int i=0; i<count; i++) chunks[i] = generator.chunk(positions[i][0],positions[i][1],level);
            long duration = System.nanoTime()-start;
            retain = chunks;
            if (round>=warmup) System.out.println(duration/(chunks.length*1000.0));
            if (round==warmup+measured-1) for (var c : chunks) {
                for(int y=minY;y<minY+height;y++) for(int z=0;z<16;z++) for(int x=0;x<16;x++)
                    add(digest,c.state(x,y,z));
                for (int z=0;z<16;z++) for(int x=0;x<16;x++) {
                    add(digest,c.worldSurface(x,z)); add(digest,c.oceanFloor(x,z));
                }
                for(int sy=minY>>4;sy<(minY+height)>>4;sy++) {
                    var m=c.fluidUpdates(sy); add(digest,m.size());
                    for(int mark:m)add(digest,mark);
                }
            }
        }
        System.out.println(HexFormat.of().formatHex(digest.digest()));
    }
    private static void add(MessageDigest d,int value) {
        for(int i=24;i>=0;i-=8) d.update((byte)(value>>>i));
    }
}
