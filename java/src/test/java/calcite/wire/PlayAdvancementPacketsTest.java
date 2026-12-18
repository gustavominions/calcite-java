package calcite.wire;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import static calcite.wire.PlayAdvancementPackets.*;

public final class PlayAdvancementPacketsTest {
    private static final String ROOT = "test:root", BRANCH = "test:branch", HIDDEN = "test:hidden",
            TECHNICAL = "test:technical", MOON = "test:moon", UNKNOWN = "test:no_such_tab";
    private static final HexFormat HEX = HexFormat.of();
    private static final List<String> REQUESTS = List.of(ROOT, ROOT, UNKNOWN, "", BRANCH, TECHNICAL, MOON, TECHNICAL);

    public static void main(String[] args) throws Exception {
        var expected = expectedUpdates();
        int updates = 0, requests = 0, replies = 0;
        var selected = new SelectedTab(Optional.empty());
        Optional<SelectedTab> pending = Optional.empty();
        byte[] initial = null;
        try (var bytes = PlayAdvancementPacketsTest.class.getResourceAsStream("/calcite/wire/advancement-wire-779.txt");
             var lines = new BufferedReader(new InputStreamReader(bytes, StandardCharsets.UTF_8))) {
            for (String line; (line = lines.readLine()) != null;) {
                var cells = line.split(" ");
                byte[] nativeBody = HEX.parseHex(cells[2]);
                switch (cells[0]) {
                    case "a" -> {
                        var update = expected.get(cells[1]);
                        check(update != null && readUpdate(nativeBody).equals(update), "native update fields " + cells[1]);
                        check(Arrays.equals(nativeBody, writeUpdate(update)), "native exact update body " + cells[1]);
                        if (cells[1].equals("initial")) initial = nativeBody;
                        updates++;
                    }
                    case "s" -> {
                        check(pending.isEmpty(), "no extra Tab response");
                        String request = REQUESTS.get(requests++);
                        var seen = new Seen(request.isEmpty() ? Optional.empty() : Optional.of(request));
                        check(readSeen(nativeBody).equals(seen), "native request fields");
                        check(Arrays.equals(nativeBody, writeSeen(seen)), "native exact seen body " + cells[1]);
                        pending = nextTab(selected, seen, id -> switch (id) {
                            case ROOT, MOON -> Optional.of(TabKind.DISPLAYED_ROOT);
                            case BRANCH, TECHNICAL -> Optional.of(TabKind.OTHER_KNOWN);
                            default -> Optional.empty();
                        });
                    }
                    case "t" -> {
                        selected = pending.orElseThrow();
                        check(readSelectedTab(nativeBody).equals(selected), "native selection result " + cells[1]);
                        check(Arrays.equals(nativeBody, writeSelectedTab(selected)), "native exact tab body " + cells[1]);
                        pending = Optional.empty();
                        replies++;
                    }
                    default -> throw new AssertionError("Unknown native fixture row");
                }
            }
        }
        check(updates == 6 && requests == 8 && replies == 4 && pending.isEmpty(), "complete native capture");
        check(initial != null, "complete reset fixture");
        negative(initial);
        System.out.println("Advancement wire: 18 exact original bodies, reset/progress/removal, tab state and packet bounds.");
    }

    private static Map<String, Update> expectedUpdates() {
        var root = new Added(ROOT, Optional.empty(),
                Optional.of(display("Root", "Start here", 1, 2, Frame.TASK,
                        "minecraft:gui/advancements/backgrounds/stone", false, false)),
                List.of(List.of("root")), false, 0f, 0f);
        var branch = new Added(BRANCH, Optional.of(ROOT),
                Optional.of(display("Challenge", "Choose α or β", 1035, 1, Frame.CHALLENGE, null, true, false)),
                List.of(List.of("alpha", "beta"), List.of("gamma")), true, 1f, 0f);
        var hidden = new Added(HIDDEN, Optional.of(BRANCH),
                Optional.of(display("Hidden", "Optional goal", 1169, 1, Frame.GOAL, null, true, true)),
                List.of(List.of("listen")), false, 2f, 0f);
        var technical = new Added(TECHNICAL, Optional.empty(), Optional.empty(),
                List.of(List.of("meta")), false, 0f, 0f);
        long time = 1_700_000_000_000L;
        var rootProg = progress(ROOT, absent("root"));
        var initial = progress(BRANCH, done("alpha", -1234), done("gamma", time), absent("beta"));
        var later = progress(BRANCH, done("alpha", -1234), done("gamma", time), done("beta", time + 500));
        var restored = progress(BRANCH, done("alpha", -1234), done("gamma", 0), done("beta", time + 500));
        return Map.of(
                "initial", new Update(true, List.of(branch, root), List.of(), List.of(initial, rootProg), true),
                "progress", new Update(false, List.of(), List.of(), List.of(later), false),
                "remove", new Update(false, List.of(), List.of(BRANCH, ROOT), List.of(), true),
                "restore_hidden", new Update(false, List.of(branch, root, hidden), List.of(),
                        List.of(restored, rootProg, progress(HIDDEN, done("listen", 1))), false),
                "unshown_reset", new Update(true, List.of(technical), List.of(), List.of(), false),
                "empty_reset", new Update(true, List.of(), List.of(), List.of(), false));
    }

