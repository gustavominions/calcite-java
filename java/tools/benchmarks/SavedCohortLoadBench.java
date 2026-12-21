package calcite.world;

import calcite.wire.ConfigurationPackets;
import calcite.wire.LoginConfigurationSession;
import calcite.wire.LoginPackets;
import calcite.wire.NbtCodec;
import com.sun.management.ThreadMXBean;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

/** Paired benchmark using the standalone SavedWorldStartTest's saved Nether fixture. */
public final class SavedCohortLoadBench {
    public static void main(String[] args) throws Exception {
        var at = Path.of(args[0]);
        boolean existingEntities = args.length >= 2 && args[1].equals("entity-files");
        int loops = args.length >= 3 ? Integer.parseInt(args[2]) : 12;
        var world = Files.createTempDirectory(at, "calcite-cohort-bench-");
        try {
            SavedWorldStartTest.setUp(world);
            if (existingEntities) {
                var dir = Files.createDirectories(world.resolve("dimensions/fixture/deep/entities"));
                for (int rx = -1; rx <= 0; rx++) for (int rz = -1; rz <= 0; rz++) {
                    var p = new ChunkPos(rx * 32 + 31, rz * 32 + 31);
                    try (var file = AnvilRegionFile.open(dir, rx, rz, false)) {
                        var empty = EntityChunkData.writeCurrent(p, List.of());
                        file.write(p, NbtCodec.writeNamed(new NbtCodec.Named("", empty)), AnvilCompression.DEFLATE, 10);
                    }
                }
            }
            var profile = new LoginPackets.Profile(new UUID(501, 1), "LoadedPlayer", List.of());
            var verified = new LoginConfigurationSession.Result(profile, new ConfigurationPackets.ClientInformation("en_us",
                    (byte)4, ConfigurationPackets.ChatVisibility.FULL, true, 127, ConfigurationPackets.MainHand.RIGHT,
                    false, true, ConfigurationPackets.ParticleStatus.ALL), Optional.empty(), true);
            var mem = (ThreadMXBean) ManagementFactory.getThreadMXBean();
            var hash = MessageDigest.getInstance("SHA-256");
            try (var start = SavedWorldStart.open(world)) {
                for (int round = 0; round < loops; round++) {
                    SavedWorldStart.Prepared last = null;
                    long wall = System.nanoTime();
                    long cpu = mem.getCurrentThreadCpuTime(), bytes = mem.getCurrentThreadAllocatedBytes();
                    for (int i=0;i<5;i++) last = start.prepare(verified);
                    long endBytes = mem.getCurrentThreadAllocatedBytes(), endCpu = mem.getCurrentThreadCpuTime();
                    long endWall = System.nanoTime();
                    // Force exact output equivalence outside the timed part. A fresh cohort cannot
                    // return any cached packets from previous admissions.
                    last.begin(verified, () -> 17);
                    for (int x=-4;x<=2;x++) for(int z=-4;z<=2;z++) {
                        byte[] body = last.packet(new ChunkPos(x,z)).orElseThrow().encode();
                        hash.update((byte)(body.length >>> 24)); hash.update((byte)(body.length >>> 16));
                        hash.update((byte)(body.length >>> 8)); hash.update((byte)body.length);
                        hash.update(body);
                    }
                    if (round >= loops/3) System.out.printf(Locale.ROOT, "%d %.3f %.3f %d%n", round,
                            (endWall-wall)/5000.0,(endCpu-cpu)/5000.0, (endBytes-bytes)/5);
                }
            }
            System.out.println("packet SHA-256 " + HexFormat.of().formatHex(hash.digest()));
        } finally {
            try (var paths = Files.walk(world)) {
                for (var file : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(file);
            }
        }
    }
}
