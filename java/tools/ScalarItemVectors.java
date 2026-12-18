package calcite.rig.vanilla;

import java.io.PrintWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import net.minecraft.SharedConstants;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.game.ClientboundContainerSetSlotPacket;
import net.minecraft.network.protocol.game.GameProtocols;
import net.minecraft.network.protocol.game.ServerboundSetCreativeModeSlotPacket;
import net.minecraft.server.Bootstrap;
import net.minecraft.util.Unit;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** Official 26.4.1 item defaults and independent scalar patch codec vectors. */
public final class ScalarItemVectors {

    private static final int SLOT = 36, CONTAINER = 0, STATE = 128;

    public static void main(String[] args) throws Exception {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var registry = RegistriesProbe.access();
        List<DataComponentType<?>> types = List.of(DataComponents.DAMAGE, DataComponents.REPAIR_COST,
                DataComponents.UNBREAKABLE, DataComponents.ENCHANTMENT_GLINT_OVERRIDE);
        try (var out = new PrintWriter(Files.newBufferedWriter(Path.of(args[0])))) {
            var items = BuiltInRegistries.ITEM;
            var components = BuiltInRegistries.DATA_COMPONENT_TYPE;
            out.printf("R\t26.4.1\t%d\t%d\t%d%n", items.size(), components.size(), items.getId(Items.AIR));
            for (var type : types) out.printf("C\t%d\t%s%n", components.getId(type), components.getKey(type));
            for (int id = 0; id < items.size(); id++) {
                var value = items.byId(id);
                if (value == null || items.getId(value) != id) throw new AssertionError("registry gap");
                @SuppressWarnings("deprecation")
                var defaults = value.builtInRegistryHolder().components();
                out.printf("I\t%d\t%s\t%d\t%s", id, items.getKey(value), defaults.getOrDefault(DataComponents.MAX_STACK_SIZE, 1),
                        value(defaults.get(DataComponents.MAX_DAMAGE)));
                for (var type : types) out.print("\t" + value(defaults.get(type)));
                out.println();
            }
        }
        var decorator = RegistryFriendlyByteBuf.decorator(registry);
        var context = new GameProtocols.Context() {
            @Override public boolean hasInfiniteMaterials() { return true; }
            @Override public boolean canUseCommandBlocks() { return false; }
        };
        var serverbound = GameProtocols.SERVERBOUND_TEMPLATE.bind(decorator, context).codec();
        var clientbound = GameProtocols.CLIENTBOUND_TEMPLATE.bind(decorator).codec();
        try (var out = new PrintWriter(Files.newBufferedWriter(Path.of(args[1])))) {
            out.println("# Official 26.4.1 packet body fixtures for canonical scalar component patches");
            out.println("# case<TAB>item-id<TAB>count<TAB>sorted patch<TAB>effective values<TAB>encoded creative body<TAB>encoded slot body");
            int stone = BuiltInRegistries.ITEM.getId(Items.STONE);
            var cases = new java.util.LinkedHashMap<String, ItemStack>();
            cases.put("empty", ItemStack.EMPTY);
            cases.put("unpatched", new ItemStack(Items.STONE, 7));
            var damage = new ItemStack(Items.DIAMOND_SWORD);
            damage.set(DataComponents.DAMAGE, 1);
            cases.put("damage-one", damage);
            damage = new ItemStack(Items.DIAMOND_SWORD);
            damage.set(DataComponents.DAMAGE, 255);
            cases.put("damage-multibyte", damage);
            var defaults = new ItemStack(Items.DIAMOND_SWORD);
            defaults.set(DataComponents.DAMAGE, defaults.getOrDefault(DataComponents.DAMAGE, 0));
            cases.put("default-add-elided", defaults);
            var removed = new ItemStack(Items.DIAMOND_SWORD);
            removed.remove(DataComponents.DAMAGE);
            cases.put("remove-default-damage", removed);
            var missing = new ItemStack(Items.DIAMOND_SWORD);
            missing.remove(DataComponents.UNBREAKABLE);
            cases.put("absent-removal-elided", missing);
            var unbreakable = new ItemStack(Items.DIAMOND_SWORD);
            unbreakable.set(DataComponents.UNBREAKABLE, Unit.INSTANCE);
            cases.put("unit", unbreakable);
            var repair = new ItemStack(Items.DIAMOND_SWORD);
            repair.set(DataComponents.REPAIR_COST, 133);
            cases.put("repair-multibyte", repair);
            var falseGlint = new ItemStack(Items.STONE, 5);
            falseGlint.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, false);
            cases.put("explicit-false", falseGlint);
            var trueGlint = new ItemStack(Items.STONE, 5);
            trueGlint.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
            cases.put("explicit-true", trueGlint);
            var order = new ItemStack(Items.DIAMOND_SWORD);
            order.set(DataComponents.REPAIR_COST, 130);
            order.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, false);
            order.set(DataComponents.UNBREAKABLE, Unit.INSTANCE);
            order.set(DataComponents.DAMAGE, 6);
            cases.put("four-scalar-order", order);
            var mix = new ItemStack(Items.DIAMOND_SWORD);
            mix.remove(DataComponents.REPAIR_COST);
            mix.set(DataComponents.DAMAGE, 6);
            mix.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
            mix.remove(DataComponents.UNBREAKABLE);
            cases.put("mixed-add-remove", mix);
            var alternate = new ItemStack(Items.DIAMOND_SWORD);
            alternate.set(DataComponents.DAMAGE, 6);
            alternate.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, false);
            alternate.set(DataComponents.REPAIR_COST, 130);
            cases.put("alternate-order", alternate);
            var stoneRemoved = new ItemStack(Items.STONE, 3);
            stoneRemoved.remove(DataComponents.REPAIR_COST);
            cases.put("stone-default-removal", stoneRemoved);
            var unsupported = new ItemStack(Items.STONE, 3);
            unsupported.set(DataComponents.WAXED, Unit.INSTANCE);
            cases.put("unsupported-waxed", unsupported);
            if (stone != 1) throw new AssertionError("pinned stone ID changed");
            for (var entry : cases.entrySet()) {
                var wanted = entry.getValue();
                var snapshot = wanted.getComponentsPatch().split();
                var fields = new ArrayList<String>();
                var effective = new ArrayList<String>();
                for (var component : types) {
                    var name = BuiltInRegistries.DATA_COMPONENT_TYPE.getKey(component).getPath();
                    Object v = snapshot.added().get(component);
                    if (v != null) fields.add(name + "=" + value(v));
                    else if (snapshot.removed().contains(component)) fields.add(name + "=-");
                    effective.add(value(wanted.get(component)));
                }
                String creative = encoded(serverbound, new ServerboundSetCreativeModeSlotPacket(SLOT, wanted), wanted);
                String update = encoded(clientbound, new ClientboundContainerSetSlotPacket(CONTAINER, STATE, SLOT, wanted), wanted);
                out.printf("%s\t%d\t%d\t%s\t%s\t%s\t%s%n", entry.getKey(),
                        wanted.isEmpty() ? 0 : BuiltInRegistries.ITEM.getId(wanted.getItem()), wanted.getCount(),
                        String.join(",", fields), String.join(",", effective), creative, update);
            }
        }
    }

    private static String value(Object value) {
        if (value == null) return "-";
        if (value == Unit.INSTANCE) return "unit";
        return value.toString();
    }

    private static <T> String encoded(StreamCodec<ByteBuf, T> codec, T message, ItemStack wanted) {
        var b = Unpooled.buffer();
        try {
            codec.encode(b, message);
            String bytes = ByteBufUtil.hexDump(b);
            Object decoded = codec.decode(b);
            ItemStack got = switch (decoded) {
                case ServerboundSetCreativeModeSlotPacket p -> p.itemStack();
                case ClientboundContainerSetSlotPacket p -> p.getItem();
                default -> throw new AssertionError("unused packet");
            };
            if (b.isReadable() || !ItemStack.matches(wanted, got)) throw new AssertionError("native codec self-check failed");
            return bytes;
        } finally {
            b.release();
        }
    }
}
