package calcite.wire;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import static calcite.wire.PacketRegistry.Direction.CLIENTBOUND;
import static calcite.wire.PlayPacketSupport.*;
import static calcite.wire.PlayScoreboardPackets.*;

/** Protocol 779 team mutations; does not keep memberships or apply rules. */
public final class PlayTeamPackets {
    private static final int ID = id(CLIENTBOUND, "set_player_team");
    public static final int FRIENDLY_FIRE = 1;
    public static final int SEE_FRIENDLY_INVISIBLES = 2;

    public enum Visibility { ALWAYS, NEVER, HIDE_FOR_OTHER_TEAMS, HIDE_FOR_OWN_TEAM }
    public enum Collision { ALWAYS, NEVER, PUSH_OTHER_TEAMS, PUSH_OWN_TEAM }
    public enum Color {
        BLACK, DARK_BLUE, DARK_GREEN, DARK_AQUA, DARK_RED, DARK_PURPLE, GOLD, GRAY,
        DARK_GRAY, BLUE, GREEN, AQUA, RED, LIGHT_PURPLE, YELLOW, WHITE
    }
    private static final Visibility[] VISIBILITY = Visibility.values();
    private static final Collision[] COLLISION = Collision.values();
    private static final Color[] COLOR = Color.values();

    private PlayTeamPackets() {}

    /** Only the low two option bits have meaning here; keep the whole byte, unchanged. */
    public record Parameters(NbtCodec.Tag displayName, NbtCodec.Tag prefix, NbtCodec.Tag suffix,
                             Visibility visibility, Collision collision, Optional<Color> color, int options) {
        public Parameters {
            requireText(displayName);
            requireText(prefix);
            requireText(suffix);
            Objects.requireNonNull(visibility);
            Objects.requireNonNull(collision);
            Objects.requireNonNull(color);
            if (options < 0 || options > 255) throw new IllegalArgumentException("team options are an unsigned byte");
        }
        public boolean friendlyFire() { return (options & FRIENDLY_FIRE) != 0; }
        public boolean seeFriendlyInvisibles() { return (options & SEE_FRIENDLY_INVISIBLES) != 0; }
    }
    public sealed interface Action permits Add, Remove, Update, AddPlayers, RemovePlayers {}
    public record Add(Parameters parameters, List<String> players) implements Action {
        public Add { Objects.requireNonNull(parameters); players = List.copyOf(players); }
    }
    public enum Remove implements Action { INSTANCE }
    public record Update(Parameters parameters) implements Action {
        public Update { Objects.requireNonNull(parameters); }
    }
    public record AddPlayers(List<String> players) implements Action {
        public AddPlayers { players = List.copyOf(players); }
    }
    public record RemovePlayers(List<String> players) implements Action {
        public RemovePlayers { players = List.copyOf(players); }
    }

    public record Team(String name, Action action) {
        public Team { Objects.requireNonNull(name); Objects.requireNonNull(action); }
        public byte[] encode() throws IOException {
            var w = new PacketWriter().varInt(ID).string(name, MAX_STRING);
            switch (action) {
                case Add a -> { writeParameters(w.u8(0), a.parameters()); writeNames(w, a.players()); }
                case Remove ignored -> w.u8(1);
                case Update u -> writeParameters(w.u8(2), u.parameters());
                case AddPlayers a -> writeNames(w.u8(3), a.players());
                case RemovePlayers a -> writeNames(w.u8(4), a.players());
            }
            return finish(w);
        }
    }

    public static Team decode(byte[] bytes) throws IOException {
        var r = expect(bytes, ID);
        String name = r.string(MAX_STRING);
        Action action = switch (r.u8()) {
            case 0 -> new Add(readParameters(r), readNames(r));
            case 1 -> Remove.INSTANCE;
            case 2 -> new Update(readParameters(r));
            case 3 -> new AddPlayers(readNames(r));
            case 4 -> new RemovePlayers(readNames(r));
            default -> throw new ProtocolException("unknown team packet method");
        };
        r.finish();
        return new Team(name, action);
    }

    private static Parameters readParameters(PacketReader r) throws IOException {
        return new Parameters(readText(r), readText(r), readText(r),
                byId(VISIBILITY, r.varInt(), "team name visibility"),
                byId(COLLISION, r.varInt(), "team collision rule"),
                r.bool() ? Optional.of(byId(COLOR, r.varInt(), "team color")) : Optional.empty(), r.u8());
    }
    private static void writeParameters(PacketWriter w, Parameters p) throws IOException {
        writeText(w, p.displayName());
        writeText(w, p.prefix());
        writeText(w, p.suffix());
        w.varInt(p.visibility().ordinal()).varInt(p.collision().ordinal()).bool(p.color().isPresent());
        if (p.color().isPresent()) w.varInt(p.color().orElseThrow().ordinal());
        w.u8(p.options());
    }
    private static List<String> readNames(PacketReader r) throws IOException {
        int size = r.varInt();
        if (size < 0) throw new ProtocolException(size + " elements is negative");
        if (size > r.remaining())
            throw new ProtocolException(size + " elements, but only " + r.remaining() + " bytes left");
        var names = new ArrayList<String>(Math.min(size, 4096));
        for (int i = 0; i < size; i++) names.add(r.string(MAX_STRING));
        return names;
    }
    private static void writeNames(PacketWriter w, List<String> names) throws ProtocolException {
        if (names.size() > MAX_PAYLOAD - w.size()) throw new ProtocolException("team names exceed wire budget");
        w.varInt(names.size());
        for (String player : names) {
            w.string(player, MAX_STRING);
            if (w.size() > MAX_PAYLOAD) throw new ProtocolException("team names exceed wire budget");
        }
    }
}
