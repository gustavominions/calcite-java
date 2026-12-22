package calcite.plugin;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** Invocation-local bridge for ABI operations supplied by the server's service owners. */
@FunctionalInterface
public interface CalciteV1HostServices {
    Reply invoke(int id, List<Argument> arguments);

    /** A server-owned transaction opened on the callback's owner thread. */
    interface Loan extends CalciteV1HostServices, AutoCloseable {
        void finish(boolean success);
        @Override void close();
    }

    @FunctionalInterface
    interface Factory {
        Loan begin(String plugin, CalciteV1.Invocation invocation, CalciteV1WorldView worlds,
                   CalciteV1PlayerView players, CalciteV1AdmissionView admission);
        default Loan begin(String plugin, CalciteV1.Invocation invocation, CalciteV1WorldView worlds,
                           CalciteV1PlayerView players, CalciteV1AdmissionView admission, boolean worldAuthority) {
            return begin(plugin, invocation, worlds, players, admission);
        }
    }

    /** Scalars retain their wire bits. Strings, byte sequences and layouts carry a detached copy. */
    record Argument(String type, long bits, byte[] bytes) {
        public Argument { Objects.requireNonNull(type); bytes = bytes.clone(); }
        @Override public byte[] bytes() { return bytes.clone(); }
        public String text() { return new String(bytes, StandardCharsets.UTF_8); }
        public float f32() { return Float.intBitsToFloat((int) bits); }
        public double f64() { return Double.longBitsToDouble(bits); }
        public ByteBuffer layout() { return ByteBuffer.wrap(bytes).asReadOnlyBuffer().order(ByteOrder.LITTLE_ENDIAN); }
    }

