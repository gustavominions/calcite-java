package calcite.rig.vanilla;

import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import net.minecraft.SharedConstants;
import net.minecraft.advancements.AdvancementProgress;
import net.minecraft.advancements.AdvancementType;
import net.minecraft.advancements.CriterionProgress;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.protocol.game.ClientboundSelectAdvancementsTabPacket;
import net.minecraft.network.protocol.game.ClientboundUpdateAdvancementsPacket;
import net.minecraft.network.protocol.game.GameProtocols;
import net.minecraft.network.protocol.game.ServerboundSeenAdvancementsPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.Bootstrap;

public final class AdvancementWireOracle {
    private static final Identifier ROOT = Identifier.parse("test:root"), BRANCH = Identifier.parse("test:branch"),
            HIDDEN = Identifier.parse("test:hidden"), TECHNICAL = Identifier.parse("test:technical"),
            MOON = Identifier.parse("test:moon"), UNKNOWN = Identifier.parse("test:no_such_tab");
    private static final long TIME = 1_700_000_000_000L;

    public static void main(String[] args) throws Exception {
        var stdout = System.out;
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var access = RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
        var client = GameProtocols.CLIENTBOUND_TEMPLATE.bind(RegistryFriendlyByteBuf.decorator(access)).codec();
        var context = new GameProtocols.Context() {
            @Override public boolean hasInfiniteMaterials() { return false; }
            @Override public boolean canUseCommandBlocks() { return false; }
        };
        var server = GameProtocols.SERVERBOUND_TEMPLATE.bind(RegistryFriendlyByteBuf.decorator(access), context).codec();
        int requests = 0, replies = 0, updates = 0, origOrder = 0;
        for (String line : Files.readAllLines(Path.of(args[0]))) {
            var parts = line.split(" ");
            var label = parts[1];
            var bytes = HexFormat.of().parseHex(parts[2]);
            var read = Unpooled.wrappedBuffer(bytes);
            var write = Unpooled.buffer();
            try {
                switch (parts[0]) {
                    case "s" -> {
                        var packet = (ServerboundSeenAdvancementsPacket) server.decode(read);
                        var tab = switch (label) {
                            case "open_root", "same_root" -> ROOT;
                            case "unknown" -> UNKNOWN;
                            case "child" -> BRANCH;
                            case "technical", "technical_clear" -> TECHNICAL;
                            case "other" -> MOON;
                            case "close" -> null;
                            default -> throw new AssertionError(label);
                        };
                        check(java.util.Objects.equals(tab, packet.getTab()), "official opened tab " + label);
                        check(packet.getAction() == (tab == null ? ServerboundSeenAdvancementsPacket.Action.CLOSED_SCREEN
                                : ServerboundSeenAdvancementsPacket.Action.OPENED_TAB), "official action " + label);
                        server.encode(write, packet);
                        requests++;
                    }
                    case "t" -> {
                        var packet = (ClientboundSelectAdvancementsTabPacket) client.decode(read);
                        var tab = switch (label) {
                            case "open_root" -> ROOT;
                            case "other" -> MOON;
                            case "child", "technical_clear" -> null;
                            default -> throw new AssertionError(label);
                        };
                        check(java.util.Objects.equals(tab, packet.getTab()), "official selected tab " + label);
                        client.encode(write, packet);
                        replies++;
                    }
                    case "a" -> {
                        var packet = (ClientboundUpdateAdvancementsPacket) client.decode(read);
                        validateUpdate(packet, label);
                        client.encode(write, packet);
                        if (!Arrays.equals(bytes, ByteBufUtil.getBytes(write))) {
                            var removes = new LinkedHashSet<Identifier>();
                            var progress = new LinkedHashMap<Identifier, AdvancementProgress>();
                            for (var id : List.of(BRANCH, ROOT, HIDDEN)) {
                                if (packet.removed().contains(id)) removes.add(id);
                                if (packet.progress().containsKey(id)) {
                                    progress.put(id, inNativeOrder(packet.progress().get(id), id));
                                }
                            }
                            check(removes.size() == packet.removed().size() && progress.size() == packet.progress().size(),
                                    "all entries recovered in pinned order");
                            write.clear();
                            client.encode(write, new ClientboundUpdateAdvancementsPacket(packet.shouldReset(), packet.added(),
                                    removes, progress, packet.showAdvancements()));
                            origOrder++;
                        }
                        updates++;
                    }
                    default -> throw new AssertionError("unknown oracle row");
                }
                check(!read.isReadable() && Arrays.equals(bytes, ByteBufUtil.getBytes(write)),
                        "exact official re-emission " + parts[0] + " " + label + " got "
                                + HexFormat.of().formatHex(ByteBufUtil.getBytes(write)));
            } finally {
                read.release();
                write.release();
            }
        }
        check(requests == 8 && replies == 4 && updates == 6, "fixture completeness");
        stdout.printf("Official 26.4.1 advancement: %d seen requests, %d tab replies, %d sync packets exact; %d normalized map/set order.%n",
                requests, replies, updates, origOrder);
    }

