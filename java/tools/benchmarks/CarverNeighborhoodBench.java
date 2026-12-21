package calcite.world;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.management.ManagementFactory;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Locale;
import java.util.Map;

/** Isolates the production carver mask stage, including stock biome selection.
 * Each centered walk uses a fresh terrain instance; no finished masks are reused.
 * Args: surfaceAsset carverAsset [side=4] [rounds=12] [stride=1]. */
public final class CarverNeighborhoodBench {
    private static volatile CarvingGeometry.Mask[] retain;
    public static void main(String[] args) throws Throwable {
        var surfaces = SurfaceAssets.open(Path.of(args[0]));
        var assets = CarverAssets.open(Path.of(args[1]));
        var source = ClimateBiomeSource.read(Map.of("type","minecraft:multi_noise","preset","minecraft:overworld"));
        var level = new NoiseTerrain.Level(-64,384);
        var mask = MethodHandles.privateLookupIn(CarverTerrain.class, MethodHandles.lookup()).findVirtual(
                CarverTerrain.class, "mask", MethodType.methodType(CarvingGeometry.Mask.class,
                        int.class, int.class, NoiseTerrain.Level.class, boolean.class));
        var cpu = ManagementFactory.getThreadMXBean();
        int side=args.length>2?Integer.parseInt(args[2]):4, rounds=args.length>3?Integer.parseInt(args[3]):12;
        int stride=args.length>4?Integer.parseInt(args[4]):1;
        for(int r=0;r<rounds;r++) {
            var terrain = new CarverTerrain(surfaces,assets,"minecraft:overworld",882L+(r&1),source,null,null);
            var masks = new CarvingGeometry.Mask[side*side];
            long c0 = cpu.getCurrentThreadCpuTime(), t0 = System.nanoTime();
            for(int i=0;i<masks.length;i++) {
                int x = -12+stride*(i%side), z = -5+stride*(i/side);
                masks[i] = (CarvingGeometry.Mask) mask.invokeExact(terrain,x,z,level,false);
            }
            long ns=System.nanoTime()-t0, cn=cpu.getCurrentThreadCpuTime()-c0;
            retain=masks;
            int hash=1; for(var m:masks) hash=31*hash + Arrays.hashCode(m.words());
            System.out.printf(Locale.ROOT,"%d %.3f %.3f %08x%n",r,ns/1.e6/masks.length,cn/1.e6/masks.length,hash);
        }
    }
}
