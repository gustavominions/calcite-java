package calcite.world;

import calcite.runtime.PlayerSaveFiles;
import calcite.runtime.PreparedWorldEdit;
import calcite.runtime.SavedPlayerPosition.Position;
import calcite.runtime.SavedPlayerPosition.Rotation;
import calcite.runtime.StockPlayerSlots;
import calcite.wire.ConfigurationPackets;
import calcite.wire.LoginConfigurationSession.Result;
import calcite.wire.LoginPackets;
import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.ByteTag;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.IntTag;
import calcite.wire.NbtCodec.ListTag;
import calcite.wire.NbtCodec.StringTag;
import calcite.wire.PacketReader;
import calcite.wire.PacketRegistry;
import calcite.wire.PlayBlockActionPackets;
import calcite.wire.PlayBlockUsePackets;
import calcite.wire.PlayMovementPackets;
import calcite.wire.ScalarItemStacks.Stack;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

public final class PreparedWorldEditTest {
    private static final String OVERWORLD = "minecraft:overworld";
    private static final String GLOWSTONE = "minecraft:glowstone";
    static final int SLOT = 2;
    private static final int ITEM = StockItemData.id(GLOWSTONE);
    static final int STATE = VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag(GLOWSTONE));
    static final SavedChunkFeed.Dimension BOUNDS = new SavedChunkFeed.Dimension(-64, 24, true);
    static final BlockPos SUPPORT = new BlockPos(10, 63, 8), TARGET = new BlockPos(10, 64, 8);
    static final BlockPos LIGHT = new BlockPos(10, 64, 9);
    private static final ChunkPos CHUNK = TARGET.chunk();
    private static final Position ORIGINAL = new Position(8.5, 64, 8.5), MOVED = new Position(8.375, 64, 8.625);
    private static final Rotation LOOK = new Rotation(31, -9);
    private static final UUID ID = new UUID(501, 821);
    private static final Result LOCAL = new Result(new LoginPackets.Profile(ID, "PreparedEditor", List.of()),
            ConfigurationPackets.ClientInformation.defaults(), Optional.empty(), true);

    private enum Finish { ABORT, FLUSH, PARTIAL_TERRAIN }

    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory("calcite-prepared-edit");
        try {
            seed(root, ID);
            Path player = root.resolve("players/data/" + ID + ".dat");
            Path level = root.resolve("level.dat");
            Path region = regions(root).resolve("r.0.0.mca");
            byte[] oldPlayer = Files.readAllBytes(player), oldRegion = Files.readAllBytes(region), oldLevel = Files.readAllBytes(level);
            var feed = SavedChunkFeed.vanilla(regions(root), BOUNDS, (column, entity) -> Optional.empty());
            byte[] oldColumn = feed.read(CHUNK).orElseThrow().encode();
            run(root, oldColumn, player, region, oldPlayer, oldRegion, Finish.ABORT);
            bytes(oldPlayer, Files.readAllBytes(player));
            bytes(oldRegion, Files.readAllBytes(region));
            equal(false, Files.exists(player.resolveSibling(ID + ".dat_old")));

            run(root, oldColumn, player, region, oldPlayer, oldRegion, Finish.FLUSH);
            bytes(oldPlayer, Files.readAllBytes(player.resolveSibling(ID + ".dat_old")));
            bytes(oldLevel, Files.readAllBytes(level));
            try (var reopened = SavedWorldStart.open(root)) {
                var prepared = reopened.prepare(LOCAL);
                var placement = prepared.begin(LOCAL, () -> 17);
                equal(calcite.runtime.PlayerPlacement.State.READY, placement.tick());
                var joined = placement.commit(() -> 903);
                equal(MOVED, joined.position());
                equal(LOOK, joined.rotation());
                equal(SLOT, joined.selectedSlot());
                equal(new StringTag("retained"), joined.savedData().children().get("FixtureExtra"));
                equal(1, StockPlayerSlots.restore(joined.savedData()).selected(SLOT).count());
                var inventory = (ListTag) joined.savedData().children().get("Inventory");
                bytes(nativeBody("stock-after"), NbtCodec.writeNetwork(inventory.elements().getFirst()));
                bytes(feed.read(CHUNK).orElseThrow().encode(), prepared.packet(CHUNK).orElseThrow().encode());
                var decoded = feed.readLoaded(CHUNK).orElseThrow();
                equal(STATE, decoded.world().block(TARGET.x(), TARGET.y(), TARGET.z()));
                var layer = decoded.block().get((LIGHT.y() >> 4) - (BOUNDS.minSection() - 1));
                equal(14, layer.get(LIGHT.x() & 15, LIGHT.y() & 15, LIGHT.z() & 15));
            }
            refusesRetryAfterPartialTerrain(Files.createDirectory(root.resolve("partial")));
            System.out.println("Prepared edit: stock correction, owner placement, light and ACK; clean reopen and partial terrain fence");
        } finally {
            try (var paths = Files.walk(root)) {
                for (var p : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(p);
            }
        }
    }

    private static void run(Path root, byte[] originalColumn, Path playerFile, Path regionFile, byte[] oldPlayer,
                            byte[] oldRegion, Finish finish) throws Exception {
        try (var world = SavedWorldStart.openWithEditablePlayerContinuity(root);
             var storage = Executors.newSingleThreadExecutor();
             var edit = storage.submit(() -> PreparedWorldEdit.prepare(world, LOCAL, (click, dest, box) ->
                     click.hit().pos().pack() == SUPPORT.pack() && dest.equals(TARGET))).get(10, TimeUnit.SECONDS)) {
            var join = edit.join(902, () -> 17);
            bytes(originalColumn, join.center().encode());
            var warp = join.teleport();
            var from = warp.position();
            if (finish == Finish.ABORT) {
                var click = new PlayBlockUsePackets.UseItemOn(0, SUPPORT.pack(), 1, .5f, 1f, .5f,
                        false, false, 22);
                try {
                    edit.stageCancelledInteraction(click);
                    throw new AssertionError("settled cancellation crossed the spawn acknowledgement");
                } catch (IllegalStateException expected) {
                    equal("settled cancellation requires ready local Play", expected.getMessage());
                }
            }
            equal(List.of(), edit.tick(List.of(new PlayMovementPackets.TeleportAccepted(warp.id(),
                    from.x(), from.y(), from.z(), warp.angles().yaw(), warp.angles().pitch()),
                    new PlayMovementPackets.PlayerLoaded()), Optional.empty()));
            if (finish == Finish.ABORT) cancelledInteraction(edit);
            var use = new PlayBlockUsePackets.UseItemOn(0, SUPPORT.pack(), 1, .5f, 1f, .5f, false, false, 23);
            equal(2, edit.held().orElseThrow().count());
            var moved = new PlayMovementPackets.PositionRotation(MOVED.x(), MOVED.y(), MOVED.z(), LOOK.yaw(), LOOK.pitch(), 1);
            var outputs = edit.tick(List.of(moved, new PlayMovementPackets.TickEnd()), Optional.of(use));
            equal(1, edit.held().orElseThrow().count());
            equal(List.of("block_update", "light_update", "block_update", "block_update"),
                    outputs.stream().map(PreparedWorldEditTest::packetName).toList());
            equal(new PlayBlockActionPackets.Update(TARGET.pack(), STATE), PlayBlockActionPackets.readResponse(outputs.getFirst()));
            equal(CHUNK, ChunkPacket.LightUpdate.decode(outputs.get(1)).position());
            var ack = edit.tick(List.of(), Optional.empty());
            equal(1, ack.size());
            equal(new PlayBlockActionPackets.Ack(23), PlayBlockActionPackets.readResponse(ack.getFirst()));
            bytes(nativeBody("ack-23"), ack.getFirst());
            bytes(oldPlayer, Files.readAllBytes(playerFile));
            bytes(oldRegion, Files.readAllBytes(regionFile));
            if (finish != Finish.ABORT) {
                edit.close();
                bytes(oldPlayer, Files.readAllBytes(playerFile));
                bytes(oldRegion, Files.readAllBytes(regionFile));
                var writing = storage.submit(() -> { edit.flush(); return null; });
                if (finish == Finish.FLUSH) writing.get(10, TimeUnit.SECONDS);
                else {
                    try {
                        writing.get(10, TimeUnit.SECONDS);
                        throw new AssertionError("partial terrain save was reported complete");
                    } catch (ExecutionException expected) {
                        if (!(expected.getCause() instanceof SavedWorldStart.SaveWriteUncertain io)) throw expected;
                        equal(SavedWorldStart.SaveWriteUncertain.Part.TERRAIN, io.part());
                        equal(true, io.getCause() instanceof java.nio.file.DirectoryNotEmptyException);
                    }
                    var another = new Result(new LoginPackets.Profile(new UUID(501, 999), "OtherPlayer", List.of()),
                            ConfigurationPackets.ClientInformation.defaults(), Optional.empty(), true);
                    try (var unused = world.reservePlayer(another)) {
                        throw new AssertionError("partial terrain did not fence unrelated admission");
                    } catch (IOException expected) {
                        equal("saved world is fenced after a possibly partial write", expected.getMessage());
                    }
                    try {
                        storage.submit(() -> { edit.flush(); return null; }).get(10, TimeUnit.SECONDS);
                        throw new AssertionError("partial edit was blindly retried");
                    } catch (ExecutionException expected) {
                        equal("verified player session has not drained", expected.getCause().getMessage());
                    }
                }
            } else {
                try {
                    edit.abort();
                    throw new AssertionError("dirty failed edit should stay fenced");
                } catch (IOException expected) {
                    if (!expected.getMessage().contains("cannot discard committed terrain")) throw expected;
                }
                try (var unused = world.reserveEditablePlayer(LOCAL)) {
                    throw new AssertionError("failed edit lost its admission fence");
                } catch (IOException expected) {
                    if (!expected.getMessage().contains("still in progress")) throw expected;
                }
                var flush = storage.submit(() -> { edit.flush(); return null; });
                try {
                    flush.get(10, TimeUnit.SECONDS);
                    throw new AssertionError("failed edit flushed");
                } catch (ExecutionException expected) {
                    if (!(expected.getCause() instanceof IOException io) || !io.getMessage().contains("has not drained")) throw expected;
                }
            }
        }
    }

    private static void refusesRetryAfterPartialTerrain(Path root) throws Exception {
        seed(root, ID);
        var player = root.resolve("players/data/" + ID + ".dat");
        var folder = regions(root);
        var region = folder.resolve("r.0.0.mca");
        var feed = SavedChunkFeed.vanilla(folder, BOUNDS, (column, entity) -> Optional.empty());
        byte[] playerBefore = Files.readAllBytes(player), regionBefore = Files.readAllBytes(region);
        byte[] columnBefore = feed.read(CHUNK).orElseThrow().encode();
        // The Anvil writer switches the inline header before it removes an obsolete sidecar.
        var sidecar = Files.createDirectory(folder.resolve(CHUNK.externalFilename()));
        Files.writeString(sidecar.resolve("sentinel"), "leave this alone");

        run(root, columnBefore, player, region, playerBefore, regionBefore, Finish.PARTIAL_TERRAIN);

        bytes(playerBefore, Files.readAllBytes(player));
        equal(false, Files.exists(player.resolveSibling(ID + ".dat_old")));
        equal(false, Arrays.equals(regionBefore, Files.readAllBytes(region)));
        var onDisk = feed.readLoaded(CHUNK).orElseThrow().world();
        equal(STATE, onDisk.block(TARGET.x(), TARGET.y(), TARGET.z()));
        equal("leave this alone", Files.readString(sidecar.resolve("sentinel")));
    }

    private static void cancelledInteraction(PreparedWorldEdit edit) throws IOException {
        edit.stageCancelledInteraction(new PlayBlockUsePackets.UseItemOn(0, SUPPORT.pack(), 1, 3f, 1f, .5f,
                false, false, 21));
        equal(List.of(), edit.tick(List.of(), Optional.empty()));
        var badAck = edit.tick(List.of(), Optional.empty());
        equal(1, badAck.size());
        bytes(nativeBody("ack-21"), badAck.getFirst());

        var click = new PlayBlockUsePackets.UseItemOn(0, SUPPORT.pack(), 1, .5f, 1f, .5f, false, false, 22);
        edit.stageCancelledInteraction(click);
        try {
            edit.stageCancelledInteraction(new PlayBlockUsePackets.UseItemOn(0, SUPPORT.pack(), 1, .5f, 1f, .5f,
                    false, false, 23));
            throw new AssertionError("changed the queued local action");
        } catch (IllegalStateException expected) {
            equal("one editable local use per Play tick", expected.getMessage());
        }
        var correction = edit.tick(List.of(), Optional.empty());
        equal(3, correction.size());
        var names = List.of("inventory", "clicked", "adjacent");
        for (int i = 0; i < names.size(); i++)
            bytes(nativeBody("prepared-interaction-cancel-native.tsv", names.get(i)), correction.get(i));
        equal(2, edit.held().orElseThrow().count());
        var ack = edit.tick(List.of(), Optional.empty());
        equal(1, ack.size());
        bytes(nativeBody("prepared-interaction-cancel-native.tsv", "ack"), ack.getFirst());
    }

    private static String packetName(byte[] body) {
        try { return PacketRegistry.name(MinecraftProtocol.State.PLAY, PacketRegistry.Direction.CLIENTBOUND, new PacketReader(body).varInt()); }
        catch (IOException invalid) { throw new AssertionError(invalid); }
    }

    public static void seed(Path root, UUID player) throws Exception {
        SavedWorldStartTest.setUp(root);
        var states = VanillaWorldRegistries.v26_4_1().blockStates();
        try (var region = AnvilRegionFile.open(regions(root), CHUNK.regionX(), CHUNK.regionZ(), false)) {
            var doc = ChunkNbtDocument.readFrom(region, CHUNK).orElseThrow();
            var floor = doc.section(SUPPORT.y() >> 4).orElseThrow();
            var blocks = floor.palette(RuntimePalette.Kind.BLOCK_STATES, states).orElseThrow();
            blocks.set(SUPPORT.x() & 15, SUPPORT.y() & 15, SUPPORT.z() & 15, states.decode(new StringTag("minecraft:stone")));
            doc.withSection(floor.withPalette(RuntimePalette.Kind.BLOCK_STATES, states, blocks))
                    .writeTo(region, AnvilCompression.DEFLATE, 81);
        }
        var item = new LinkedHashMap<>(StockItemData.toSaved(new Stack(ITEM, 2, List.of())).children());
        item.put("Slot", new ByteTag((byte) SLOT));
        var data = new CompoundTag(Map.of("Inventory", new ListTag(10, List.of(new CompoundTag(item))),
                "SelectedItemSlot", new IntTag(SLOT), "FixtureExtra", new StringTag("retained")));
        var files = new PlayerSaveFiles(root.resolve("players/data"), Clock.systemUTC());
        files.save(player, PlayerSaveFiles.withPose(data, OVERWORLD, ORIGINAL, new Rotation(90, 0)));
    }

    static byte[] nativeBody(String label) throws IOException {
        return nativeBody("stock-held-placement-calcite-26.4.1.tsv", label);
    }

    private static byte[] nativeBody(String resource, String label) throws IOException {
        try (var input = Objects.requireNonNull(PreparedWorldEditTest.class
                .getResourceAsStream("/calcite/world/" + resource))) {
            String prefix = label + "\t";
            return new String(input.readAllBytes(), StandardCharsets.US_ASCII).lines().filter(row -> row.startsWith(prefix))
                    .map(row -> HexFormat.of().parseHex(row.substring(prefix.length()))).findFirst().orElseThrow();
        }
    }

    private static Path regions(Path root) { return root.resolve("dimensions/minecraft/overworld/region"); }

    private static void bytes(byte[] want, byte[] got) {
        if (!Arrays.equals(want, got)) throw new AssertionError("different bytes");
    }

    private static void equal(Object want, Object got) {
        if (!Objects.equals(want, got)) throw new AssertionError("expected " + want + ", got " + got);
    }
}
