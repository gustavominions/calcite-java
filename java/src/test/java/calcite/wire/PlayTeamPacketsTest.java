package calcite.wire;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import static calcite.wire.PlayTeamPackets.*;
import static calcite.wire.PlayScoreboardPacketsTest.*;

public final class PlayTeamPacketsTest {
    private static final String GUIDES = "guides", TRAVELLERS = "travellers";
    private static Parameters basic(String name) {
        return new Parameters(text(name), text(""), text(""), Visibility.ALWAYS, Collision.ALWAYS, Optional.empty(), 3);
    }
    static List<Team> fixture() {
        return List.of(new Team(GUIDES, new Add(basic(GUIDES), List.of("Alice"))),
                new Team(GUIDES, new Update(new Parameters(text("Guides"), text("[G] "), text(" ◆"),
                        Visibility.HIDE_FOR_OTHER_TEAMS, Collision.PUSH_OWN_TEAM, Optional.of(Color.GOLD), 2))),
                new Team(GUIDES, new AddPlayers(List.of("Bob"))),
                new Team(GUIDES, new RemovePlayers(List.of("Alice"))),
                new Team(TRAVELLERS, new Add(basic(TRAVELLERS), List.of("Alice"))),
                new Team(GUIDES, Remove.INSTANCE));
    }
    static List<Team> colors() {
        var out = new ArrayList<Team>();
        for (var color : Color.values()) {
            int id = color.ordinal();
            out.add(new Team(GUIDES, new Update(new Parameters(text("team"), text(""), text(""),
                    Visibility.values()[id % 4], Collision.values()[(id + 1) % 4], Optional.of(color), 0xa0 | (id % 4)))));
        }
        return out;
    }
    public static void main(String[] args) throws Exception {
        var nativeBodies = nativeBodies();
        var expected = fixture();
        check(nativeBodies.size() == 25 && expected.size() == 6, "native team fixture size");
        for (int i = 0; i < expected.size(); i++) {
            var body = nativeBodies.get(19 + i);
            exact(expected.get(i).encode(), body, "native team body " + i);
            var decoded = decode(body);
            check(expected.get(i).equals(decoded), "decoded native team body " + i);
            exact(decoded.encode(), body, "round-trip team body " + i);
            rejectPrefixAndTail(body, PlayTeamPackets::decode);
        }
        for (var colored : colors()) {
            var decoded = decode(colored.encode());
            check(decoded.equals(colored), "opaque team bits or enum IDs changed");
            var p = ((Update)decoded.action()).parameters();
            check(p.seeFriendlyInvisibles() == ((p.options() & 2) != 0)
                    && p.friendlyFire() == ((p.options() & 1) != 0), "known team option bits");
        }
        var ordered = new Team(GUIDES, new AddPlayers(List.of("Z", "A", "Z", "é🧭")));
        check(decode(ordered.encode()).equals(ordered), "wire preserves member order and duplicates");
        var empty = new Team(GUIDES, new AddPlayers(List.of()));
        check(decode(empty.encode()).equals(empty), "empty membership delta");
        denied(() -> decode(team(5).toByteArray()));
        denied("-1 elements is negative", () -> decode(team(3).varInt(-1).toByteArray()));
        denied("2147483647 elements, but only 0 bytes left", () -> decode(team(4).varInt(Integer.MAX_VALUE).toByteArray()));
        denied(() -> decode(params().varInt(4).varInt(0).bool(false).u8(0).toByteArray()));
        denied(() -> decode(params().varInt(0).varInt(-1).bool(false).u8(0).toByteArray()));
        denied(() -> decode(params().varInt(0).varInt(0).bool(true).varInt(16).u8(0).toByteArray()));
        denied(() -> decode(nativeBodies.getFirst()));
        System.out.println("Teams: 6 exact Calcite 779 team bodies, all five methods, optional color, ordered players and full option byte");
    }
    private static PacketWriter team(int kind) { return new PacketWriter().varInt(TEAM).string("t", 32).u8(kind); }
    private static PacketWriter params() { return team(2).raw(new byte[]{8,0,0,8,0,0,8,0,0}); }
}
