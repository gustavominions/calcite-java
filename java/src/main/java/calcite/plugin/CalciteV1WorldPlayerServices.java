package calcite.plugin;

import calcite.runtime.PreparedCohortService;
import calcite.world.PreparedWorldBorder;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** Live world-owner bindings. Changes are kept until the guest callback succeeds. */
public final class CalciteV1WorldPlayerServices implements CalciteV1HostServices.Factory {
    private final PreparedCohortService.TicketedWorld world;
    private final CalciteV1HostServices.Factory players;

    public CalciteV1WorldPlayerServices(PreparedCohortService.TicketedWorld world,
                                        CalciteV1HostServices.Factory players) {
        this.world = Objects.requireNonNull(world);
        this.players = players;
    }

    @Override public CalciteV1HostServices.Loan begin(String plugin, CalciteV1.Invocation invocation,
            CalciteV1WorldView worlds, CalciteV1PlayerView directory, CalciteV1AdmissionView admission) {
        var playerLoan = players == null ? null : players.begin(plugin, invocation, worlds, directory, admission);
        return new Loan(worlds, playerLoan);
    }

    private record Change(String dimension, int id, double a, double b, int ticks) {}

    private final class Loan implements CalciteV1HostServices.Loan {
        private final Thread owner = Thread.currentThread();
        private final CalciteV1WorldView worlds;
        private final CalciteV1HostServices.Loan playerLoan;
        private final List<Change> changes = new ArrayList<>();
        private boolean closed, finished;

        Loan(CalciteV1WorldView worlds, CalciteV1HostServices.Loan playerLoan) {
            this.worlds = worlds;
            this.playerLoan = playerLoan;
        }
        private void check() {
            if (Thread.currentThread() != owner || closed || finished)
                throw new IllegalStateException("world service loan is not active");
        }

        @Override public Reply invoke(int id, List<Argument> args) {
            check();
            if (id < 190 || id > 192)
                return playerLoan == null ? Reply.status(CalciteV1.UNSUPPORTED) : playerLoan.invoke(id, args);
            if (worlds == null) return Reply.status(CalciteV1.WRONG_PHASE);
            var name = worlds.name(new CalciteV1.Handle(args.getFirst().bits()));
            if (name.status() != CalciteV1.OK) return Reply.status(name.status());
            String dimension = name.name();
            try {
                // Resolve the actual level before accepting a proposal.
                PreparedWorldBorder border = world.border(dimension);
                if (border == null) return Reply.status(CalciteV1.UNSUPPORTED);
                if (id == 190) {
                    var state = border.settings();
                    double x = state.x(), z = state.z(), size = state.size(), target = state.target();
                    long ticks = state.lerpTime();
                    for (var change : changes) {
                        if (!change.dimension().equals(dimension)) continue;
                        if (change.id() == 191) {
                            target = change.a();
                            ticks = target == size ? 0 : change.ticks();
                            if (change.ticks() == 0) size = target;
                        } else { x = change.a(); z = change.b(); }
                    }
                    return Reply.value(ByteBuffer.allocate(40).order(ByteOrder.LITTLE_ENDIAN)
                            .putDouble(x).putDouble(z).putDouble(size).putDouble(target).putLong(ticks).array());
                }
                double a = args.get(1).f64();
                double b = id == 192 ? args.get(2).f64() : 0;
                int ticks = id == 191 ? (int) args.get(2).bits() : 0;
                if (!Double.isFinite(a) || !Double.isFinite(b)
                        || id == 191 && (a < 1 || a > PreparedWorldBorder.MAX_SIZE || ticks < 0)
                        || id == 192 && (Math.abs(a) > PreparedWorldBorder.MAX_CENTER || Math.abs(b) > PreparedWorldBorder.MAX_CENTER))
                    return Reply.status(-1);
                if (changes.size() >= 1024) return Reply.status(-15);
                changes.add(new Change(dimension, id, a, b, ticks));
                return Reply.status(0);
            } catch (IOException unavailable) { return Reply.status(CalciteV1.UNSUPPORTED); }
        }

        @Override public void finish(boolean success) {
            check();
            finished = true;
            if (!success) {
                if (playerLoan != null) playerLoan.finish(false);
                return;
            }
            try {
                for (var change : changes) {
                    var border = world.border(change.dimension());
                    if (change.id() == 191) border.setSize(change.a(), change.ticks());
                    else border.setCenter(change.a(), change.b());
                }
            } catch (IOException failure) { throw new UncheckedIOException(failure); }
            if (playerLoan != null) playerLoan.finish(true);
        }

        @Override public void close() {
            if (Thread.currentThread() != owner) throw new IllegalStateException("foreign world service owner");
            if (closed) return;
            closed = true;
            changes.clear();
            if (playerLoan != null) playerLoan.close();
        }
    }
}
