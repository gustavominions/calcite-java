package calcite.wire;

import java.io.BufferedReader;
import java.io.DataOutputStream;
import java.io.InputStreamReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import static calcite.wire.PlayCombatPackets.*;

public final class PlayCombatPacketsTest {
    private static final int DAMAGE = 26, HURT = 44, END = 68, ENTER = 69, KILL = 70;
    private static final int PLAYER = 16384;
    private static final OptionalInt ABSENT = OptionalInt.empty();

    static List<Packet> fixture() {
        return List.of(damage(18,ABSENT,ABSENT,null),
                damage(0,optional(0),optional(300),new Position(-10.25,-0.0,72.125)),
                EnterCombat.INSTANCE,
                new HurtAnimation(PLAYER,-0.0f),
                damage(0,ABSENT,optional(300),null),
                new HurtAnimation(PLAYER,Float.intBitsToFloat(0x7fc12345)),
                new EndCombat(318), EnterCombat.INSTANCE,
                new DeathScreen(PLAYER,message()),
                new DeathScreen(PLAYER,new NbtCodec.StringTag("")),
                new EndCombat(2), new HurtAnimation(PLAYER,-179.75f),
                damage(34,optional(Integer.MAX_VALUE-1),optional(0),new Position(.25,-84,-99)));
    }

    public static void main(String[] args) throws Exception {
        var authored = fixture();
        if (args.length == 2 && args[0].equals("--emit")) {
            try (var out = new DataOutputStream(Files.newOutputStream(Path.of(args[1])))) {
                for (var p : authored) {
                    byte[] b = p.encode();out.writeInt(b.length);out.write(b);
                }
            }
            return;
        }
        List<byte[]> nativeBodies;
        try (var reader = new BufferedReader(new InputStreamReader(Objects.requireNonNull(PlayCombatPacketsTest.class
                .getResourceAsStream("/wire/combat-779.hex")), StandardCharsets.US_ASCII))) {
            nativeBodies = reader.lines().map(HexFormat.of()::parseHex).toList();
        }
        check(authored.size() == 13 && nativeBodies.size() == 13,"native combat fixture count");
        for (int i=0;i<authored.size();i++) {
            var expected = authored.get(i); var data = nativeBodies.get(i);
            exact(data,expected.encode(),"combat native body "+i);
            check(decode(data).equals(expected),"combat typed fields "+i);
            exact(decode(data).encode(),data,"original round trip "+i);
            for (int k=0;k<data.length;k++) {
                var prefix=Arrays.copyOf(data,k);
                denied(() -> decode(prefix));
            }
            denied(() -> decode(Arrays.copyOf(data,data.length+1)));
        }
        var positional = (Damage)decode(nativeBodies.get(1));
        check(positional.cause().orElseThrow()==0 && positional.direct().orElseThrow()==300
                && Double.doubleToRawLongBits(positional.sourcePosition().orElseThrow().y()) == Long.MIN_VALUE,
                "ID zero is distinct from absence and position is independent");
        check(Float.floatToRawIntBits(((HurtAnimation)decode(nativeBodies.get(3))).yaw()) == 0x80000000
                && Float.floatToRawIntBits(((HurtAnimation)decode(nativeBodies.get(5))).yaw()) == 0x7fc12345,
                "preserve full yaw binary32 payload");
        var unknown = damage(512,ABSENT,ABSENT,null);
        check(decode(unknown.encode()).equals(unknown),"do not remap a different registry");
        var signed = new EndCombat(-1);
        exact(signed.encode(),new PacketWriter().varInt(END).varInt(-1).toByteArray(),"signed end duration VarInt");
        denied(() -> decode(new PacketWriter().varInt(DAMAGE).varInt(1).varInt(-1).toByteArray()));
        denied(() -> decode(new PacketWriter().varInt(DAMAGE).varInt(1).varInt(0).varInt(-1).toByteArray()));
        denied(() -> decode(new PacketWriter().varInt(DAMAGE).varInt(1).varInt(0).varInt(0).varInt(-1).toByteArray()));
        denied(() -> decode(new PacketWriter().varInt(KILL).varInt(1).u8(0).toByteArray()));
        denied(() -> decode(new byte[]{(byte)(HURT-1)}));
        try {
            damage(18,optional(Integer.MAX_VALUE),ABSENT,null);
            throw new AssertionError("overflowing entity reference accepted");
        } catch (IllegalArgumentException expected) {}
        check((nativeBodies.get(6)[0]&255)==END && (nativeBodies.get(7)[0]&255)==ENTER,"end precedes reenter");
        System.out.println("Combat presentation: 13 exact native bodies, actual tracker entry/expiry/re-entry, separate entity references, raw yaw and translated death screen");
    }
    private static OptionalInt optional(int i) { return OptionalInt.of(i); }
    private static Damage damage(int type,OptionalInt cause,OptionalInt direct,Position source) {
        return new Damage(PLAYER,type,cause,direct,Optional.ofNullable(source));
    }
    private static NbtCodec.Tag message() {
        var fields = new LinkedHashMap<String,NbtCodec.Tag>();
        fields.put("with",new NbtCodec.ListTag(8,List.of(new NbtCodec.StringTag("Nørth 🧭"),new NbtCodec.StringTag("Knight"))));
        fields.put("translate",new NbtCodec.StringTag("death.attack.player"));
        return new NbtCodec.CompoundTag(fields);
    }
    private static void exact(byte[] a,byte[] b,String why) {
        check(Arrays.equals(a,b),why+": "+HexFormat.of().formatHex(a)+" != "+HexFormat.of().formatHex(b));
    }
    private static void check(boolean ok,String why) { if(!ok)throw new AssertionError(why); }
    @FunctionalInterface private interface Checked { void run()throws IOException; }
    private static void denied(Checked f)throws IOException {
        try{f.run();}catch(ProtocolException expected){return;}
        throw new AssertionError("malformed combat body accepted");
    }
}
