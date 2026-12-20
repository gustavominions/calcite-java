package calcite.plugin;

import calcite.runtime.PreparedCohortService;
import calcite.wire.NbtCodec;
import calcite.wire.PlayChatPresentation;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;

/** Region-owned system messages, published only after a successful callback. */
public final class CalciteV1PlayerMessages implements CalciteV1HostServices.Factory {
    private final Supplier<PreparedCohortService.PluginMessages> delivery;

    public CalciteV1PlayerMessages(Supplier<PreparedCohortService.PluginMessages> delivery) {
        this.delivery = Objects.requireNonNull(delivery);
    }

    @Override public CalciteV1HostServices.Loan begin(String plugin, CalciteV1.Invocation invocation,
            CalciteV1WorldView worlds, CalciteV1PlayerView players, CalciteV1AdmissionView admission) {
        return new Loan(invocation, players, admission);
    }

    private record Message(UUID player, byte[] packet) {}
    private final class Loan implements CalciteV1HostServices.Loan {
        private final Thread owner = Thread.currentThread();
        private final CalciteV1.Invocation invocation;
        private final CalciteV1PlayerView players;
        private final CalciteV1AdmissionView admission;
        private final List<Message> pending = new ArrayList<>();
        private boolean closed, finished;

        Loan(CalciteV1.Invocation invocation, CalciteV1PlayerView players, CalciteV1AdmissionView admission) {
            this.invocation = invocation;
            this.players = players;
            this.admission = admission;
        }

        private void check() {
            if (Thread.currentThread() != owner || closed || finished)
                throw new IllegalStateException("player message loan expired");
        }

        @Override public Reply invoke(int id, List<Argument> args) {
            check();
            if (id != 30) return Reply.status(CalciteV1.UNSUPPORTED);
            if (invocation.token().scope() != CalciteV1.Scope.REGION.code() || players == null || admission == null)
                return Reply.status(CalciteV1.WRONG_PHASE);
            var player = players.session(CalciteV1.Scope.REGION.code(), args.getFirst().bits());
            if (player == null || player.departing()) return Reply.status(-3);
            if (!admission.owns(player)) return Reply.status(-11);
            if (delivery.get() == null) return Reply.status(CalciteV1.UNSUPPORTED);
            if (pending.size() >= 1024) return Reply.status(-15);
            try {
                var text = NbtCodec.readNetwork(args.get(1).bytes());
                boolean overlay = args.get(2).bits() != 0;
                byte[] packet = new PlayChatPresentation.SystemMessage(text, overlay).encode();
                pending.add(new Message(player.identity().uuid(), packet));
                return Reply.status(0);
            } catch (IOException | IllegalArgumentException invalid) {
                return Reply.status(-1);
            }
        }

        @Override public void finish(boolean success) {
            check();
            finished = true;
            if (!success) return;
            var sink = delivery.get();
            if (sink != null) for (var message : pending) sink.send(message.player(), message.packet());
        }

        @Override public void close() {
            if (Thread.currentThread() != owner) throw new IllegalStateException("foreign message owner");
            closed = true;
            pending.clear();
        }
    }
}
