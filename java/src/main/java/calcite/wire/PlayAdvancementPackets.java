package calcite.wire;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.function.Function;

import static calcite.wire.PacketRegistry.Direction.CLIENTBOUND;
import static calcite.wire.PacketRegistry.Direction.SERVERBOUND;
import static calcite.wire.PlayPacketSupport.*;

/** Protocol 779 advancement updates and advancement screen requests; no live owner or reward routing. */
public final class PlayAdvancementPackets {
    private static final int UPDATE = id(CLIENTBOUND, "update_advancements");
    private static final int SELECT = id(CLIENTBOUND, "select_advancements_tab");
    private static final int SEEN = id(SERVERBOUND, "seen_advancements");
    private static final int MAX_ADVANCEMENTS = 8192, MAX_CRITERIA = 2048, MAX_TOTAL_ENTRIES = 131_072;
    private PlayAdvancementPackets() {}

    public enum Frame { TASK, CHALLENGE, GOAL }

    /** The registry ID comes from the caller's item view. Nonempty component patches are not supported. */
    public record Icon(int itemId, int count) {
        public Icon {
            if (itemId < 0 || count < 1) throw new IllegalArgumentException("Invalid advancement icon template");
        }
    }

    public record Display(NbtCodec.Tag title, NbtCodec.Tag description, Icon icon, Frame frame,
                          Optional<String> background, boolean showToast, boolean hidden) {
        public Display {
            if (!component(title) || !component(description)) throw new IllegalArgumentException("Invalid advancement text root");
            Objects.requireNonNull(icon);
            Objects.requireNonNull(frame);
            Objects.requireNonNull(background);
        }
    }

    public record Added(String id, Optional<String> parent, Optional<Display> display,
                        List<List<String>> requirements, boolean sendsTelemetry, float x, float y) {
        public Added {
            Objects.requireNonNull(id);
            Objects.requireNonNull(parent);
            Objects.requireNonNull(display);
            requirements = requirements.stream().map(List::copyOf).toList();
        }
    }

    public record Criterion(String name, OptionalLong obtainedMillis) {
        public Criterion { Objects.requireNonNull(name); Objects.requireNonNull(obtainedMillis); }
    }

    public record Progress(String id, List<Criterion> criteria) {
        public Progress { Objects.requireNonNull(id); criteria = List.copyOf(criteria); }
    }

    public record Update(boolean reset, List<Added> added, List<String> removed, List<Progress> progress, boolean show) {
        public Update {
            added = List.copyOf(added);
            removed = List.copyOf(removed);
            progress = List.copyOf(progress);
        }
    }

    /** Present: a tab was opened; absent: screen closed. */
    public record Seen(Optional<String> openedTab) {
        public Seen { Objects.requireNonNull(openedTab); }
    }

    /** Absent explicitly clears client selection; not the same as sending no packet. */
    public record SelectedTab(Optional<String> id) {
        public SelectedTab { Objects.requireNonNull(id); }
    }

    public enum TabKind { DISPLAYED_ROOT, OTHER_KNOWN }

    /**
     * Original seen-advancements selection rule, for an already admitted player's own tab state.
     * The caller resolves the accepted tab against the current advancement registry. Unknown IDs
     * and screen close leave selection unchanged. A known root without display or known non-root can clear it.
     */
    public static Optional<SelectedTab> nextTab(SelectedTab current, Seen seen,
                                                Function<String, Optional<TabKind>> lookup) throws ProtocolException {
        if (seen.openedTab().isEmpty()) return Optional.empty();
        String id = resource(seen.openedTab().orElseThrow());
        var kind = lookup.apply(id);
        if (kind.isEmpty()) return Optional.empty();
        var selected = new SelectedTab(kind.orElseThrow() == TabKind.DISPLAYED_ROOT ? Optional.of(id) : Optional.empty());
        return selected.equals(current) ? Optional.empty() : Optional.of(selected);
    }

    public static byte[] writeSeen(Seen seen) throws ProtocolException {
        var out = new PacketWriter().varInt(SEEN).varInt(seen.openedTab().isPresent() ? 0 : 1);
        if (seen.openedTab().isPresent()) writeId(out, seen.openedTab().orElseThrow());
        return finish(out);
    }

