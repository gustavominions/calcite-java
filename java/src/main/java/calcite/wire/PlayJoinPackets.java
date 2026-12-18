package calcite.wire;

import calcite.world.BlockPos;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import static calcite.wire.MinecraftProtocol.State.PLAY;
import static calcite.wire.PacketRegistry.Direction.CLIENTBOUND;

/** The first four 26.4.1 clientbound Play packets. These are packet bodies including ID, not TCP frames. */
public final class PlayJoinPackets {
    private PlayJoinPackets() {}
    private static final int LOGIN = id("login"), DIFFICULTY = id("change_difficulty"),
            ABILITIES = id("player_abilities"), HELD_SLOT = id("set_held_slot");
    // Local resource policy, not a claim that vanilla imposes this exact count.
    private static final int MAX_LEVELS = 65536, MAX_STRING = 32767;
    private static int id(String name) {
        int id = PacketRegistry.id(PLAY, CLIENTBOUND, name);
        if (id < 0) throw new ExceptionInInitializerError(name);
        return id;
    }

    public enum GameMode {
        SURVIVAL, CREATIVE, ADVENTURE, SPECTATOR;
        static GameMode byId(int value) {
            return switch (value) { case 1 -> CREATIVE; case 2 -> ADVENTURE; case 3 -> SPECTATOR; default -> SURVIVAL; };
        }
    }
    public enum Difficulty {
        PEACEFUL, EASY, NORMAL, HARD;
        static Difficulty byId(int value) {
            return switch (value & 3) { case 1 -> EASY; case 2 -> NORMAL; case 3 -> HARD; default -> PEACEFUL; };
        }
    }
    public record GlobalPos(String dimension, BlockPos pos) {
        public GlobalPos { Objects.requireNonNull(dimension); Objects.requireNonNull(pos); }
    }
    public record SpawnInfo(int dimensionType, String dimension, GameMode mode, Optional<GameMode> previousMode,
                            boolean flat, Optional<GlobalPos> lastDeath, int portalCooldown, int seaLevel) {
        public SpawnInfo {
            Objects.requireNonNull(dimension); Objects.requireNonNull(mode);
            Objects.requireNonNull(previousMode); Objects.requireNonNull(lastDeath);
        }
    }
    public record Login(int entityId, boolean hardcore, List<String> dimensions, int maxPlayers,
                        int chunkRadius, int simulationDistance, boolean reducedDebug, boolean showDeathScreen,
                        boolean limitedCrafting, SpawnInfo spawn, boolean onlineMode, boolean enforcesSecureChat) {
        public Login { dimensions = List.copyOf(dimensions); Objects.requireNonNull(spawn); }
    }
    public record DifficultyChange(Difficulty difficulty, boolean locked) {
        public DifficultyChange { Objects.requireNonNull(difficulty); }
    }
    /** The four transmitted ability flags and speeds. mayBuild belongs to saved state, not this packet. */
    public record Abilities(boolean invulnerable, boolean flying, boolean mayFly, boolean instantBuild,
                            float flyingSpeed, float walkingSpeed) {
        public static Abilities of(GameMode mode) {
            Objects.requireNonNull(mode);
            boolean creative = mode == GameMode.CREATIVE, spectator = mode == GameMode.SPECTATOR;
            return new Abilities(creative || spectator, spectator, creative || spectator, creative, .05f, .1f);
        }
    }
    public record Prefix(Login login, DifficultyChange difficulty, Abilities abilities, int heldSlot) {
        public Prefix { Objects.requireNonNull(login); Objects.requireNonNull(difficulty); Objects.requireNonNull(abilities); }
        /** The order in upstream test.play.joining; the next packet (not emitted here) is update_recipes. */
        public List<byte[]> encode() throws ProtocolException {
            return List.of(writeLogin(login), writeDifficulty(difficulty), writeAbilities(abilities), writeHeldSlot(heldSlot));
        }
    }

    private static PacketReader expect(byte[] bytes, int expected) throws ProtocolException {
        if (bytes.length > TcpFrameCodec.MAX_INFLATED_BYTES) throw new ProtocolException("Play packet too large");
        var r = new PacketReader(bytes);
        if (r.varInt() != expected) throw new ProtocolException("unexpected Play packet, expected ID " + expected);
        return r;
    }
    private static void identifier(PacketWriter w, String name) throws ProtocolException {
        String canonical = ConfigurationPackets.id(name);
        if (canonical.length() > MAX_STRING) throw new ProtocolException("resource identifier exceeds string limit");
        w.string(canonical, MAX_STRING);
    }
    private static String identifier(PacketReader r) throws ProtocolException {
        return ConfigurationPackets.id(r.string(MAX_STRING));
    }

