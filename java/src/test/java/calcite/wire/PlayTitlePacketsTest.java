package calcite.wire;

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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import static calcite.wire.PlayTitlePackets.*;

public final class PlayTitlePacketsTest {
    private static final int TITLE = 117, SUBTITLE = 115, ACTION = 90, CLEAR = 15, TIMES = 118;

    static List<Packet> fixture() {
        var primary = new Title(namedTitle());
        var sub = new Subtitle(text("Nørth 🧭"));
        var list = new ArrayList<Packet>();
        list.addAll(presentation(new Times(10,70,20), Optional.of(sub), Optional.of(primary)));
        list.addAll(presentation(new Times(1,3,7), Optional.empty(), Optional.of(primary)));
        list.addAll(presentation(new Times(0,0,0), Optional.of(new Subtitle(text(""))), Optional.empty()));
        list.addAll(presentation(new Times(0,Integer.MAX_VALUE,0), Optional.empty(), Optional.empty()));
        list.add(new Clear(false));
        list.add(new Clear(true));
        list.add(new ActionBar(translated()));
        list.add(new Times(-1,Integer.MIN_VALUE,Integer.MAX_VALUE));
        return List.copyOf(list);
    }
    private static NbtCodec.Tag text(String value) { return new NbtCodec.StringTag(value); }
    private static NbtCodec.Tag namedTitle() {
        var fields = new LinkedHashMap<String,NbtCodec.Tag>();
        fields.put("color",text("gold"));
        fields.put("text",text("Trial complete"));
        fields.put("bold",new NbtCodec.ByteTag((byte)1));
        return new NbtCodec.CompoundTag(fields);
    }
    private static NbtCodec.Tag translated() {
        var fields = new LinkedHashMap<String,NbtCodec.Tag>();
        fields.put("with",new NbtCodec.ListTag(8,List.of(text("2/3"))));
        fields.put("translate",text("fixture.toast"));
        return new NbtCodec.CompoundTag(fields);
    }
    public static void main(String[] args) throws Exception {
        var typed = fixture();
        if (args.length == 2 && args[0].equals("--emit")) {
            try (var out = new DataOutputStream(Files.newOutputStream(Path.of(args[1])))) {
                for (var p : typed) {
                    var b = p.encode(); out.writeInt(b.length); out.write(b);
                }
            }
            return;
        }
        List<byte[]> nativeBodies;
        try (var reader = new BufferedReader(new InputStreamReader(Objects.requireNonNull(PlayTitlePacketsTest.class
                .getResourceAsStream("/wire/titles-779.hex")), StandardCharsets.US_ASCII))) {
            nativeBodies = reader.lines().map(HexFormat.of()::parseHex).toList();
        }
        check(nativeBodies.size() == 12 && typed.size() == 12, "native title count");
        for (int i = 0; i < typed.size(); i++) {
            var expected = typed.get(i); var data = nativeBodies.get(i);
            exact(data, expected.encode(), "title fixture " + i);
            check(decode(data).equals(expected), "typed title state " + i);
            exact(decode(data).encode(), data, "native title round trip " + i);
            for (int k = 0; k < data.length; k++) {
                var prefix = Arrays.copyOf(data,k);
                denied(() -> decode(prefix));
            }
            denied(() -> decode(Arrays.copyOf(data,data.length + 1)));
        }
        int[] ids = {TIMES,SUBTITLE,TITLE,TIMES,TITLE,TIMES,SUBTITLE,TIMES,CLEAR,CLEAR,ACTION,TIMES};
        for(int i=0; i<ids.length; i++) check((nativeBodies.get(i)[0]&255) == ids[i], "exact pipeline order " + i);
        var arrayText = new Title(new NbtCodec.ListTag(8,List.of(text("one"),text("two"))));
        check(decode(arrayText.encode()).equals(arrayText), "raw component list root not altered");
        denied(() -> decode(new byte[]{TITLE,0}));
        denied(() -> decode(new byte[]{SUBTITLE,3,0,0,0,1}));
        denied(() -> decode(new byte[]{0,1}));
        denied(() -> decode(new byte[PlayPacketSupport.MAX_PAYLOAD + 1]));
        try {
            presentation(new Times(-1,0,0),Optional.empty(),Optional.empty());
            throw new AssertionError("negative plugin duration accepted");
        } catch (IllegalArgumentException expected) {}
        try {
            presentation(new Times(Integer.MAX_VALUE,1,0),Optional.empty(),Optional.empty());
            throw new AssertionError("overflowing plugin duration accepted");
        } catch (IllegalArgumentException expected) {}
        System.out.println("Title HUD: 12 exact native bodies; five opcodes, absent vs present empty, styled/translated and signed timing");
    }
    private static void check(boolean ok,String why) { if(!ok)throw new AssertionError(why); }
    private static void exact(byte[] a,byte[] b,String why) {
        check(Arrays.equals(a,b),why+": "+HexFormat.of().formatHex(a)+" != "+HexFormat.of().formatHex(b));
    }
    @FunctionalInterface private interface Checked { void run() throws IOException; }
    private static void denied(Checked f) throws IOException {
        try { f.run(); } catch(ProtocolException rejected) { return; }
        throw new AssertionError("malformed title body accepted");
    }
}
