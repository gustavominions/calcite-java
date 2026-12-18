package calcite.game;

import java.io.DataInputStream;
import java.io.IOException;
import java.util.List;
import java.util.Map;

public final class GameplayTest {
    public static void main(String[] args) throws IOException {
        positions();
        layouts();
        localRules();
        orientations();
        movement();
    }

    private static void positions() {
        BlockPos p = new BlockPos(-33_554_432, -2048, 33_554_431);
        equal(p, BlockPos.unpack(p.pack()), "block end ranges");
        equal(new BlockPos.ChunkPos(-1, -2), new BlockPos(-1, 120, -17).chunk(), "negative chunk");
        equal(new BlockPos.ChunkPos(-1, -2), BlockPos.ChunkPos.containing(-.01, -16.01), "negative fractional chunk");
        equal(new BlockPos.ChunkPos(Integer.MIN_VALUE, Integer.MAX_VALUE),
                BlockPos.ChunkPos.unpack(new BlockPos.ChunkPos(Integer.MIN_VALUE, Integer.MAX_VALUE).pack()), "chunk end ranges");
        Vec3 clamped = new BlockPos(0, 0, -2).clampLocationWithin(new Vec3(-2, .5, -3));
        equal(new Vec3(1.0E-5F, .5, -2 + (double) 1.0E-5F), clamped, "position clamp");
        equal(0.6F * 2, PlayerPose.STANDING.width(2), "scaled player");
        equal(0.2F, PlayerPose.DYING.width(2), "fixed dying box");
        equal(PlayerPose.CROUCHING, PlayerPose.fromWireId(5), "pose ID");
        equal(1.27F, (float) PlayerPose.CROUCHING.eyeHeight(1), "eye height");
    }

    private static void layouts() {
        var inventory = PlayerInventory.restore(List.of(new PlayerInventory.Slotted<>(0, "pickaxe"),
                new PlayerInventory.Slotted<>(35, "stone"), new PlayerInventory.Slotted<>(36, "ignored")),
                Map.of(PlayerInventory.Equipment.OFFHAND, "torch", PlayerInventory.Equipment.HEAD, "helmet"));
        equal("pickaxe", inventory.menuSlot(36), "hotbar");
        equal("stone", inventory.menuSlot(35), "main inventory");
        equal("torch", inventory.menuSlot(45), "offhand menu");
        equal("helmet", inventory.slot(103, 0), "command head slot");
        long watch = inventory.watchHand(0);
        inventory.changeMenuSlot(36, "worn pickaxe");
        equal(watch, inventory.handEpoch(), "durability does not invalidate deferred wear");
        inventory.setMenuSlot(36, "worn pickaxe");
        equal(watch + 1, inventory.handEpoch(), "equal replacement invalidates deferred wear");
        inventory.pickBundleItem(36, 3);
        inventory.setPickedStack(45, inventory.pickedStack(36));
        equal(3, inventory.equipmentPick(PlayerInventory.Equipment.OFFHAND), "selection follows moved stack");
        inventory.retagMenuSlot(45, "different");
        equal(-1, inventory.equipmentPick(PlayerInventory.Equipment.OFFHAND), "different stack masks pick");
        inventory.retagMenuSlot(45, "worn pickaxe");
        equal(3, inventory.equipmentPick(PlayerInventory.Equipment.OFFHAND), "retag preserves pick");
        inventory.setSlot(98, 0, "hand");
        equal("hand", inventory.selected(0), "command selected slot");
        equal(true, inventory.snapshot(0).writeEquipment(), "inventory saving includes equipment");
        var chest = EnderChest.restore(List.of(new PlayerInventory.Slotted<>(0, 80),
                new PlayerInventory.Slotted<>(26, 42), new PlayerInventory.Slotted<>(27, 2)), new EnderChest.StackSize<Integer>() {
            public int count(Integer i) { return i; }
            public int maximum(Integer i) { return 64; }
            public Integer withCount(Integer i, int count) { return count; }
        });
        equal(List.of(new PlayerInventory.Slotted<>(0, 64), new PlayerInventory.Slotted<>(26, 42)), chest.save(), "ender slots");
    }