    /** A negative status is returned directly. For scalar bool/count returns status is the value. */
    record Reply(int status, byte[] bytes) {
        public Reply { bytes = bytes.clone(); }
        @Override public byte[] bytes() { return bytes.clone(); }
        public static Reply status(int status) { return new Reply(status, new byte[0]); }
        public static Reply value(byte[] bytes) { return new Reply(0, bytes); }
        public static Reply word(long word, int size) {
            var out = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN);
            if (size == 4) out.putInt((int) word);
            else if (size == 8) out.putLong(word);
            else throw new IllegalArgumentException("scalar width");
            return value(out.array());
        }
    }

    /** Lowered calls are checked here before a service sees them. Guest memory is never lent. */
    final class Wire {
        private Wire() {}
        private static final byte[] EMPTY = new byte[0];

        static int arity(int id) {
            return CalciteV1WasmImportContract.byId(id).map(e -> e.signature().parameters().length() - 1).orElse(-1);
        }

        static int dispatch(CalciteV1Core core, CalciteV1HostServices services, int id, byte[] memory, long[] flat) {
            if (services == null) return CalciteV1.UNSUPPORTED;
            var f = CalciteV1SyncedCatalog.FUNCTIONS.get(id);
            var args = new ArrayList<Argument>();
            int at = 0;
            for (var p : f.parameters()) {
                String type = p.type();
                if (at >= flat.length) return -1;
                long bits = flat[at++];
                byte[] data = EMPTY;
                if (type.equals("str") || type.equals("bytes") || type.startsWith("layout:")) {
                    if (at >= flat.length) return -1;
                    long len = flat[at++];
                    if (type.startsWith("layout:") && len != layoutSize(type.substring(7))) return -14;
                    if (!fits(memory, bits, len)) return -1;
                    data = len == 0 ? EMPTY : java.util.Arrays.copyOfRange(memory, (int) bits, (int) (bits + len));
                    if (type.equals("str")) {
                        try { StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(data)); }
                        catch (CharacterCodingException bad) { return -13; }
                    }
                    bits = 0;
                } else if (type.startsWith("handle:")) {
                    int kind = handleKind(type.substring(7));
                    boolean optional = id == 45 && args.size() == 3;
                    if (!(optional && bits == 0) && !new CalciteV1.Handle(bits).isKind(kind)) return -2;
                } else if (type.startsWith("enum:") && !validEnum(type.substring(5), Integer.toUnsignedLong((int) bits))) {
                    return -1;
                } else if (type.equals("provider") && Integer.toUnsignedLong((int) bits) >= 15) {
                    return -1;
                } else if (type.equals("bool") && bits != 0 && bits != 1) return -1;
                else if (type.equals("u32") || type.equals("i32") || type.equals("f32")
                        || type.startsWith("enum:") || type.equals("event") || type.equals("provider"))
                    bits = Integer.toUnsignedLong((int) bits);
                args.add(new Argument(type, bits, data));
            }
            String result = f.resultType();
            boolean direct = result.isEmpty();
            boolean buffer = result.equals("str") || result.equals("bytes") || result.startsWith("layout:")
                    || result.startsWith("layouts:");
            int size = result.startsWith("handle:") || result.equals("i64") || result.equals("u64") || result.equals("f64") ? 8 : 4;
            long ptr = 0, cap = 0;
            if (!direct) {
                if (at >= flat.length) return -1;
                ptr = flat[at++];
                if (buffer) {
                    if (at >= flat.length) return -1;
                    cap = flat[at++];
                } else cap = size;
                if (!fits(memory, ptr, cap)) return -1;
            }
            if (at != flat.length) return -1;
            Reply reply = Objects.requireNonNull(services.invoke(id, List.copyOf(args)));
            if (reply.status() < 0 || direct) return reply.status();
            byte[] value = reply.bytes();
            if (result.startsWith("layout:") && value.length != layoutSize(result.substring(7))) return -19;
            if (result.startsWith("layouts:")) {
                int stride = layoutSize(result.substring(8));
                if (stride <= 0 || value.length % stride != 0) return -19;
            }
            if (!buffer) {
                if (value.length != size) return -19;
                System.arraycopy(value, 0, memory, (int) ptr, size);
                return reply.status();
            }
            return core.give(memory, ptr, cap, value);
        }

        private static boolean fits(byte[] memory, long ptr, long len) {
            return len == 0 || len > 0 && len <= memory.length && ptr >= 0 && ptr <= memory.length - len;
        }
        private static boolean validEnum(String name, long value) {
            return switch (name) {
                case "LogLevel", "DataOwner", "FileOp", "ProtocolState", "GoalPhase", "TeleportCause" -> value <= 4;
                case "GameMode", "Priority", "TaskOwner", "MessageTarget", "MoveCause" -> value <= 3;
                case "Registry" -> value <= 24;
                case "Heightmap", "PermissionDefault", "Face", "KnockbackKind" -> value <= 5;
                case "BlockUpdate" -> (value & ~1023L) == 0;
                case "Lifetime", "ProviderMode", "Direction", "GoalSelector", "Hand", "VirtualInteractAction" -> value <= 1;
                case "WorldOpenState", "SocketKind", "Adoption", "HitCooldown", "BlockRuleAction" -> value <= 2;
                case "VirtualKind" -> value <= 8;
                case "CallKind" -> value <= 13;
                case "BlockCallback" -> value == 1 || value == 2 || value == 4 || value == 8 || value == 16 || value == 32;
                case "EntityCallback" -> value == 1 || value == 2 || value == 4 || value == 8 || value == 16;
                case "ResourcePackAction" -> value <= 7;
                case "ClickAction" -> value <= 6;
                case "SpawnReason" -> value <= 9;
                case "WorldgenStage" -> value == 0 || value == 1 || value == 2 || value == 3 || value == 5 || value == 6;
                case "PathType" -> value <= 26;
                default -> false;
            };
        }
        private static int layoutSize(String name) {
            return switch (name) {
                case "Uuid" -> 16;
                case "BlockPos" -> 12;
                case "Vec3", "BlockBox" -> 24;
                case "Location", "WorldBorderState", "StageInfo" -> 40;
                case "Abilities" -> 12;
                case "EntitySnapshot" -> 96;
                case "PlayerInfo" -> 88;
                case "ChunkSection" -> 16648;
                case "Merchant" -> 24;
                case "FoodStatus" -> 8;
                default -> -1;
            };
        }
        private static int handleKind(String name) {
            return switch (name) {
                case "player" -> 1; case "entity" -> 2; case "world" -> 3; case "chunk" -> 4;
                case "inventory" -> 5; case "registry_entry" -> 6; case "task" -> 7; case "scratch" -> 8;
                case "connection" -> 9; case "config_task" -> 10; case "virtual_object" -> 11;
                case "async_op" -> 12; case "service" -> 13; case "subscription" -> 14;
                case "provider" -> 15; case "command" -> 16; case "rpc_method" -> 17;
                default -> -1;
            };
        }
    }
}