    public static Seen readSeen(byte[] body) throws ProtocolException {
        var in = expect(body, SEEN);
        int mode = in.varInt();
        var opened = switch (mode) {
            case 0 -> Optional.of(readId(in));
            case 1 -> Optional.<String>empty();
            default -> throw new ProtocolException("Unknown seen-advancements action " + mode);
        };
        in.finish();
        return new Seen(opened);
    }

    public static byte[] writeSelectedTab(SelectedTab selected) throws ProtocolException {
        var out = new PacketWriter().varInt(SELECT);
        writeOptionalId(out, selected.id());
        return finish(out);
    }

    public static SelectedTab readSelectedTab(byte[] body) throws ProtocolException {
        var in = expect(body, SELECT);
        var tab = new SelectedTab(readOptionalId(in));
        in.finish();
        return tab;
    }

    public static byte[] writeUpdate(Update update) throws IOException {
        var out = new PacketWriter().varInt(UPDATE).bool(update.reset());
        var budget = new EntryBudget();
        out.varInt(budget.take(bounded(update.added().size(), MAX_ADVANCEMENTS)));
        for (Added value : update.added()) {
            writeId(out, value.id());
            writeOptionalId(out, value.parent());
            out.bool(value.display().isPresent());
            if (value.display().isPresent()) writeDisplay(out, value.display().orElseThrow());
            out.varInt(budget.take(bounded(value.requirements().size(), MAX_CRITERIA)));
            for (var group : value.requirements()) {
                out.varInt(budget.take(bounded(group.size(), MAX_CRITERIA)));
                for (String name : group) writeString(out, name);
            }
            out.bool(value.sendsTelemetry()).f32(value.x()).f32(value.y());
        }

        out.varInt(budget.take(bounded(update.removed().size(), MAX_ADVANCEMENTS)));
        var removedIds = new HashSet<String>();
        for (String raw : update.removed()) {
            var id = resource(raw);
            unique(removedIds, id);
            writeString(out, id);
        }
        out.varInt(budget.take(bounded(update.progress().size(), MAX_ADVANCEMENTS)));
        var progressIds = new HashSet<String>();
        for (Progress value : update.progress()) {
            var id = resource(value.id());
            unique(progressIds, id);
            writeString(out, id);
            out.varInt(budget.take(bounded(value.criteria().size(), MAX_CRITERIA)));
            var names = new HashSet<String>();
            for (Criterion criterion : value.criteria()) {
                unique(names, criterion.name());
                writeString(out, criterion.name());
                out.bool(criterion.obtainedMillis().isPresent());
                if (criterion.obtainedMillis().isPresent()) out.i64(criterion.obtainedMillis().getAsLong());
            }
        }
        return finish(out.bool(update.show()));
    }

    public static Update readUpdate(byte[] body) throws IOException {
        var in = expect(body, UPDATE);
        boolean reset = in.bool();
        var budget = new EntryBudget();
        int addedCount = budget.take(count(in, MAX_ADVANCEMENTS, 13));
        var added = new ArrayList<Added>(addedCount);
        for (int i = 0; i < addedCount; i++) {
            String id = readId(in);
            var parent = readOptionalId(in);
            var display = in.bool() ? Optional.of(readDisplay(in)) : Optional.<Display>empty();
            int groups = budget.take(count(in, MAX_CRITERIA, 1));
            var requirements = new ArrayList<List<String>>(groups);
            for (int j = 0; j < groups; j++) {
                int names = budget.take(count(in, MAX_CRITERIA, 1));
                var group = new ArrayList<String>(names);
                for (int k = 0; k < names; k++) group.add(in.string(MAX_STRING));
                requirements.add(group);
            }
            added.add(new Added(id, parent, display, requirements, in.bool(), in.f32(), in.f32()));
        }

        int removedCount = budget.take(count(in, MAX_ADVANCEMENTS, 1));
        var removed = new ArrayList<String>(removedCount);
        var removedIds = new HashSet<String>();
        for (int i = 0; i < removedCount; i++) {
            var id = readId(in);
            unique(removedIds, id);
            removed.add(id);
        }
        int progressCount = budget.take(count(in, MAX_ADVANCEMENTS, 2));
        var progress = new ArrayList<Progress>(progressCount);
        var progressIds = new HashSet<String>();
        for (int i = 0; i < progressCount; i++) {
            var id = readId(in);
            unique(progressIds, id);
            int n = budget.take(count(in, MAX_CRITERIA, 2));
            var criteria = new ArrayList<Criterion>(n);
            var names = new HashSet<String>();
            for (int j = 0; j < n; j++) {
                String name = in.string(MAX_STRING);
                unique(names, name);
                criteria.add(new Criterion(name, in.bool() ? OptionalLong.of(in.i64()) : OptionalLong.empty()));
            }
            progress.add(new Progress(id, criteria));
        }
        var update = new Update(reset, added, removed, progress, in.bool());
        in.finish();
        return update;
    }