    private static void localRules() {
        equal(0F, LocalDifficulty.at(LocalDifficulty.Base.PEACEFUL, 9_999_999, 9_999_999, 1).effective(), "peaceful");
        equal(1.5F, LocalDifficulty.at(LocalDifficulty.Base.NORMAL, 0, 0, 1).effective(), "initial normal");
        equal(.125F, LocalDifficulty.at(LocalDifficulty.Base.HARD, 0, 0, 1).special(), "initial hard");
        equal(4F, LocalDifficulty.at(LocalDifficulty.Base.NORMAL, 1_512_000, 3_600_000, 1).effective(), "aged normal chunk");
        equal(1.5F, LocalDifficulty.at(LocalDifficulty.Base.EASY, 1_512_000, 3_600_000, 1).effective(), "aged easy chunk");
        equal(.25F, LocalDifficulty.moonBrightness(3), "crescent moon");
        equal(1F, LocalDifficulty.moonBrightness(9), "unknown moon");

        var cooldowns = new ItemCooldowns();
        cooldowns.add("ender_pearl", 4);
        equal(List.of(), cooldowns.tick(), "not yet expired");
        equal(.75F, cooldowns.left("ender_pearl"), "remaining part");
        cooldowns.add("ender_pearl", 2);
        cooldowns.add("minecraft:apple", 2);
        var restored = ItemCooldowns.restore(cooldowns.snapshot());
        equal(cooldowns.tick(), restored.tick(), "restored first tick equivalence");
        var expiry = restored.tick();
        equal(cooldowns.tick(), expiry, "restored expiry equivalence");
        equal(List.of("minecraft:apple", "ender_pearl"), expiry, "hash bucket expiration ordering");
        equal(0F, restored.left("ender_pearl"), "expired cooldown");
        equal(7, ItemCooldowns.fromSeconds(.375F), "whole cooldown ticks");

        var queue = new LevelQueue<Integer>();
        var ran = new java.util.ArrayList<LevelQueue.Entry<Integer>>();
        queue.add(LevelQueue.Kind.CALLBACK, 0);
        queue.add(LevelQueue.Kind.ENTITY, 1);
        queue.drain(entry -> {
            ran.add(entry);
            if (entry.payload() < 2) queue.add(LevelQueue.Kind.BLOCK_ENTITY_TICK, 2 + entry.payload());
        });
        equal(List.of(0, 1, 2, 3), ran.stream().map(LevelQueue.Entry::payload).toList(), "FIFO breadth first");
        equal(List.of(0, 0, 1, 1), ran.stream().map(LevelQueue.Entry::generation).toList(), "queue generations");
        queue.add(LevelQueue.Kind.CALLBACK, 0);
        int[] last = {-1};
        queue.drain(entry -> {
            last[0] = entry.generation();
            queue.add(LevelQueue.Kind.CALLBACK, 0);
            if (entry.generation() == LevelQueue.MAX_GENERATION) queue.add(LevelQueue.Kind.SET_BLOCK, 1);
        });
        equal(512, last[0], "queue generation limit");
        equal(true, queue.waiting(), "skips still waiting");
        equal(new LevelQueue.Skipped(1, 1), queue.takeSkipped(), "separate skip accounting");
        equal(false, queue.waiting(), "queue empty after reporting");
    }

    private static void orientations() {
        for (int i = 0; i < RedstoneOrientation.COUNT; i++) {
            var o = RedstoneOrientation.fromIndex(i);
            equal(i, o.index(), "orientation round-trip " + i);
            equal(o, o.withMirror().withMirror(), "involutive side bias");
            equal(6L, o.directions().stream().distinct().count(), "all six directions");
            for (var d : FlowingFluid.Direction.values()) {
                equal(d, o.withFront(d).front(), "turn front");
                equal(d, o.withUp(d).up(), "turn up");
            }
        }
        var up = FlowingFluid.Direction.UP;
        var north = FlowingFluid.Direction.NORTH;
        var east = FlowingFluid.Direction.EAST;
        var orientation = new RedstoneOrientation(up, north, false);
        equal(11, orientation.index(), "up/north/right index");
        equal(east, orientation.side(), "right cross product");
        equal(orientation, orientation.withFrontPreserveUp(up), "preserve up");
        equal(true, RedstoneOrientation.initial(bound -> { throw new AssertionError("unexpected random draw"); },
                false, north, up).isEmpty(), "experiments disabled");
        equal(new RedstoneOrientation(up, north, true), RedstoneOrientation.initial(bound -> {
            equal(48, bound, "orientation random bound");
            return 10;
        }, true, north, up).orElseThrow(), "initial orientation");
    }

    private static void movement() throws IOException {
        var catalog = MovementShapeCatalog.builtin();
        equal(336, catalog.shapeCount(), "upstream shapes");
        equal(37_840, catalog.stateCount(), "upstream block state count");
        equal(0, catalog.shapeId(0), "air state");
        var cubes = List.of(new Aabb(1, 0, 0, 2, 1, 1));
        equal(new Vec3(.75, 0, 0), ShapeCollision.clipBoxes(cubes, new Aabb(0, 0, 0, .25, .25, .25), new Vec3(2, 0, 0)), "wall");
        equal(false, ShapeCollision.meets(new Aabb(0, 0, 0, 1, 1, 1), new Aabb(1, 0, 0, 2, 1, 1)), "just touching is not intersection");
        try (var resource = GameplayTest.class.getResourceAsStream("/calcite/game/movement-oracle-26.4.1.bin")) {
            if (resource == null) throw new IOException("upstream movement fixture missing");
            var in = new DataInputStream(resource);
            equal(0x43474F31, in.readInt(), "movement oracle magic");
            int count = in.readInt();
            equal(8_410, count, "movement oracle length");
            for (int i = 0; i < count / 10; i++) {
                int shape = Math.toIntExact(in.readLong());
                int axis = Math.toIntExact(in.readLong());
                var box = new Aabb(in.readDouble(), in.readDouble(), in.readDouble(), in.readDouble(), in.readDouble(), in.readDouble());
                double requested = in.readDouble();
                long expected = in.readLong();
                equal(expected, Double.doubleToLongBits(ShapeCollision.clipShape(catalog.byId(shape), axis, box, requested)),
                        "pinned upstream oracle case " + i + ", shape " + shape + ", axis " + axis);
            }
            equal(-1, in.read(), "fixture exhausted");
            System.out.println("Gameplay movement oracle: " + (count / 10) + " exact binary64 comparisons across "
                    + catalog.shapeCount() + " shapes (" + catalog.stateCount() + " states).");
        }
    }

    private static void equal(Object expected, Object actual, String context) {
        if (!java.util.Objects.equals(expected, actual)) throw new AssertionError(context + ": expected " + expected + ", got " + actual);
    }
}
