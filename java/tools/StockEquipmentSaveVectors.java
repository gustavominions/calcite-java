package calcite.rig.vanilla;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.PrintWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import net.minecraft.SharedConstants;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.network.chat.Component;
import net.minecraft.server.Bootstrap;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.ItemStackWithSlot;
import net.minecraft.world.entity.EntityEquipment;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.player.PlayerEquipment;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ResolvableProfile;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;

/** Official selected-slot, ordinary Inventory and equipment persistence projections; no world or server. */
public final class StockEquipmentSaveVectors {
    private record Case(String name, int selected, boolean inputSelection, boolean emptyBacking,
                        Map<Integer, ItemStack> ordinary, Map<EquipmentSlot, ItemStack> equipment) {}

    public static void main(String[] args) throws Exception {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        RegistryAccess registry = RegistriesProbe.access();
        var paper = new ItemStack(Items.PAPER, 5);
        paper.set(DataComponents.CUSTOM_NAME, Component.literal("Owner item"));
        var helmet = new ItemStack(Items.IRON_HELMET);
        helmet.set(DataComponents.DAMAGE, 2);
        var sword = new ItemStack(Items.DIAMOND_SWORD);
        sword.set(DataComponents.DAMAGE, 13);
        var cases = List.of(
                new Case("minimal-empty", 0, false, false, Map.of(), Map.of()),
                new Case("empty-equipment-normalizes", 3, true, true, Map.of(), Map.of()),
                new Case("selected-only", 3, true, false, Map.of(3, paper), Map.of()),
                new Case("unselected-only", 4, true, false, Map.of(3, paper), Map.of()),
                new Case("worn", 3, true, false, Map.of(3, paper), Map.of(
                        EquipmentSlot.HEAD, helmet, EquipmentSlot.FEET, new ItemStack(Items.IRON_BOOTS),
                        EquipmentSlot.LEGS, new ItemStack(Items.IRON_LEGGINGS), EquipmentSlot.CHEST, new ItemStack(Items.IRON_CHESTPLATE),
                        EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD))),
                new Case("independent-mainhand-row", 8, true, false, Map.of(8, sword), Map.of(
                        EquipmentSlot.MAINHAND, new ItemStack(Items.CARROT), EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD))),
                new Case("body-and-saddle", 0, true, false, Map.of(), Map.of(
                        EquipmentSlot.BODY, new ItemStack(Items.WOLF_ARMOR), EquipmentSlot.SADDLE, new ItemStack(Items.SADDLE))));
        try (var out = new PrintWriter(Files.newBufferedWriter(Path.of(args[0])))) {
            out.println("# case\tinput SNBT\tofficial encoded NBT\tlogical selected item");
            for (Case input : cases) {
                var source = input(registry, input);
                var p = allocateFixture();
                var reader = TagValueInput.create(ProblemReporter.DISCARDING, registry, source);
                // Same state fields as LivingEntity.readAdditionalSaveData then Player.readAdditionalSaveData.
                p.gear.setAll(reader.read("equipment", EntityEquipment.CODEC).orElseGet(EntityEquipment::new));
                p.items.load(reader.listOrEmpty("Inventory", ItemStackWithSlot.CODEC));
                p.items.setSelectedSlot(reader.getIntOr("SelectedItemSlot", 0));
                var seen = p.gear.get(EquipmentSlot.MAINHAND);
                var rendered = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, registry);
                if (!p.gear.isEmpty()) rendered.store("equipment", EntityEquipment.CODEC, p.gear);
                p.items.save(rendered.list("Inventory", ItemStackWithSlot.CODEC));
                rendered.putInt("SelectedItemSlot", p.items.getSelectedSlot());
                var bytes = new ByteArrayOutputStream();
                try (var data = new DataOutputStream(bytes)) { NbtIo.writeAnyTag(rendered.buildResult(), data); }
                String hand = BuiltInRegistries.ITEM.getKey(seen.getItem()).toString();
                if ("independent-mainhand-row".equals(input.name()) && !"minecraft:diamond_sword".equals(hand)) {
                    throw new AssertionError("stock persisted mainhand row overrode selected inventory");
                }
                out.printf("%s\t%s\t%s\t%s%n", input.name(), source, HexFormat.of().formatHex(bytes.toByteArray()), hand);
            }
        }
    }

    private static CompoundTag input(RegistryAccess registry, Case data) {
        var output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, registry);
        if (data.inputSelection()) output.putInt("SelectedItemSlot", data.selected());
        var saved = output.list("Inventory", ItemStackWithSlot.CODEC);
        new java.util.TreeMap<>(data.ordinary()).forEach((n, item) -> saved.add(new ItemStackWithSlot(n, item)));
        if (!data.equipment().isEmpty() || data.emptyBacking()) {
            var map = new EntityEquipment();
            data.equipment().forEach(map::set);
            output.store("equipment", EntityEquipment.CODEC, map);
        }
        return output.buildResult();
    }

    private static FixturePlayer allocateFixture() throws Exception {
        Class<?> allocator = Class.forName("sun.misc.Unsafe");
        var field = allocator.getDeclaredField("theUnsafe");
        field.setAccessible(true);
        var p = (FixturePlayer) allocator.getMethod("allocateInstance", Class.class).invoke(field.get(null), FixturePlayer.class);
        p.gear = new PlayerEquipment(p);
        p.items = new Inventory(p, p.gear);
        return p;
    }

    private static final class FixturePlayer extends Player {
        Inventory items;
        PlayerEquipment gear;
        FixturePlayer() { super(null, null); }
        @Override public Inventory getInventory() { return items; }
        @Override public GameType gameMode() { return GameType.SURVIVAL; }
        @Override public ResolvableProfile getProfile() { return ResolvableProfile.createUnresolved("GearFixture"); }
    }
}