    private static boolean component(NbtCodec.Tag tag) {
        return tag instanceof NbtCodec.StringTag || tag instanceof NbtCodec.ListTag || tag instanceof NbtCodec.CompoundTag;
    }

    private static void writeDisplay(PacketWriter out, Display value) throws IOException {
        writeComponent(out, value.title());
        writeComponent(out, value.description());
        out.varInt(value.icon().itemId()).varInt(value.icon().count()).varInt(0).varInt(0);
        out.varInt(value.frame().ordinal()).i32((value.background().isPresent() ? 1 : 0)
                | (value.showToast() ? 2 : 0) | (value.hidden() ? 4 : 0));
        if (value.background().isPresent()) writeId(out, value.background().orElseThrow());
    }

    private static Display readDisplay(PacketReader in) throws IOException {
        var title = NbtCodec.readNetwork(in, NbtCodec.DEFAULT_LIMITS);
        var description = NbtCodec.readNetwork(in, NbtCodec.DEFAULT_LIMITS);
        if (!component(title) || !component(description)) throw new ProtocolException("Invalid advancement component root");
        int item = in.varInt(), amount = in.varInt();
        if (item < 0 || amount < 1) throw new ProtocolException("Invalid advancement icon template");
        int added = in.varInt(), removed = in.varInt();
        if (added != 0 || removed != 0) throw new ProtocolException("Patched advancement icon requires a component codec");
        Frame frame = switch (in.varInt()) {
            case 0 -> Frame.TASK;
            case 1 -> Frame.CHALLENGE;
            case 2 -> Frame.GOAL;
            default -> throw new ProtocolException("Unknown advancement frame");
        };
        int flags = in.i32();
        if ((flags & ~7) != 0) throw new ProtocolException("Unknown advancement display flags");
        var background = (flags & 1) != 0 ? Optional.of(readId(in)) : Optional.<String>empty();
        return new Display(title, description, new Icon(item, amount), frame, background, (flags & 2) != 0, (flags & 4) != 0);
    }

    private static void writeComponent(PacketWriter out, NbtCodec.Tag value) throws IOException {
        var bytes = NbtCodec.writeNetwork(value);
        if (bytes.length > MAX_PAYLOAD - out.size()) throw new ProtocolException("Advancement packet over budget");
        out.raw(bytes);
    }

    private static String readId(PacketReader in) throws ProtocolException { return resource(in.string(MAX_STRING)); }

    private static String resource(String id) throws ProtocolException {
        var canonical = ConfigurationPackets.id(id);
        if (canonical.length() > MAX_STRING) throw new ProtocolException("Advancement identifier over budget");
        return canonical;
    }

    private static void writeId(PacketWriter out, String id) throws ProtocolException { writeString(out, resource(id)); }

    private static Optional<String> readOptionalId(PacketReader in) throws ProtocolException {
        return in.bool() ? Optional.of(readId(in)) : Optional.empty();
    }

    private static void writeOptionalId(PacketWriter out, Optional<String> id) throws ProtocolException {
        out.bool(id.isPresent());
        if (id.isPresent()) writeId(out, id.orElseThrow());
    }

    private static void writeString(PacketWriter out, String value) throws ProtocolException {
        if (value.length() > MAX_STRING || out.size() > MAX_PAYLOAD) throw new ProtocolException("Advancement packet over budget");
        out.string(value, MAX_STRING);
        if (out.size() > MAX_PAYLOAD) throw new ProtocolException("Advancement packet over budget");
    }

    private static int bounded(int n, int maximum) throws ProtocolException {
        if (n > maximum) throw new ProtocolException("Advancement list over budget");
        return n;
    }

    private static final class EntryBudget {
        private int remaining = MAX_TOTAL_ENTRIES;
        int take(int n) throws ProtocolException {
            if (n > remaining) throw new ProtocolException("Advancement nested entry budget exceeded");
            remaining -= n;
            return n;
        }
    }

    private static void unique(HashSet<String> seen, String label) throws ProtocolException {
        if (!seen.add(label)) throw new ProtocolException("Duplicate advancement update entry");
    }
}
