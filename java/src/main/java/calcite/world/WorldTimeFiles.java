package calcite.world;

import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.IntTag;
import calcite.wire.NbtCodec.Tag;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.zip.GZIPOutputStream;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** Bounded exact-target staging for the explicit saved-time owner. No journal or multi-file atomicity. */
final class WorldTimeFiles {
    @FunctionalInterface interface Witness { void published(Path target) throws IOException; }

    record Image(Path path, byte[] bytes, String digest) {
        static Image capture(Path path) throws IOException {
            try {
                if (!Files.readAttributes(path, BasicFileAttributes.class, NOFOLLOW_LINKS).isRegularFile())
                    throw new IOException("expected a regular time save file: " + path.getFileName());
                int limit = NbtCodec.DEFAULT_LIMITS.bytes() + 65_536;
                try (var input = Files.newInputStream(path, NOFOLLOW_LINKS)) {
                    var bytes = input.readNBytes(limit + 1);
                    if (bytes.length > limit)
                        throw new IOException("time save input exceeds byte budget: " + path.getFileName());
                    return new Image(path, bytes, SavedWorldWritePlan.digest(bytes));
                }
            } catch (NoSuchFileException missing) {
                if (Files.exists(path, NOFOLLOW_LINKS)) throw missing;
                return new Image(path, null, null);
            }
        }

        void verify() throws IOException {
            if (!Objects.equals(digest, capture(path).digest))
                throw new IOException("time save source changed: " + path.getFileName());
        }
    }

    record Sources(Image level, Image backup, Image clocks) {
        static Sources capture(Path world, Path clocks) throws IOException {
            var level = Image.capture(world.resolve("level.dat"));
            if (level.bytes == null) throw new NoSuchFileException(level.path.toString());
            return new Sources(level, Image.capture(world.resolve("level.dat_old")), Image.capture(clocks));
        }

        void verify() throws IOException {
            level.verify();
            backup.verify();
            clocks.verify();
        }
    }

    static void write(Sources source, LevelData data, long lastPlayed, SavedWorldClocks clocks,
                      SavedWorldStart.BeforeWorldTimePublish before, Runnable begins, Witness witness) throws IOException {
        source.verify();
        var levelBytes = encode(new CompoundTag(Map.of("Data", data.write(lastPlayed))));
        byte[] clockBytes = null;
        if (clocks.dirty()) {
            // Match the native SavedFiles root; immutable Map iteration can vary by JVM.
            var envelope = new LinkedHashMap<String,Tag>();
            envelope.put("data", clocks.pack());
            envelope.put("DataVersion", new IntTag(MinecraftProtocol.DATA_VERSION));
            clockBytes = encode(new CompoundTag(envelope));
        }
        // Finish encoding, temporary files and force before any target is touched.
        try (var backup = Stage.copy(source.backup.path, source.level.bytes);
             var level = Stage.gzip(source.level.path, levelBytes);
             var clock = clockBytes == null ? null : Stage.gzip(source.clocks.path, clockBytes)) {
            source.verify();
            before.run();
            source.verify();
            begins.run();
            backup.publish(witness);
            level.publish(witness);
            if (clock != null) clock.publish(witness);
        }
    }

    private static byte[] encode(CompoundTag root) throws IOException {
        var bytes = NbtCodec.writeNamed(new NbtCodec.Named("", root));
        if (bytes.length > NbtCodec.DEFAULT_LIMITS.bytes()) throw new IOException("time save exceeds NBT byte budget");
        return bytes;
    }

    private record Stage(Path temporary, Path target) implements AutoCloseable {
        static Stage copy(Path target, byte[] bytes) throws IOException { return stage(target, bytes, false); }
        static Stage gzip(Path target, byte[] bytes) throws IOException { return stage(target, bytes, true); }

        private static Stage stage(Path target, byte[] bytes, boolean gzip) throws IOException {
            var tmp = Files.createTempFile(target.getParent(), ".calcite-time-", ".pending");
            try {
                if (gzip) try (var output = new GZIPOutputStream(Files.newOutputStream(tmp))) { output.write(bytes); }
                else Files.write(tmp, bytes);
                try (var file = FileChannel.open(tmp, StandardOpenOption.WRITE, NOFOLLOW_LINKS)) { file.force(true); }
                return new Stage(tmp, target);
            } catch (IOException | RuntimeException failure) {
                try { Files.deleteIfExists(tmp); } catch (IOException cleanup) { failure.addSuppressed(cleanup); }
                throw failure;
            }
        }

        void publish(Witness witness) throws IOException {
            Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            witness.published(target);
        }

        @Override public void close() throws IOException { Files.deleteIfExists(temporary); }
    }
}