    public static byte[] writeLogin(Login value) throws ProtocolException {
        List<String> levels = value.dimensions();
        if (levels.size() > MAX_LEVELS) throw new ProtocolException("too many dimensions");
        var w = new PacketWriter(128).varInt(LOGIN).i32(value.entityId()).bool(value.hardcore()).varInt(levels.size());
        for (String level : levels) {
            identifier(w, level);
            if (w.size() > TcpFrameCodec.MAX_INFLATED_BYTES) throw new ProtocolException("Play login too large");
        }
        w.varInt(value.maxPlayers()).varInt(value.chunkRadius()).varInt(value.simulationDistance())
                .bool(value.reducedDebug()).bool(value.showDeathScreen()).bool(value.limitedCrafting());
        writeSpawnInfo(w, value.spawn());
        w.bool(value.onlineMode()).bool(value.enforcesSecureChat());
        if (w.size() > TcpFrameCodec.MAX_INFLATED_BYTES) throw new ProtocolException("Play login too large");
        return w.toByteArray();
    }

    public static Login readLogin(byte[] bytes) throws ProtocolException {
        var r = expect(bytes, LOGIN);
        int entityId = r.i32(); boolean hardcore = r.bool();
        int n = r.count(MAX_LEVELS);
        if (n > r.remaining()) throw new ProtocolException("dimension list truncated");
        var dimensions = new ArrayList<String>(Math.min(n, 256));
        for (int i = 0; i < n; i++) dimensions.add(identifier(r));
        int maxPlayers = r.varInt(), radius = r.varInt(), simulation = r.varInt();
        boolean reduced = r.bool(), deathScreen = r.bool(), limited = r.bool();
        var spawn = readSpawnInfo(r);
        var login = new Login(entityId, hardcore, dimensions, maxPlayers, radius, simulation, reduced, deathScreen,
                limited, spawn, r.bool(), r.bool());
        r.finish(); return login;
    }
    /** The shared CommonPlayerSpawnInfo fields, without the encompassing Play packet's ID. */
    static void writeSpawnInfo(PacketWriter w, SpawnInfo spawn) throws ProtocolException {
        w.varInt(spawn.dimensionType()); identifier(w, spawn.dimension());
        w.varInt(spawn.mode().ordinal()).varInt(spawn.previousMode().map(m -> m.ordinal() + 1).orElse(0))
                .bool(spawn.flat()).bool(spawn.lastDeath().isPresent());
        if (spawn.lastDeath().isPresent()) {
            var death = spawn.lastDeath().orElseThrow();
            identifier(w, death.dimension()); w.i64(death.pos().pack());
        }
        w.varInt(spawn.portalCooldown()).varInt(spawn.seaLevel());
    }

    static SpawnInfo readSpawnInfo(PacketReader r) throws ProtocolException {
        int dimensionType = r.varInt(); String dimension = identifier(r);
        GameMode mode = GameMode.byId(r.varInt());
        int previous = r.varInt();
        boolean flat = r.bool();
        Optional<GlobalPos> death = r.bool()
                ? Optional.of(new GlobalPos(identifier(r), BlockPos.unpack(r.i64()))) : Optional.empty();
        return new SpawnInfo(dimensionType, dimension, mode,
                previous == 0 ? Optional.empty() : Optional.of(GameMode.byId(previous - 1)),
                flat, death, r.varInt(), r.varInt());
    }
    public static byte[] writeDifficulty(DifficultyChange value) {
        return new PacketWriter(3).varInt(DIFFICULTY).varInt(value.difficulty().ordinal()).bool(value.locked()).toByteArray();
    }
    public static DifficultyChange readDifficulty(byte[] bytes) throws ProtocolException {
        var r = expect(bytes, DIFFICULTY);
        var value = new DifficultyChange(Difficulty.byId(r.varInt()), r.bool());
        r.finish(); return value;
    }
    public static byte[] writeAbilities(Abilities value) {
        int flags = (value.invulnerable() ? 1 : 0) | (value.flying() ? 2 : 0) |
                (value.mayFly() ? 4 : 0) | (value.instantBuild() ? 8 : 0);
        return new PacketWriter(10).varInt(ABILITIES).u8(flags).f32(value.flyingSpeed()).f32(value.walkingSpeed()).toByteArray();
    }
    public static Abilities readAbilities(byte[] bytes) throws ProtocolException {
        var r = expect(bytes, ABILITIES); int flags = r.u8();
        var value = new Abilities((flags & 1) != 0, (flags & 2) != 0, (flags & 4) != 0, (flags & 8) != 0,
                r.f32(), r.f32());
        r.finish(); return value;
    }
    public static byte[] writeHeldSlot(int slot) {
        return new PacketWriter(6).varInt(HELD_SLOT).varInt(slot).toByteArray();
    }
    public static int readHeldSlot(byte[] bytes) throws ProtocolException {
        var r = expect(bytes, HELD_SLOT); int value = r.varInt(); r.finish(); return value;
    }
}
