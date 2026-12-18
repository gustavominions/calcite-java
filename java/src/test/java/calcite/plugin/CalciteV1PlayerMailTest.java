package calcite.plugin;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;

import calcite.plugin.CalciteV1PlayerMail.Delivery;
import calcite.plugin.CalciteV1PlayerMail.Message;
import calcite.plugin.CalciteV1PlayerMail.Queued;
import calcite.plugin.CalciteV1PlayerMail.Retained;
import static calcite.plugin.CalciteV1PlayerMail.*;

public final class CalciteV1PlayerMailTest {
    private static final UUID A = new UUID(0, 1), B = new UUID(0, 2);
    private static final byte[] EMPTY = new byte[0];
    private static final HexFormat HEX = HexFormat.of();
    private static final Retained FRESH = new Retained(List.of(), 0);

    public static void main(String[] args) {
        orderAndMovement();
        capacity();
        boundary();
    }

    private static void orderAndMovement() {
        var first = settle(FRESH, List.of(
                sample(2, 10, A, KEEP_OFFLINE), sample(1, 11, B, 0),
                sample(null, 12, null, 0), sample(-1, -1, null, 0),
                sample(Integer.MIN_VALUE, 14, null, 0), sample(2, 15, null, 0),
                sample(1, 16, null, 0), sample(null, 17, A, KEEP_OFFLINE),
                sample(1, 18, A, LOAD_CHUNK), sample(1, 19, null, 0)), Map.of());
        listed("first", first.deliveries(),
                "12:g>g:ff0c,16:1>g:ff10,19:1>g:ff13,15:2>g:ff0f,14:2147483648>g:ff0e,4294967295:4294967295>g:ffff");
        waiting("first", first.retained(), "17:g,10:2", 2);

        var online = settle(first.retained(), List.of(sample(null, 20, null, 0),
                sample(1, 21, A, 0), sample(0, 22, A, 0)), Map.of(A, 7));
        listed("online", online.deliveries(), "17:g>7:ff11,10:2>7:ff0a,20:g>g:ff14,22:0>7:ff16,21:1>7:ff15");
        waiting("online", online.retained(), "-", 2);
        var disconnected = requeueAfterDisconnect(online.retained(), online.deliveries().get(1));
        disconnected = requeueAfterDisconnect(disconnected, online.deliveries().get(4));
        waiting("disconnected", disconnected, "10:2", 3);

        var moved = settle(disconnected, List.of(sample(null, 30, null, 0)), Map.of(A, 99));
        listed("moved", moved.deliveries(), "10:2>99:ff0a,30:g>g:ff1e");
        waiting("moved", moved.retained(), "-", 3);
    }

    private static void capacity() {
        var inputs = new ArrayList<Queued>();
        for (int ch = 0; ch < 1025; ch++) inputs.add(message(null, ch, A, KEEP_OFFLINE, EMPTY));
        var cap = settle(FRESH, inputs, Map.of()).retained();
        equal(1024, cap.entries().size());
        equal(1L, cap.droppedBits());
        equal(0, cap.entries().getFirst().message().channelBits());
        equal(1023, cap.entries().getLast().message().channelBits());
        var retry = settle(cap, List.of(message(null, 2000, A, KEEP_OFFLINE, EMPTY)), Map.of()).retained();
        equal(1024, retry.entries().size());
        equal(1023, retry.entries().getLast().message().channelBits());
        equal(2L, retry.droppedBits());
        System.out.printf("count oldest=0 newest=1023 retained=%d dropped=%d%n", retry.entries().size(), retry.droppedBits());

        byte[] large = new byte[1_048_576];
        inputs.clear();
        for (int ch = 0; ch < 8; ch++) inputs.add(message(null, ch, A, KEEP_OFFLINE, large));
        inputs.add(message(null, 8, A, KEEP_OFFLINE, new byte[]{1}));
        inputs.add(message(null, 9, A, KEEP_OFFLINE, EMPTY));
        var bytes = settle(FRESH, inputs, Map.of()).retained();
        equal(9, bytes.entries().size());
        equal(9, bytes.entries().getLast().message().channelBits());
        equal(1L, bytes.droppedBits());
        int storage = bytes.entries().stream().mapToInt(m -> m.message().payload().length).sum();
        equal(8_388_608, storage);
        System.out.printf("bytes=%d zero-byte-last=9 retained=%d dropped=%d%n", storage, bytes.entries().size(), bytes.droppedBits());

        var wrapped = settle(new Retained(List.of(), -1), List.of(message(null, 0, A, 0, EMPTY)), Map.of());
        waiting("wrap", wrapped.retained(), "-", 0);
    }

