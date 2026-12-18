package calcite.rig.vanilla;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import java.io.PrintWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import net.minecraft.SharedConstants;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.game.ClientboundContainerSetSlotPacket;
import net.minecraft.network.protocol.game.ClientboundSetCursorItemPacket;
import net.minecraft.network.protocol.game.GameProtocols;
import net.minecraft.network.protocol.game.ServerboundSetCreativeModeSlotPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.Bootstrap;
import net.minecraft.util.Unit;
import net.minecraft.world.item.ItemStack;

/** Reference generator using the official item prototypes, strict item check and actual 26.4.1 packets. */
public final class ExtendedStockItemVectors {
    private static final short SLOT = 36;
    private static final int STATE = 128;

    public static void main(String[] args) throws Exception {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var access = RegistriesProbe.access();
        var items = BuiltInRegistries.ITEM;
        var components = BuiltInRegistries.DATA_COMPONENT_TYPE;
        try (var out = new PrintWriter(Files.newBufferedWriter(Path.of(args[1])))) {
            out.printf("R\t26.4.1\t%d\t%d%n", items.size(), components.size());
            for (var c : List.of(DataComponents.MAX_STACK_SIZE, DataComponents.MAX_DAMAGE, DataComponents.WAXED)) {
                out.printf("C\t%d\t%s%n", components.getId(c), components.getKey(c));
            }
            int id = -1;
            for (var item : items) {
                id++;
                if (id != items.getId(item)) throw new AssertionError("item registry order");
                @SuppressWarnings("deprecation")
                DataComponentMap prototype = item.builtInRegistryHolder().components();
                if (!prototype.has(DataComponents.MAX_STACK_SIZE)) out.println("N\t" + id);
                if (prototype.has(DataComponents.WAXED)) out.println("W\t" + id);
            }
        }
        var decorator = RegistryFriendlyByteBuf.decorator(access);
        var clientbound = GameProtocols.CLIENTBOUND_TEMPLATE.bind(decorator).codec();
        var context = new GameProtocols.Context() {
            @Override public boolean hasInfiniteMaterials() { return true; }
            @Override public boolean canUseCommandBlocks() { return false; }
        };
        var creative = GameProtocols.SERVERBOUND_TEMPLATE.bind(decorator, context).codec();
        try (var out = new PrintWriter(Files.newBufferedWriter(Path.of(args[2])))) {
            out.println("# case\titem ID\tmaximum stack\thas maximum stack\thas maximum damage\tmaximum damage\tclamped damage\tstrict scalar result\tclientbound slot\tclientbound cursor\tcreative body for denial checks");
            for (var line : Files.readAllLines(Path.of(args[0]))) {
                if (line.isBlank() || line.startsWith("#")) continue;
                var f = line.split("\t", -1);
                var item = items.getValue(Identifier.withDefaultNamespace(f[1]));
                if (item == null) throw new IllegalArgumentException("missing item " + f[1]);
                int count = Integer.parseInt(f[2]);
                ItemStack stack = count == 0 ? ItemStack.EMPTY : new ItemStack(item, count);
                if (!f[3].equals("-")) {
                    for (String entry : f[3].split(",")) {
                        var fields = entry.split("=", -1);
                        switch (fields[0]) {
                            case "max_stack_size" -> set(stack, DataComponents.MAX_STACK_SIZE, integer(fields[1]));
                            case "max_damage" -> set(stack, DataComponents.MAX_DAMAGE, integer(fields[1]));
                            case "damage" -> set(stack, DataComponents.DAMAGE, integer(fields[1]));
                            case "repair_cost" -> set(stack, DataComponents.REPAIR_COST, integer(fields[1]));
                            case "waxed" -> set(stack, DataComponents.WAXED, unit(fields[1]));
                            case "unbreakable" -> set(stack, DataComponents.UNBREAKABLE, unit(fields[1]));
                            case "enchantment_glint_override" -> set(stack, DataComponents.ENCHANTMENT_GLINT_OVERRIDE,
                                    fields[1].equals("-") ? null : Boolean.valueOf(fields[1]));
                            case "creative_slot_lock" -> set(stack, DataComponents.CREATIVE_SLOT_LOCK, unit(fields[1]));
                            case "custom_name" -> set(stack, DataComponents.CUSTOM_NAME,
                                    net.minecraft.network.chat.Component.literal(fields[1]));
                            default -> throw new AssertionError("unknown case component " + fields[0]);
                        }
                    }
                }
                String result = ItemStack.validateStrict(stack).error().map(e -> e.message()).orElse("valid");
                String slot = encoded(clientbound, new ClientboundContainerSetSlotPacket(0, STATE, SLOT, stack), stack);
                String cursor = encoded(clientbound, new ClientboundSetCursorItemPacket(stack), stack);
                // These bytes are local denial vectors only; they do not exercise an authenticated creative handler.
                String serverbound = f[3].matches(".*(max_stack_size|max_damage|waxed|creative_slot_lock|custom_name)=.*")
                        && !stack.getComponentsPatch().isEmpty()
                        ? creativeBytes(creative, new ServerboundSetCreativeModeSlotPacket(SLOT, stack)) : "-";
                out.printf("%s\t%d\t%d\t%s\t%s\t%d\t%d\t%s\t%s\t%s\t%s%n", f[0], items.getId(item),
                        stack.getMaxStackSize(), stack.has(DataComponents.MAX_STACK_SIZE), stack.has(DataComponents.MAX_DAMAGE),
                        stack.getMaxDamage(), stack.getDamageValue(), result, slot, cursor, serverbound);
            }
        }
    }

    private static Integer integer(String s) { return s.equals("-") ? null : Integer.valueOf(s); }
    private static Unit unit(String s) { return s.equals("-") ? null : Unit.INSTANCE; }
    private static <T> void set(ItemStack stack, DataComponentType<T> type, T value) {
        if (value == null) stack.remove(type); else stack.set(type, value);
    }

    private static <T> String encoded(StreamCodec<ByteBuf, T> codec, T message, ItemStack wanted) {
        var b = Unpooled.buffer();
        try {
            codec.encode(b, message);
            String bytes = ByteBufUtil.hexDump(b);
            Object decoded = codec.decode(b);
            ItemStack got = switch (decoded) {
                case ClientboundSetCursorItemPacket p -> p.contents();
                case ClientboundContainerSetSlotPacket p -> p.getItem();
                default -> throw new AssertionError("not a clientbound item packet");
            };
            if (b.isReadable() || !ItemStack.matches(wanted, got)) throw new AssertionError("native clientbound round trip");
            return bytes;
        } finally {
            b.release();
        }
    }

    private static <T> String creativeBytes(StreamCodec<ByteBuf, T> codec, T packet) {
        var b = Unpooled.buffer();
        try {
            codec.encode(b, packet);
            return ByteBufUtil.hexDump(b);
        } finally {
            b.release();
        }
    }
}
