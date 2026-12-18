package calcite.world;

import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.IntTag;
import calcite.wire.NbtCodec.LongTag;
import calcite.wire.NbtCodec.Named;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Map;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

public final class LevelDatFileTest {
    private LevelDatFileTest() {}

    public static void main(String[] args) throws Exception {
        var first = LevelData.parseSnbt("""
                {LevelName:"Name ☀",GameType:1,allowCommands:0B,Time:0b1010L,
                 spawn:{dimension:"the_end",pos:[I;1,64,-3],yaw:-12.5f,pitch:5.0f},
                 difficulty_settings:{difficulty:"hard",hardcore:1b,locked:0b},
                 version_history:[5023],singleplayer_uuid:[I;1,2,3,4]}
                """);
        check(!first.allowCommands() && first.time() == 10L, "0B is a byte and 0b1010L is binary");
        var adjusted = LevelData.parseSnbt("{LevelName:\"New\",Time:11L,initialized:0b}");
        Path temp = Files.createTempDirectory("calcite-level-data-test");
        try {
            LevelDatFile.saveCurrent(temp, first, 10_000L);
            var saved = LevelDatFile.readCurrent(temp);
            check(saved.name().equals(first.name()) && saved.spawn().equals(first.spawn())
                    && saved.player().equals(first.player()) && saved.difficulty().equals(first.difficulty()),
                    "typed metadata survives actual gzip file I/O");
            check(saved.versionHistory().getLast() == MinecraftProtocol.DATA_VERSION, "current history version");
            Path path = temp.resolve("level.dat"), old = temp.resolve("level.dat_old");
            byte[] initialBytes = Files.readAllBytes(path);
            LevelDatFile.saveCurrent(temp, adjusted, 50_000L);
            check(LevelDatFile.readCurrent(temp).name().equals("New"), "replacement file");
            check(Arrays.equals(initialBytes, Files.readAllBytes(old)), "old file retained byte for byte");
            try (var src = new GZIPInputStream(Files.newInputStream(path))) {
                var root = (CompoundTag) NbtCodec.readNamed(src.readAllBytes(), NbtCodec.DEFAULT_LIMITS).tag();
                var data = (CompoundTag)root.children().get("Data");
                check(data.children().get("LastPlayed").equals(new LongTag(50_000L)), "explicit save timestamp");
            }
            var legacy = new CompoundTag(Map.of("version", new IntTag(LevelData.FORMAT), "DataVersion", new IntTag(3700)));
            try (var out = new GZIPOutputStream(Files.newOutputStream(path))) {
                out.write(NbtCodec.writeNamed(new Named("", new CompoundTag(Map.of("Data", legacy)))));
            }
            byte[] legacyBytes = Files.readAllBytes(path);
            try {
                LevelDatFile.saveCurrent(temp, adjusted, 60_000L);
                throw new AssertionError("must not rewrite older world metadata");
            } catch (IOException expected) {
                check(expected.getMessage().contains("conversion"), "requires migration");
            }
            check(Arrays.equals(legacyBytes, Files.readAllBytes(path)), "legacy level data preserved on refusal");
            check(Arrays.equals(initialBytes, Files.readAllBytes(old)), "backup preserved on refusal");
            try (var stream = Files.list(temp)) {
                check(stream.noneMatch(p -> p.getFileName().toString().endsWith(".pending")), "no abandoned staged files");
            }
        } finally {
            try (var stream = Files.walk(temp)) {
                for (Path path : stream.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
        System.out.println("World metadata file: compressed I/O, atomic previous save, timestamps and refusal to rewrite outdated data");
    }
    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