    private static void boundary() {
        byte[] payload = {9};
        var staged = message(null, 1, A, KEEP_OFFLINE, payload);
        payload[0] = 10;
        staged.message().payload()[0] = 11;
        var result = settle(FRESH, List.of(staged), Map.of(A, -1));
        equal(true, Arrays.equals(new byte[]{9}, result.deliveries().getFirst().entry().message().payload()));
        equal(OptionalInt.of(-1), result.deliveries().getFirst().recipientRegionBits());
        refuses(() -> message(null, 1, A, 4, EMPTY));
        refuses(() -> message(null, 1, A, 0, new byte[MAX_PAYLOAD_BYTES + 1]));
        refuses(() -> new Retained(List.of(message(null, 0, A, 0, EMPTY)), 0));
        refuses(() -> new Retained(List.of(message(null, 0, null, KEEP_OFFLINE, EMPTY)), 0));
        refuses(() -> requeueAfterDisconnect(FRESH, new Delivery(OptionalInt.empty(), sample(null, 0, null, 0))));
    }

    private static void refuses(Runnable check) {
        try {
            check.run();
            throw new AssertionError("invalid mail description accepted");
        } catch (IllegalArgumentException expected) { /* rejected before any routing */ }
    }

    private static Queued sample(Integer region, int channel, UUID player, int flags) {
        return message(region, channel, player, flags, new byte[]{(byte) 0xff, (byte) channel});
    }

    private static Queued message(Integer region, int channel, UUID player, int flags, byte[] payload) {
        return new Queued(region == null ? OptionalInt.empty() : OptionalInt.of(region),
                new Message("to", "from", Optional.ofNullable(player), channel, payload, flags));
    }

    private static void listed(String label, List<Delivery> list, String want) {
        var seen = new ArrayList<String>();
        for (var d : list) {
            var q = d.entry();
            var m = q.message();
            equal("to", m.recipientPlugin());
            equal("from", m.senderPlugin());
            seen.add(Integer.toUnsignedString(m.channelBits()) + ":" + source(q.senderRegionBits())
                    + ">" + source(d.recipientRegionBits()) + ":" + HEX.formatHex(m.payload()));
        }
        String text = String.join(",", seen);
        equal(want, text);
        System.out.printf("%s deliveries=%s%n", label, text);
    }

    private static void waiting(String label, Retained hold, String want, long dropped) {
        var seen = new ArrayList<String>();
        for (var q : hold.entries()) {
            seen.add(Integer.toUnsignedString(q.message().channelBits()) + ":" + source(q.senderRegionBits()));
        }
        String text = seen.isEmpty() ? "-" : String.join(",", seen);
        equal(want, text);
        equal(dropped, hold.droppedBits());
        System.out.printf("%s retained=%s dropped=%s%n", label, text, Long.toUnsignedString(hold.droppedBits()));
    }

    private static String source(OptionalInt region) {
        return region.isEmpty() ? "g" : Integer.toUnsignedString(region.getAsInt());
    }

    private static void equal(Object wanted, Object actual) {
        if (!wanted.equals(actual)) throw new AssertionError("expected " + wanted + ", got " + actual);
    }
}
