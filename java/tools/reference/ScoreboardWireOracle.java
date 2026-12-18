package calcite.rig.vanilla;

import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import java.io.DataInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import net.minecraft.SharedConstants;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.numbers.BlankFormat;
import net.minecraft.network.chat.numbers.FixedFormat;
import net.minecraft.network.chat.numbers.StyledFormat;
import net.minecraft.network.protocol.game.ClientboundResetScorePacket;
import net.minecraft.network.protocol.game.ClientboundSetDisplayObjectivePacket;
import net.minecraft.network.protocol.game.ClientboundSetObjectivePacket;
import net.minecraft.network.protocol.game.ClientboundSetPlayerTeamPacket;
import net.minecraft.network.protocol.game.ClientboundSetScorePacket;
import net.minecraft.network.protocol.game.GameProtocols;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.scores.DisplaySlot;
import net.minecraft.world.scores.Team;
import net.minecraft.world.scores.TeamColor;
import net.minecraft.world.scores.criteria.ObjectiveCriteria.RenderType;
import static net.minecraft.network.protocol.game.ClientboundSetPlayerTeamPacket.Action.ADD;
import static net.minecraft.network.protocol.game.ClientboundSetPlayerTeamPacket.Action.REMOVE;

/** The real 26.4.1 protocol, independent decoding and canonical re-emission. */
public final class ScoreboardWireOracle {
    public static void main(String[] args) throws Exception {
        var stdout = System.out;
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var access = RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
        var codec = GameProtocols.CLIENTBOUND_TEMPLATE.bind(RegistryFriendlyByteBuf.decorator(access)).codec();
        check(DisplaySlot.values().length == 19, "pinned display slot count");
        check(TeamColor.values().length == 16, "pinned team color count");
        try (var in = new DataInputStream(Files.newInputStream(Path.of(args[0])))) {
            for (int i = 0; i < 60; i++) {
                int n = in.readInt();
                check(n > 0 && n < 4096, "expected small authored fixture");
                byte[] bytes = in.readNBytes(n);
                check(bytes.length == n, "truncated gathered fixture");
                var body = Unpooled.wrappedBuffer(bytes);
                var encoded = Unpooled.buffer();
                try {
                    var p = codec.decode(body);
                    switch (p) {
                        case ClientboundSetObjectivePacket o -> objective(i, o);
                        case ClientboundSetDisplayObjectivePacket d -> display(i, d);
                        case ClientboundSetScorePacket s -> score(i, s);
                        case ClientboundResetScorePacket r -> {
                            check((i == 15 || i == 16) && r.owner().equals("Alice")
                                    && (i == 15 ? "gate".equals(r.objectiveName()) : r.objectiveName() == null), "reset sense");
                        }
                        case ClientboundSetPlayerTeamPacket t -> team(i, t);
                        default -> throw new AssertionError("unexpected official packet " + p);
                    }
                    codec.encode(encoded, p);
                    check(!body.isReadable() && Arrays.equals(bytes, ByteBufUtil.getBytes(encoded)),
                            "official byte identity at fixture " + i);
                } finally {
                    encoded.release(); body.release();
                }
            }
            check(in.read() == -1, "unconsumed fixtures");
        }
        stdout.println("Official 26.4.1 scoreboard/team: 25 exact pinned native bodies and 35 exact exhaustive slot/color packets.");
    }

    private static void objective(int i, ClientboundSetObjectivePacket o) {
        check(o.getObjectiveName().equals("gate"), "objective name");
        int method = switch (i) { case 0 -> 0; case 18 -> 1; case 4, 5, 6, 7, 8 -> 2;
            default -> throw new AssertionError("unexpected objective fixture " + i); };
        check(o.getMethod() == method, "objective method");
        if (method == 1) return;
        check(o.getDisplayName().getString().equals("Trials"), "objective component");
        check(o.getRenderType() == (i == 0 ? RenderType.INTEGER : RenderType.HEARTS), "render type");
        var f = o.getNumberFormat().orElse(null);
        switch (i) {
            case 5 -> check(f instanceof BlankFormat && f.format(1).getString().isEmpty(), "objective blank");
            case 6 -> check(f instanceof StyledFormat s && s.style().getColor().getValue() == 0xffaa00,
                    "objective style gold");
            case 7 -> check(f instanceof FixedFormat && f.format(1).getString().equals("∞"), "objective fixed");
            default -> check(f == null, "absent objective format");
        }
    }

