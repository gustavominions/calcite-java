package calcite.plugin;

import calcite.runtime.PreparedCohortService;
import calcite.wire.NbtCodec;
import calcite.wire.PlayChatPresentation;
import calcite.wire.PlayParticlePackets;
import calcite.wire.PlayTitlePackets;
import java.util.Optional;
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
        return new Loan(invocation, worlds, players, admission,
                controls == null ? null : controls.begin(plugin, invocation, worlds, players, admission));
    }

    private interface Message { void publish(PreparedCohortService.PluginMessages target); }
    private record Direct(UUID player,byte[] packet) implements Message {
        public void publish(PreparedCohortService.PluginMessages target){target.send(player,packet);}
    }
    private record Nearby(String dimension,double x,double y,double z,byte[] packet) implements Message {
        public void publish(PreparedCohortService.PluginMessages target){
            if(target instanceof PreparedCohortService.PluginWorldMessages sink)sink.particles(dimension,x,y,z,packet);
        }
    }
    private record Sound(PreparedCohortService.PluginSound fx) implements Message {
        public void publish(PreparedCohortService.PluginMessages target){
            if(target instanceof PreparedCohortService.PluginSoundMessages sink)sink.sound(fx);
        }
    }
    private final class Loan implements CalciteV1HostServices.Loan {
        private final Thread owner = Thread.currentThread();
        private final CalciteV1.Invocation invocation;
        private final CalciteV1WorldView worlds;
        private final CalciteV1PlayerView players;
        private final CalciteV1AdmissionView admission;
        private final CalciteV1HostServices.Loan controls;
        private final List<Message> pending = new ArrayList<>();
        private int messages, effectBytes;
        private boolean closed, finished;

        Loan(CalciteV1.Invocation invocation, CalciteV1WorldView worlds, CalciteV1PlayerView players, CalciteV1AdmissionView admission,
             CalciteV1HostServices.Loan controls) {
            this.invocation = invocation;
            this.worlds = worlds;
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
            if(id==185||id==186)return title(id,args);
            if (id == 166 || id == 56) return sound(id,args);
            if (id == 167 || id == 57) return particles(id,args);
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
                pending.add(new Direct(player.identity().uuid(), packet));
                messages++;
                return Reply.status(0);
            } catch (IOException | IllegalArgumentException invalid) {
                return Reply.status(-1);
            }
        }

        private Reply title(int id,List<Argument> args) {
            int fade=0,stay=0,out=0;
            if(id==185){
                fade=(int)args.get(3).bits();stay=(int)args.get(4).bits();out=(int)args.get(5).bits();
                if(fade<0||stay<0||out<0||(long)fade+stay+out>Integer.MAX_VALUE)return Reply.status(-1);
            }
            int scope=invocation.token().scope();
            var p=players==null?null:players.session(scope,args.getFirst().bits());
            if(p==null)return Reply.status(-3);
            if(admission==null||!admission.owns(p))return Reply.status(-11);
            if(p.departing())return Reply.status(-3);
            if(delivery.get()==null)return Reply.status(CalciteV1.UNSUPPORTED);
            try{
                var packets=new ArrayList<byte[]>(3);int charge=256;
                if(id==186)packets.add(new PlayTitlePackets.Clear(args.get(1).bits()!=0).encode());
                else{
                    var title=CalciteV1Titles.read(args.get(1).bytes());
                    if(title.status()<0)return Reply.status(title.status());
                    var sub=CalciteV1Titles.read(args.get(2).bytes());
                    if(sub.status()<0)return Reply.status(sub.status());
                    charge+=title.bytes()+sub.bytes();
                    var sequence=PlayTitlePackets.presentation(new PlayTitlePackets.Times(fade,stay,out),
                            Optional.ofNullable(sub.tag()).map(PlayTitlePackets.Subtitle::new),
                            Optional.ofNullable(title.tag()).map(PlayTitlePackets.Title::new));
                    for(var packet:sequence)packets.add(packet.encode());
                }
                if(effectBytes>8*1_048_576-charge)return Reply.status(-15);
                UUID uuid=p.identity().uuid();
                pending.add(target->{for(var packet:packets)if(!target.send(uuid,packet))break;});
                effectBytes+=charge;return Reply.status(0);
            }catch(IOException invalid){return Reply.status(-1);}
        }

        private Reply sound(int id,List<Argument> args) {
            float volume=args.get(3).f32(),pitch=args.get(4).f32();
            if(!(volume>=0)||!Float.isFinite(volume)||!(pitch>=0)||!Float.isFinite(pitch))return Reply.status(-1);
            var entry=new CalciteV1.Handle(args.get(1).bits());
            var names=calcite.wire.ScalarItemStacks.builtin();
            if(!entry.isKind(6)||entry.generation()!=8||entry.index()>=names.stockSoundCount())return Reply.status(-2);
            int index=(int)entry.index(),charge=256+names.stockBreakSoundName(index).length();
            var pos=args.get(2).layout();double x=pos.getDouble(),y=pos.getDouble(),z=pos.getDouble();
            if(!inWorld(x,y,z))return Reply.status(-1);
            var subject=args.getFirst().bits();UUID target=null;long world=subject;
            if(id==166){
                var player=players==null?null:players.session(invocation.token().scope(),subject);
                if(player==null)return Reply.status(-3);
                if(admission==null||!admission.owns(player))return Reply.status(-11);
                if(player.departing())return Reply.status(-3);
                target=player.identity().uuid();world=player.world();
            }
            if(worlds==null||!worlds.directoryAvailable())return Reply.status(CalciteV1.WRONG_PHASE);
            String dimension=worlds.publishedName(new CalciteV1.Handle(world));
            if(dimension==null)return Reply.status(-3);
            if(id==56&&(admission==null||admission.region()==null||!admission.region().ownsPoint(world,x,z)))return Reply.status(-11);
            if(id==56&&(players==null||!players.available(invocation.token().scope())))return Reply.status(CalciteV1.WRONG_PHASE);
            if(!(delivery.get() instanceof PreparedCohortService.PluginSoundMessages sink)||!sink.hasSoundWorld(dimension))
                return Reply.status(CalciteV1.UNSUPPORTED);
            if(effectBytes>8*1_048_576-charge)return Reply.status(-15);
            pending.add(new Sound(new PreparedCohortService.PluginSound(target,dimension,new calcite.game.Vec3(x,y,z),index,volume,pitch)));
            effectBytes+=charge;return Reply.status(0);
        }

        private static boolean inWorld(double x,double y,double z){
            return x>=-30_000_000&&x<30_000_000&&z>=-30_000_000&&z<30_000_000&&y>=-20_000_000&&y<20_000_000;
        }

        private Reply particles(int id,List<Argument> args) {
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
            if(!inWorld(x,y,z))
                return Reply.status(-1);
            UUID recipient=null;String dimension=null;
            long subject=args.getFirst().bits();
            if(id==167){
                if(players==null)return Reply.status(-3);
                var player=players.session(invocation.token().scope(),subject);
                if(player==null)return Reply.status(-3);
                if(admission==null || !admission.owns(player))return Reply.status(-11);
                if(player.departing())return Reply.status(-3);
                recipient=player.identity().uuid();
                if(delivery.get()==null)return Reply.status(CalciteV1.UNSUPPORTED);
            }else{
                if(worlds==null||!worlds.directoryAvailable())return Reply.status(CalciteV1.WRONG_PHASE);
                dimension=worlds.publishedName(new CalciteV1.Handle(subject));
                if(dimension==null)return Reply.status(-3);
                if(admission==null||admission.region()==null||!admission.region().ownsPoint(subject,x,z))return Reply.status(-11);
                if(players==null||!players.available(invocation.token().scope()))return Reply.status(CalciteV1.WRONG_PHASE);
                if(!(delivery.get() instanceof PreparedCohortService.PluginWorldMessages))return Reply.status(CalciteV1.UNSUPPORTED);
            }
            int charge=256+type.key().length();
            if(effectBytes>8*1_048_576-charge)return Reply.status(-15);
            try {
                var particle=new PlayParticlePackets.Particle(type,PlayParticlePackets.Simple.INSTANCE);
                var packet=new PlayParticlePackets.Update(particle,false,false,x,y,z,dx,dy,dz,speed,speed,speed,
                        count,PlayParticlePackets.Randomization.DEFAULT).encode();
                pending.add(recipient==null?new Nearby(dimension,x,y,z,packet):new Direct(recipient,packet));
                effectBytes+=charge;
                return Reply.status(0);
            }catch(IOException invalid){return Reply.status(-1);}
        }

        @Override public void finish(boolean success) {
            check();
            finished = true;
            if (controls != null) controls.finish(success);
            if (!success) return;
            var sink = delivery.get();
            if (sink != null) for (var message : pending) message.publish(sink);
        }

        @Override public void close() {
            if (Thread.currentThread() != owner) throw new IllegalStateException("foreign message owner");
            closed = true;
            if (controls != null) controls.close();
            pending.clear();
        }
    }
}