    private static void negative(byte[] full) throws Exception {
        for (int i = 0; i < full.length; i++) {
            byte[] prefix = Arrays.copyOf(full, i);
            reject(() -> readUpdate(prefix), "truncated at " + i);
        }
        reject(() -> readUpdate(Arrays.copyOf(full, full.length + 1)), "trailing byte");
        byte[] withPatch = full.clone();
        String body = HEX.formatHex(withPatch);
        int at = body.indexOf("8b080100000100000002") / 2;
        check(at > 0, "found icon template fixture");
        withPatch[at + 3] = 1;
        reject(() -> readUpdate(withPatch), "unsupported nonempty icon patch");
        byte[] withExtraFlags = full.clone();
        withExtraFlags[at + 9] |= 8;
        reject(() -> readUpdate(withExtraFlags), "unsupported display flag");
        reject(() -> readSeen(HEX.parseHex("3302")), "unknown seen action");
        reject(() -> readSeen(HEX.parseHex("330101")), "trailing bytes after screen close");
        reject(() -> readSeen(HEX.parseHex("33000141")), "invalid identifier");
        check(readSeen(HEX.parseHex("3300053a726f6f74")).openedTab().orElseThrow().equals("minecraft:root"),
                "accepted namespace alias resolves canonically");
        reject(() -> readSelectedTab(HEX.parseHex("580001")), "trailing tab packet data");
        reject(() -> writeUpdate(new Update(false, List.of(), List.of("root", "minecraft:root"), List.of(), false)),
                "duplicate canonical removal");
        reject(() -> writeUpdate(new Update(false, List.of(), List.of(), List.of(progress(ROOT, absent("k"), done("k", 1))), false)),
                "duplicate criterion");
        var group = java.util.Collections.nCopies(2048, "");
        var many = java.util.Collections.nCopies(65, group);
        var large = new Added(ROOT, Optional.empty(), Optional.empty(), many, false, 0f, 0f);
        reject(() -> writeUpdate(new Update(false, List.of(large), List.of(), List.of(), false)), "aggregate nested write limit");
        var raw = new PacketWriter().varInt(134).bool(false).varInt(1).string(ROOT, 32767)
                .bool(false).bool(false).varInt(many.size());
        for (var entries : many) {
            raw.varInt(entries.size());
            for (String name : entries) raw.string(name, 32767);
        }
        raw.bool(false).f32(0).f32(0).varInt(0).varInt(0).bool(false);
        reject(() -> readUpdate(raw.toByteArray()), "aggregate nested read limit");
    }

    private static Display display(String title, String description, int item, int count,
                                   Frame frame, String background, boolean toast, boolean hidden) {
        return new Display(new NbtCodec.StringTag(title), new NbtCodec.StringTag(description),
                new Icon(item, count), frame, Optional.ofNullable(background), toast, hidden);
    }

    private static Criterion done(String name, long instant) { return new Criterion(name, OptionalLong.of(instant)); }
    private static Criterion absent(String name) { return new Criterion(name, OptionalLong.empty()); }
    private static Progress progress(String id, Criterion... criteria) { return new Progress(id, List.of(criteria)); }

    @FunctionalInterface private interface Checked { void run() throws Exception; }
    private static void reject(Checked action, String label) throws Exception {
        try { action.run(); } catch (ProtocolException expected) { return; }
        throw new AssertionError("Accepted " + label);
    }
    private static void check(boolean condition, String message) { if (!condition) throw new AssertionError(message); }
}