    private static void display(int i, ClientboundSetDisplayObjectivePacket d) {
        if (i >= 25 && i < 44) {
            check(d.getSlot() == DisplaySlot.values()[i - 25] && d.getSlot().id() == i - 25
                    && d.getObjectiveName() == null, "display ordinal and empty-string sentinel");
            return;
        }
        check(switch (i) {
            case 1 -> d.getSlot() == DisplaySlot.SIDEBAR && "gate".equals(d.getObjectiveName());
            case 3 -> d.getSlot() == DisplaySlot.TEAM_WHITE && "gate".equals(d.getObjectiveName());
            case 17 -> d.getSlot() == DisplaySlot.TEAM_WHITE && d.getObjectiveName() == null;
            default -> false;
        }, "native display fixture " + i);
    }

    private static void score(int i, ClientboundSetScorePacket s) {
        check(s.objectiveName().equals("gate"), "score objective");
        check(switch (i) {
            case 2, 9, 10 -> s.owner().equals("Alice") && s.score() == -42;
            case 11, 12 -> s.owner().equals("Bob") && s.score() == Integer.MIN_VALUE;
            case 13, 14 -> s.owner().equals("Charlie") && s.score() == Integer.MAX_VALUE;
            default -> false;
        }, "native signed score " + i);
        if (i == 9 || i == 10) check(s.display().orElseThrow().getString().equals("Alicé 🧭"), "score label UTF");
        else check(s.display().isEmpty(), "absent score label");
        var f = s.numberFormat().orElse(null);
        switch (i) {
            case 10 -> check(f instanceof FixedFormat && f.format(-42).getString().equals("∞"), "score fixed");
            case 12 -> check(f instanceof BlankFormat, "score blank");
            case 14 -> check(f instanceof StyledFormat s2 && s2.style().getColor().getValue() == 0xffaa00, "score styled");
            default -> check(f == null, "absent score format");
        }
    }

    private static void team(int i, ClientboundSetPlayerTeamPacket t) {
        check(t.getName().equals(i == 23 ? "travellers" : "guides"), "team name");
        if (i >= 44 && i < 60) {
            int id = i - 44;
            var p = t.getParameters().orElseThrow();
            check(p.color().orElseThrow() == TeamColor.values()[id]
                            && p.nameTagVisibility() == Team.Visibility.values()[id % 4]
                            && p.collisionRule() == Team.CollisionRule.values()[(id + 1) % 4]
                            && Byte.toUnsignedInt(p.options()) == (0xa0 | (id % 4)),
                    "color/rules/reserved team bits at ID " + id);
            check(t.getPlayers().isEmpty() && t.getTeamAction() == null && t.getPlayerAction() == null,
                    "parameter update has no members");
            return;
        }
        switch (i) {
            case 19, 23 -> {
                var p = t.getParameters().orElseThrow();
                check(p.color().isEmpty() && p.options() == 3 && t.getPlayers().equals(List.of("Alice"))
                        && t.getTeamAction() == ADD && t.getPlayerAction() == ADD, "add full team");
            }
            case 20 -> {
                var p = t.getParameters().orElseThrow();
                check(p.displayName().getString().equals("Guides") && p.playerPrefix().getString().equals("[G] ")
                        && p.playerSuffix().getString().equals(" ◆") && p.color().orElseThrow() == TeamColor.GOLD
                        && p.nameTagVisibility() == Team.Visibility.HIDE_FOR_OTHER_TEAMS
                        && p.collisionRule() == Team.CollisionRule.PUSH_OWN_TEAM && p.options() == 2, "team parameters");
                check(t.getTeamAction() == null && t.getPlayerAction() == null && t.getPlayers().isEmpty(), "update only");
            }
            case 21 -> check(t.getTeamAction() == null && t.getPlayerAction() == ADD
                    && t.getPlayers().equals(List.of("Bob")) && t.getParameters().isEmpty(), "add member only");
            case 22 -> check(t.getTeamAction() == null && t.getPlayerAction() == REMOVE
                    && t.getPlayers().equals(List.of("Alice")) && t.getParameters().isEmpty(), "remove member only");
            case 24 -> check(t.getTeamAction() == REMOVE && t.getPlayerAction() == null
                    && t.getParameters().isEmpty() && t.getPlayers().isEmpty(), "remove team only");
            default -> throw new AssertionError("unexpected team fixture " + i);
        }
    }
    private static void check(boolean ok, String why) { if (!ok) throw new AssertionError(why); }
}