    private static void validateUpdate(ClientboundUpdateAdvancementsPacket value, String label) {
        var added = switch (label) {
            case "initial" -> List.of(BRANCH, ROOT);
            case "restore_hidden" -> List.of(BRANCH, ROOT, HIDDEN);
            case "unshown_reset" -> List.of(TECHNICAL);
            default -> List.<Identifier>of();
        };
        var progress = switch (label) {
            case "initial" -> List.of(BRANCH, ROOT);
            case "progress" -> List.of(BRANCH);
            case "restore_hidden" -> List.of(BRANCH, ROOT, HIDDEN);
            default -> List.<Identifier>of();
        };
        check(value.shouldReset() == List.of("initial", "unshown_reset", "empty_reset").contains(label), "official reset flag");
        check(value.showAdvancements() == List.of("initial", "remove").contains(label), "official show flag");
        check(value.added().stream().map(p -> p.advancement().id()).toList().equals(added), "official ordered added");
        check(value.removed().size() == (label.equals("remove") ? 2 : 0), "official removal size");
        if (label.equals("remove")) check(value.removed().containsAll(List.of(BRANCH, ROOT)), "official removed values");
        check(value.progress().size() == progress.size() && value.progress().keySet().containsAll(progress), "official progress keys");
        for (var positioned : value.added()) {
            var holder = positioned.advancement();
            var a = holder.value();
            var key = holder.id();
            if (key.equals(TECHNICAL)) {
                check(a.display().isEmpty() && a.parent().isEmpty(), "official no-display root");
                continue;
            }
            var d = a.display().orElseThrow();
            String item = BuiltInRegistries.ITEM.getKey(d.icon().item().value()).toString();
            check(positioned.y() == 0f && d.icon().components().isEmpty(), "official y and no component patch");
            if (key.equals(ROOT)) {
                check(positioned.x() == 0f && a.parent().isEmpty() && d.icon().count() == 2 &&
                        item.equals("minecraft:stone") && d.type() == AdvancementType.TASK && !d.showToast() && !d.hidden()
                        && d.background().orElseThrow().id().toString().endsWith("/stone"), "official root display");
            } else if (key.equals(BRANCH)) {
                check(positioned.x() == 1f && a.parent().orElseThrow().equals(ROOT) && d.icon().count() == 1
                        && item.equals("minecraft:diamond") && d.type() == AdvancementType.CHALLENGE && d.showToast()
                        && a.sendsTelemetryEvent() && d.description().getString().equals("Choose α or β")
                        && a.requirements().requirements().equals(List.of(List.of("alpha", "beta"), List.of("gamma"))),
                        "official challenge and grouped requirements");
            } else {
                check(positioned.x() == 2f && a.parent().orElseThrow().equals(BRANCH) &&
                        item.equals("minecraft:paper") && d.type() == AdvancementType.GOAL && d.hidden(), "official hidden goal");
            }
        }
        if (progress.contains(ROOT)) check(!value.progress().get(ROOT).getCriterion("root").isDone(), "absent root timestamp");
        if (progress.contains(HIDDEN)) check(time(value.progress().get(HIDDEN), "listen") == 1, "hidden goal completion");
        if (progress.contains(BRANCH)) {
            var leaf = value.progress().get(BRANCH);
            check(time(leaf, "alpha") == -1234 && time(leaf, "gamma") == (label.equals("restore_hidden") ? 0 : TIME),
                    "exact signed epoch milliseconds");
            if (label.equals("initial")) check(!leaf.getCriterion("beta").isDone(), "official missing criterion");
            else check(time(leaf, "beta") == TIME + 500, "official acquired criterion");
        }
    }

    // Stock has no public constructor accepting ordered criteria. For this offline verifier
    // only, feed the actual encoder the same decoded criteria in the original iteration order.
    private static AdvancementProgress inNativeOrder(AdvancementProgress progress, Identifier id) throws Exception {
        var fields = new LinkedHashMap<String, CriterionProgress>();
        for (String name : id.equals(BRANCH) ? List.of("alpha", "gamma", "beta")
                : id.equals(ROOT) ? List.of("root") : List.of("listen")) {
            var decoded = progress.getCriterion(name);
            check(decoded != null, "complete decoded progress field");
            fields.put(name, decoded);
        }
        var ordered = AdvancementProgress.class.getDeclaredConstructor(java.util.Map.class);
        ordered.setAccessible(true);
        return ordered.newInstance(fields);
    }

    private static long time(AdvancementProgress progress, String name) {
        return progress.getCriterion(name).getObtained().toEpochMilli();
    }

    private static void check(boolean pass, String label) { if (!pass) throw new AssertionError(label); }
}
