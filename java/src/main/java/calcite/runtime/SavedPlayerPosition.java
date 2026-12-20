package calcite.runtime;

import calcite.game.AuthoritativeMovement;
import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import java.util.*;

/** SavedPosition.MAP_CODEC behavior used by upstream's configuration-time PrepareSpawnTask. */
public record SavedPlayerPosition(Optional<String> dimension, Optional<Position> position,
                                  Optional<Rotation> rotation, Optional<String> diagnostic) {
    public record Position(double x, double y, double z) {}
    public record Rotation(float yaw, float pitch) {
        /** Entity.snapTo's finite-yaw / finite-pitch and pitch remainder/clamping. */
        public Rotation snapped() {
            return new Rotation(Float.isFinite(yaw) ? yaw : 0f,
                    Float.isFinite(pitch) ? Math.clamp(pitch % 360f, -90f, 90f) : 0f);
        }
    }

    public static SavedPlayerPosition read(CompoundTag data) {
        if (data == null) return new SavedPlayerPosition(Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty());
        var children = data.children();
        var errors = new ArrayList<String>();
        double[] angles = numbers(children.get("Rotation"), 2, errors);
        double[] xyz = numbers(children.get("Pos"), 3, errors);
        String dimension = null;
        var key = children.get("Dimension");
        if (key instanceof StringTag s) {
            try { dimension = dimensionId(s.value()); }
            catch (IllegalArgumentException ex) { errors.add(ex.getMessage()); }
        } else if (key != null) errors.add("Not a string");

        return new SavedPlayerPosition(Optional.ofNullable(dimension),
                xyz == null ? Optional.empty() : Optional.of(new Position(xyz[0], xyz[1], xyz[2])),
                angles == null ? Optional.empty() : Optional.of(new Rotation((float)angles[0], (float)angles[1])),
                errors.isEmpty() ? Optional.empty() : Optional.of(String.join("; ", errors)));
    }
    /** Stock Entity.load state, before the initial absolute Play teleport. */
    static AuthoritativeMovement stockJoinMotion(AuthoritativeMovement.World world, Vec3 pos,
                                               AuthoritativeMovement.Angles facing, CompoundTag saved) {
        return stockJoinMotion(world,pos,facing,saved,calcite.wire.PlayJoinPackets.GameMode.SURVIVAL,
                calcite.wire.PlayJoinPackets.Abilities.of(calcite.wire.PlayJoinPackets.GameMode.SURVIVAL));
    }

    static AuthoritativeMovement stockJoinMotion(AuthoritativeMovement.World world, Vec3 pos,
            AuthoritativeMovement.Angles facing, CompoundTag saved,calcite.wire.PlayJoinPackets.GameMode mode,
            calcite.wire.PlayJoinPackets.Abilities abilities) {
        var fields = saved == null ? Map.<String,Tag>of() : saved.children();
        Vec3 velocity = new Vec3(0,0,0);
        if (fields.get("Motion") instanceof ListTag list && list.elements().size() == 3) {
            var axes = list.elements();
            velocity = new Vec3(motionAxis(axes.get(0)), motionAxis(axes.get(1)), motionAxis(axes.get(2)));
        }
        Tag ground = fields.get("OnGround");
        Number n = number(ground);
        boolean grounded = n != null && (ground instanceof FloatTag || ground instanceof DoubleTag
                ? (byte)Math.clamp(Math.floor(n.doubleValue()), -128, 127) : n.byteValue()) != 0;
        var physics = new AuthoritativeMovement.Physics(pos, velocity, grounded, false, false, false, null, false);
        var body=AuthoritativeMovement.Body.PLAYER;
        if(mode==calcite.wire.PlayJoinPackets.GameMode.SPECTATOR)
            body=new AuthoritativeMovement.Body(body.pose(),body.scale(),body.stepHeight(),true,false,false,false,0,body.gravity(),true);
        var profile=new AuthoritativeMovement.Profile(PlayerModes.toMovement(mode),
                new AuthoritativeMovement.Abilities(abilities.flying(),abilities.mayFly(),abilities.flyingSpeed()),
                AuthoritativeMovement.Posture.ON_FOOT,body);
        return new AuthoritativeMovement(world, physics, facing, profile);
    }

    private static double motionAxis(Tag tag) {
        // A heterogeneous list arrives as individually wrapped compounds.
        if (tag instanceof CompoundTag wrap && wrap.children().size() == 1 && wrap.children().containsKey(""))
            tag = wrap.children().get("");
        Number n = number(tag);
        double v = n == null ? 0.0 : n.doubleValue();
        return !Double.isFinite(v) || v == 0.0 || Math.abs(v) > 10 ? 0.0 : v;
    }

    public Optional<String> logged() {
        return diagnostic.map(problem -> "[net.minecraft.server.network.config.PrepareSpawnTask] Serialization errors:\n: [Warning] Failed to decode from map: " + problem);
    }
    static String dimensionId(String text) {
        int i = text.indexOf(':');
        String namespace = i <= 0 ? "minecraft" : text.substring(0, i);
        String path = i < 0 ? text : text.substring(i + 1);
        String id = namespace + ":" + path;
        if (!namespace.matches("[a-z0-9_.-]+") || namespace.equals(".."))
            throw new IllegalArgumentException("Not a valid resource location: " + text
                    + " Non [a-z0-9_.-] character in namespace of identifier: " + escapeJava(id));
        if (!path.matches("[a-z0-9/._-]*"))
            throw new IllegalArgumentException("Not a valid resource location: " + text
                    + " Non [a-z0-9/._-] character in path of location: " + escapeJava(id));
        return id;
    }
    private static String escapeJava(String text) {
        var out = new StringBuilder();
        for (char c : text.toCharArray()) {
            switch (c) {
                case '\r' -> out.append("\\r");
                case '\n' -> out.append("\\n");
                case '\t' -> out.append("\\t");
                case '\b' -> out.append("\\b");
                case '\f' -> out.append("\\f");
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                default -> { if (c < 32 || c > 127) out.append(String.format(Locale.ROOT, "\\u%04X", (int)c)); else out.append(c); }
            }
        }
        return out.toString();
    }
    static Number number(Tag tag) {
        return switch (tag) {
            case ByteTag t -> t.value();
            case ShortTag t -> t.value();
            case IntTag t -> t.value();
            case LongTag t -> t.value();
            case FloatTag t -> t.value();
            case DoubleTag t -> t.value();
            case null, default -> null;
        };
    }
    private static double[] numbers(Tag tag, int wanted, List<String> errors) {
        if (tag == null) return null;
        var first = new double[wanted]; int n = 0;
        switch (tag) {
            case ListTag t -> {
                for (Tag v : t.elements()) {
                    Number x = number(v);
                    if (x == null) errors.add("Not a number");
                    else { if (n < wanted) first[n] = x.doubleValue(); n++; }
                }
            }
            case ByteArrayTag t -> { byte[] a = t.value(); n = a.length; for (int i = 0; i < Math.min(wanted,n); i++) first[i] = a[i]; }
            case IntArrayTag t -> { int[] a = t.value(); n = a.length; for (int i = 0; i < Math.min(wanted,n); i++) first[i] = a[i]; }
            case LongArrayTag t -> { long[] a = t.value(); n = a.length; for (int i = 0; i < Math.min(wanted,n); i++) first[i] = a[i]; }
            default -> { errors.add("Not a list: " + snbt(tag)); return null; }
        }
        if (n != wanted) errors.add("Input is not a list of " + wanted + " elements");
        return n >= wanted ? first : null;
    }
    // For diagnostics only, not a general NBT text writer.
    private static String snbt(Tag tag) {
        if (tag instanceof StringTag s) return quote(s.value());
        if (tag instanceof CompoundTag c) {
            var parts = new StringJoiner(",", "{", "}");
            for (var e : new TreeMap<>(c.children()).entrySet())
                parts.add((e.getKey().matches("[a-zA-Z0-9._+-]+") ? e.getKey() : quote(e.getKey())) + ":" + snbt(e.getValue()));
            return parts.toString();
        }
        if (tag instanceof ListTag t) {
            var parts = new StringJoiner(",", "[", "]"); t.elements().forEach(x -> parts.add(snbt(x))); return parts.toString();
        }
        if (tag instanceof ByteArrayTag a) {
            var parts = new StringJoiner(",", "[B;", "]"); for (byte v : a.value()) parts.add(v + "B"); return parts.toString();
        }
        if (tag instanceof IntArrayTag a) {
            var parts = new StringJoiner(",", "[I;", "]"); for (int v : a.value()) parts.add(String.valueOf(v)); return parts.toString();
        }
        if (tag instanceof LongArrayTag a) {
            var parts = new StringJoiner(",", "[L;", "]"); for (long v : a.value()) parts.add(v + "L"); return parts.toString();
        }
        var n = number(tag);
        return n == null ? "END" : n + switch(tag) {
            case ByteTag ignored -> "b"; case ShortTag ignored -> "s"; case LongTag ignored -> "L";
            case FloatTag ignored -> "f"; case DoubleTag ignored -> "d"; default -> "";
        };
    }
    private static String quote(String text) {
        int single = text.indexOf('\''), dbl = text.indexOf('"');
        char quote = dbl >= 0 && (single < 0 || dbl < single) ? '\'' : '"';
        return quote + text.replace("\\", "\\\\").replace("" + quote, "\\" + quote) + quote;
    }
}
