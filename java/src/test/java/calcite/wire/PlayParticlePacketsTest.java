package calcite.wire;

import calcite.world.BlockPos;
import java.io.BufferedReader;
import java.io.DataOutputStream;
import java.io.InputStreamReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import static calcite.wire.PlayParticlePackets.*;
import static calcite.wire.PlayParticlePackets.Type.*;

public final class PlayParticlePacketsTest {
    private static final int LEVEL = 49;

    static List<Update> fixture() {
        var list = new ArrayList<Update>();
        list.add(update(FLAME, Simple.INSTANCE, Randomization.DEFAULT, false, false, 0));
        list.add(update(SMOKE, Simple.INSTANCE, Randomization.ALTERNATIVE, true, false, 17));
        list.add(update(FIREFLY, Simple.INSTANCE, Randomization.ALTERNATIVE_WITH_SPEED, true, true, 250));
        for (var block : List.of(BLOCK, BLOCK_MARKER, FALLING_DUST, DUST_PILLAR, BLOCK_CRUMBLE))
            list.add(update(block, new Block(1), 1));
        list.add(update(GEYSER, new IntegerOption(4), 2));
        list.add(update(GEYSER_PLUME, new IntegerOption(2), 2));
        list.add(update(GEYSER_BASE, new GeyserImpulse(5,.5f), 2));
        list.add(update(GEYSER_POOF, new GeyserImpulse(2,.125f), 2));
        list.add(update(DRAGON_BREATH, new Decimal(.75f), 3));
        list.add(update(DUST,new Dust(0x00123456, 1.25f), Randomization.DEFAULT, true, false, 3));
        list.add(update(DUST_COLOR_TRANSITION, new DustTransition(0x000000ff, 0x00aabbcc, 2.5f), 4));
        list.add(update(EFFECT, new Spell(-1, 1), 4));
        list.add(update(INSTANT_EFFECT, new Spell(0x80224466, .75f), 5));
        for (var colored : List.of(ENTITY_EFFECT, TINTED_LEAVES, FLASH))
            list.add(update(colored, new Color(0xaa2266ff), 6));
        list.add(update(VIBRATION, new BlockVibration(new BlockPos(-8,-4,19),101), 7));
        list.add(update(TRAIL, new Trail(10.125, 73.75, -11.5, 0x00998877, 47), 8));
        list.add(update(SHRIEK, new Shriek(130), 9));
        list.add(update(SCULK_CHARGE, new Decimal(-.25f), 10));
        list.add(update(CURRENT_DOWN, new Decimal(.5f), 10));
        list.add(update(BUBBLE_COLUMN_UP, new Decimal(.25f), 10));
        list.add(update(VIBRATION, new EntityVibration(300,-.375f,145), 1));
        return List.copyOf(list);
    }

