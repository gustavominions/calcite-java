package calcite.plugin;

import calcite.runtime.PreparedCohortService;
import calcite.wire.NbtCodec;
import calcite.wire.PlayChatPresentation;
import calcite.wire.PlayParticlePackets;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;

/** Region-owned player packets, published only after a successful callback. */
public final class CalciteV1PlayerMessages implements CalciteV1HostServices.Factory {
    private final Supplier<PreparedCohortService.PluginMessages> delivery;
    private final CalciteV1HostServices.Factory controls;

    public CalciteV1PlayerMessages(Supplier<PreparedCohortService.PluginMessages> delivery) {
        this(delivery, null);
    }
    public CalciteV1PlayerMessages(Supplier<PreparedCohortService.PluginMessages> delivery,
                                   CalciteV1HostServices.Factory controls) {
        this.delivery = Objects.requireNonNull(delivery);
        this.controls = controls;
    }

    @Override public CalciteV1HostServices.Loan begin(String plugin, CalciteV1.Invocation invocation,
            CalciteV1WorldView worlds, CalciteV1PlayerView players, CalciteV1AdmissionView admission) {
        return new Loan(invocation, players, admission,
                controls == null ? null : controls.begin(plugin, invocation, worlds, players, admission));
    }

    private record Message(UUID player, byte[] packet) {}
    private final class Loan implements CalciteV1HostServices.Loan {
        private final Thread owner = Thread.currentThread();
        private final CalciteV1.Invocation invocation;
        private final CalciteV1PlayerView players;
        private final CalciteV1AdmissionView admission;
        private final CalciteV1HostServices.Loan controls;
        private final List<Message> pending = new ArrayList<>();
        private int messages, particleBytes;
        private boolean closed, finished;

        Loan(CalciteV1.Invocation invocation, CalciteV1PlayerView players, CalciteV1AdmissionView admission,
             CalciteV1HostServices.Loan controls) {
            this.invocation = invocation;
            this.players = players;
            this.admission = admission;
            this.controls = controls;
        }

        private void check() {
            if (Thread.currentThread() != owner || closed || finished)
                throw new IllegalStateException("player message loan expired");
        }

        @Override public Reply invoke(int id, List<Argument> args) {
            check();
            if (id == 167) return particles(args);
            if (id != 30) return controls == null ? Reply.status(CalciteV1.UNSUPPORTED) : controls.invoke(id, args);
            if (invocation.token().scope() != CalciteV1.Scope.REGION.code() || players == null || admission == null)
                return Reply.status(CalciteV1.WRONG_PHASE);
            var player = players.session(CalciteV1.Scope.REGION.code(), args.getFirst().bits());
            if (player == null || player.departing()) return Reply.status(-3);
            if (!admission.owns(player)) return Reply.status(-11);
            if (delivery.get() == null) return Reply.status(CalciteV1.UNSUPPORTED);
            if (messages >= 1024) return Reply.status(-15);
            try {
                var text = NbtCodec.readNetwork(args.get(1).bytes());
                boolean overlay = args.get(2).bits() != 0;
                byte[] packet = new PlayChatPresentation.SystemMessage(text, overlay).encode();
                pending.add(new Message(player.identity().uuid(), packet));
                messages++;
                return Reply.status(0);
            } catch (IOException | IllegalArgumentException invalid) {
                return Reply.status(-1);
            }
        }

        private Reply particles(List<Argument> args) {
            var at=args.get(2).layout();var spread=args.get(3).layout();
            double x=at.getDouble(),y=at.getDouble(),z=at.getDouble();
            float dx=(float)spread.getDouble(),dy=(float)spread.getDouble(),dz=(float)spread.getDouble();
            int count=(int)args.get(4).bits();float speed=args.get(5).f32();
            if(count<0 || !Float.isFinite(speed) || speed<0
                    || !Float.isFinite(dx) || !Float.isFinite(dy) || !Float.isFinite(dz))return Reply.status(-1);
            var entry=new CalciteV1.Handle(args.get(1).bits());
            if(!entry.isKind(6) || entry.generation()!=9)return Reply.status(-2); // particle_type is registry 8
            var type=PlayParticlePackets.Type.byId((int)entry.index()).orElse(null);
            if(type==null)return Reply.status(-2);
            if(type.layout()!=PlayParticlePackets.Layout.SIMPLE)return Reply.status(CalciteV1.UNSUPPORTED);
            if(!(x>=-30_000_000 && x<30_000_000 && z>=-30_000_000 && z<30_000_000 && y>=-20_000_000 && y<20_000_000))
                return Reply.status(-1);
            if(players==null)return Reply.status(-3);
            var player=players.session(invocation.token().scope(),args.getFirst().bits());
            if(player==null)return Reply.status(-3);
            if(admission==null || !admission.owns(player))return Reply.status(-11);
            if(player.departing())return Reply.status(-3);
            if(delivery.get()==null)return Reply.status(CalciteV1.UNSUPPORTED);
            int charge=256+type.key().length();
            if(particleBytes>8*1_048_576-charge)return Reply.status(-15);
            try {
                var particle=new PlayParticlePackets.Particle(type,PlayParticlePackets.Simple.INSTANCE);
                var packet=new PlayParticlePackets.Update(particle,false,false,x,y,z,dx,dy,dz,speed,speed,speed,
                        count,PlayParticlePackets.Randomization.DEFAULT).encode();
                pending.add(new Message(player.identity().uuid(),packet));
                particleBytes+=charge;
                return Reply.status(0);
            }catch(IOException invalid){return Reply.status(-1);}
        }

        @Override public void finish(boolean success) {
            check();
            finished = true;
            if (controls != null) controls.finish(success);
            if (!success) return;
            var sink = delivery.get();
            if (sink != null) for (var message : pending) sink.send(message.player(), message.packet());
        }

        @Override public void close() {
            if (Thread.currentThread() != owner) throw new IllegalStateException("foreign message owner");
            closed = true;
            if (controls != null) controls.close();
            pending.clear();
        }
    }
}
