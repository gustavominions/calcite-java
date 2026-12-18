package calcite.plugin;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;

/**
 * Detached global/player mail projection. Input is already committed host data, not an ABI send.
 * The result describes possible owner delivery; it sends no message and never invokes a callback.
 */
public final class CalciteV1PlayerMail {
    public static final int KEEP_OFFLINE = 1, LOAD_CHUNK = 2;
    public static final int MAX_RETAINED = 1_024, MAX_RETAINED_BYTES = 8 * 1_048_576, MAX_PAYLOAD_BYTES = 1_048_576;

    private CalciteV1PlayerMail() {}

    /** Empty player means the recipient plugin's global phase. The channel is raw u32 bits. */
    public record Message(String recipientPlugin, String senderPlugin, Optional<UUID> player,
                          int channelBits, byte[] payload, int flags) {
        public Message {
            Objects.requireNonNull(recipientPlugin);
            Objects.requireNonNull(senderPlugin);
            Objects.requireNonNull(player);
            if ((flags & ~(KEEP_OFFLINE | LOAD_CHUNK)) != 0 || payload.length > MAX_PAYLOAD_BYTES)
                throw new IllegalArgumentException("message flags or payload size");
            payload = payload.clone();
        }
        @Override public byte[] payload() { return payload.clone(); }
    }

    /** The original region that submitted this mail. Empty means a global sender. */
    public record Queued(OptionalInt senderRegionBits, Message message) {
        public Queued {
            Objects.requireNonNull(senderRegionBits);
            Objects.requireNonNull(message);
        }
    }

    /** Target owner at the supplied barrier only; neither a connection nor a live send. */
    public record Delivery(OptionalInt recipientRegionBits, Queued entry) {
        public Delivery {
            Objects.requireNonNull(recipientRegionBits);
            Objects.requireNonNull(entry);
            if (recipientRegionBits.isPresent() != entry.message().player().isPresent())
                throw new IllegalArgumentException("delivery target and phase differ");
        }
    }

    /** Only the player-retention subset, with the original wrapping u64 drop-count bits. */
    public record Retained(List<Queued> entries, long droppedBits) {
        public Retained {
            if (entries.size() > MAX_RETAINED) throw new IllegalArgumentException("retained count");
            entries = List.copyOf(entries);
            int bytes = 0;
            for (Queued q : entries) {
                Message m = q.message();
                if (m.player().isEmpty() || (m.flags() & KEEP_OFFLINE) == 0
                        || m.payload.length > MAX_RETAINED_BYTES - bytes)
                    throw new IllegalArgumentException("retained player snapshot");
                bytes += m.payload.length;
            }
        }
    }

    public record Settlement(Retained retained, List<Delivery> deliveries) {
        public Settlement {
            Objects.requireNonNull(retained);
            deliveries = List.copyOf(deliveries);
        }
    }

    /**
     * Route old retained entries first, then global FIFO, then each region's FIFO in unsigned
     * sender order. An absent player has no owner in this snapshot. No binding is installed.
     */
    public static Settlement settle(Retained previous, List<Queued> committed, Map<UUID, Integer> onlineOwners) {
        Objects.requireNonNull(previous);
        Map<UUID, Integer> owners = Map.copyOf(onlineOwners);
        var fresh = new ArrayList<>(List.copyOf(committed));
        fresh.sort((a, b) -> compareSender(a.senderRegionBits(), b.senderRegionBits()));
        var retained = new Accumulator(previous.droppedBits());
        var out = new ArrayList<Delivery>();
        for (Queued q : previous.entries()) route(q, owners, retained, out);
        for (Queued q : fresh) route(q, owners, retained, out);
        return new Settlement(retained.snapshot(), out);
    }

    /** Reconsider a queued player description that the owner now knows is offline. */
    public static Retained requeueAfterDisconnect(Retained previous, Delivery offline) {
        Objects.requireNonNull(previous);
        if (offline.recipientRegionBits().isEmpty())
            throw new IllegalArgumentException("not a player delivery");
        var retained = new Accumulator(previous.droppedBits());
        for (Queued q : previous.entries()) retained.retainPlayer(q);
        retained.retainPlayer(offline.entry());
        return retained.snapshot();
    }

    private static void route(Queued q, Map<UUID, Integer> owners, Accumulator state, List<Delivery> out) {
        var player = q.message().player();
        if (player.isEmpty()) {
            out.add(new Delivery(OptionalInt.empty(), q));
            return;
        }
        Integer region = owners.get(player.get());
        if (region == null) state.retainPlayer(q);
        else out.add(new Delivery(OptionalInt.of(region), q));
    }

    private static int compareSender(OptionalInt left, OptionalInt right) {
        if (left.isEmpty()) return right.isEmpty() ? 0 : -1;
        if (right.isEmpty()) return 1;
        return Integer.compareUnsigned(left.getAsInt(), right.getAsInt());
    }

    private static final class Accumulator {
        private final List<Queued> kept = new ArrayList<>();
        private long dropped;
        private int bytes;

        private Accumulator(long dropped) { this.dropped = dropped; }

        void retainPlayer(Queued q) {
            Message m = q.message();
            if ((m.flags() & KEEP_OFFLINE) != 0 && kept.size() < MAX_RETAINED
                    && m.payload.length <= MAX_RETAINED_BYTES - bytes) {
                bytes += m.payload.length;
                kept.add(q);
            } else {
                dropped++;
            }
        }

        Retained snapshot() { return new Retained(kept, dropped); }
    }
}