    public static void main(String[] args) throws Exception {
        var typed = fixture();
        if (args.length == 2 && args[0].equals("--emit")) {
            try (var out = new DataOutputStream(Files.newOutputStream(Path.of(args[1])))) {
                for (var w : typed) emit(out, w);
                for (var t : Type.values()) if (t.layout() == Layout.SIMPLE) emit(out, update(t, Simple.INSTANCE, 0));
            }
            return;
        }
        List<byte[]> nativeBodies;
        try (var reader = new BufferedReader(new InputStreamReader(Objects.requireNonNull(PlayParticlePacketsTest.class
                .getResourceAsStream("/wire/particles-779.hex")), StandardCharsets.US_ASCII))) {
            nativeBodies = reader.lines().map(HexFormat.of()::parseHex).toList();
        }
        check(nativeBodies.size() == 27 && typed.size() == 27, "native particle body count");
        var types = java.util.EnumSet.noneOf(Type.class);
        for (int i = 0; i < typed.size(); i++) {
            var expected = typed.get(i); var data = nativeBodies.get(i);
            types.add(expected.particle().type());
            exact(data, expected.encode(), "native particle " + i);
            check(decode(data).equals(expected), "particle fields " + i);
            exact(decode(data).encode(), data, "native particle round trip " + i);
            for (int k = 0; k < data.length; k++) {
                var partial = Arrays.copyOf(data, k);
                denied(() -> decode(partial));
            }
            denied(() -> decode(Arrays.copyOf(data, data.length + 1)));
        }
        int simple = 0;
        for (var t : Type.values()) {
            check(Type.byKey(t.key()).orElseThrow() == t, "canonical particle id lookup");
            if (t.layout() == Layout.SIMPLE) {
                simple++;
                var expected = update(t, Simple.INSTANCE, 0);
                check(decode(expected.encode()).equals(expected), "simple type " + t);
            } else if (t != ITEM) check(types.contains(t), "typed option has a native witness " + t);
        }
        denied(() -> decode(new PacketWriter().varInt(LEVEL).varInt(-1).toByteArray()));
        denied(() -> decode(new PacketWriter().varInt(LEVEL).varInt(Type.values().length).toByteArray()));
        denied(() -> decode(new PacketWriter().varInt(LEVEL).varInt(ITEM.ordinal()).toByteArray()));
        denied(() -> decode(new PacketWriter().varInt(LEVEL).varInt(BLOCK.ordinal()).varInt(-1).toByteArray()));
        denied(() -> decode(new PacketWriter().varInt(LEVEL).varInt(VIBRATION.ordinal()).varInt(1).toByteArray()));
        denied(() -> decode(new PacketWriter().varInt(LEVEL).varInt(VIBRATION.ordinal()).varInt(2).toByteArray()));
        var invalidMode = nativeBodies.getFirst().clone();
        invalidMode[invalidMode.length - 1] = 3;
        denied(() -> decode(invalidMode));
        try { new Particle(BLOCK, Simple.INSTANCE); throw new AssertionError("typed wrong option accepted"); }
        catch (IllegalArgumentException refused) { }
        var raw = update(SCULK_CHARGE, new Decimal(Float.intBitsToFloat(0x7fc12345)), 0);
        var preserved = (Decimal)decode(raw.encode()).particle().options();
        check(Float.floatToRawIntBits(preserved.value()) == 0x7fc12345, "raw option float bits");
        var entityRaw=update(VIBRATION,new EntityVibration(128,Float.intBitsToFloat(0x80000000),0),1);
        var entity=(EntityVibration)decode(entityRaw.encode()).particle().options();
        check(entity.entityId()==128&&entity.arrivalTicks()==0&&Float.floatToRawIntBits(entity.yOffset())==0x80000000,
                "raw entity offset and VarInt position-source fields");
        System.out.println("Particles: 27 exact original bodies, " + simple + " no-option types, all stock IDs, 3 randomization modes");
    }
    private static Update update(Type t, Options o, int count) { return update(t, o, Randomization.DEFAULT, false, false, count); }
    private static Update update(Type t, Options o, Randomization r, boolean overrideLimiter, boolean always, int count) {
        return new Update(new Particle(t, o), overrideLimiter, always, -1.25,64.5,3.125,
                .25f,.5f,-.75f,.125f,.375f,-.625f,count,r);
    }
    private static void emit(DataOutputStream out, Update p) throws IOException {
        byte[] b = p.encode(); out.writeInt(b.length); out.write(b);
    }
    private static void check(boolean ok, String why) { if (!ok) throw new AssertionError(why); }
    private static void exact(byte[] a, byte[] b, String why) {
        check(Arrays.equals(a,b), why + ": " + HexFormat.of().formatHex(a) + " != " + HexFormat.of().formatHex(b));
    }
    @FunctionalInterface private interface Checked { void run() throws IOException; }
    private static void denied(Checked f) throws IOException {
        try { f.run(); } catch (ProtocolException rejected) { return; }
        throw new AssertionError("invalid particle body accepted");
    }
}
