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
        return begin(plugin, invocation, worlds, directory, admission, true);
    }

    @Override public CalciteV1HostServices.Loan begin(String plugin, CalciteV1.Invocation invocation,
            CalciteV1WorldView worlds, CalciteV1PlayerView directory, CalciteV1AdmissionView admission, boolean worldAuthority) {
        var playerLoan = players == null ? null : players.begin(plugin, invocation, worlds, directory, admission);
        boolean global = worldAuthority && invocation.token().scope() == CalciteV1.Scope.GLOBAL.code() && !invocation.token().inLoad();
        boolean read= !invocation.token().inLoad()&&(invocation.token().scope()==CalciteV1.Scope.GLOBAL.code()||invocation.token().scope()==CalciteV1.Scope.REGION.code());
        return new Loan(global ? worlds : null,read?worlds:null,playerLoan);
    }

    private record Change(String dimension, PreparedWorldBorder owner, int id, double a, double b, int ticks) {}

    private final class Loan implements CalciteV1HostServices.Loan {
        private final Thread owner = Thread.currentThread();
        private final CalciteV1WorldView worlds,readWorlds;
        private final CalciteV1HostServices.Loan playerLoan;
        private final List<Change> changes = new ArrayList<>();
        private boolean closed, finished;

        Loan(CalciteV1WorldView worlds,CalciteV1WorldView readWorlds, CalciteV1HostServices.Loan playerLoan) {
            this.worlds = worlds;this.readWorlds=readWorlds;
            this.playerLoan = playerLoan;
        }
        private void check() {
            if (Thread.currentThread() != owner || closed || finished)
                throw new IllegalStateException("world service loan is not active");
        }

        @Override public Reply invoke(int id, List<Argument> args) {
            check();
            if(id==422||id==423)return readState(id,args);
            if (id < 190 || id > 197)
                return playerLoan == null ? Reply.status(CalciteV1.UNSUPPORTED) : playerLoan.invoke(id, args);
            if (worlds == null || !worlds.directoryAvailable()) return Reply.status(CalciteV1.WRONG_PHASE);
            var handle = new CalciteV1.Handle(args.getFirst().bits());
            if (!handle.isKind(3)) return Reply.status(-2);
            String dimension = worlds.publishedName(handle);
            if (dimension == null) return Reply.status(-3);
            try {
                // Resolve the actual level before accepting a proposal.
                PreparedWorldBorder border = world.border(dimension);
                if (border == null) return Reply.status(CalciteV1.UNSUPPORTED);
                if (id == 190) {
                    var state = border.settings();
                    double x = state.x(), z = state.z(), size = state.size(), target = state.target();
                    long ticks = state.lerpTime();
                    for (var change : changes) {
                        if (!change.dimension().equals(dimension) || change.owner() != border) continue;
                        if (change.id() == 191) {
                            target = change.a();
                            ticks = target == size ? 0 : change.ticks();
                            if (change.ticks() == 0) size = target;
                        } else if (change.id() == 192) { x = change.a(); z = change.b(); }
                    }
                    return Reply.value(ByteBuffer.allocate(40).order(ByteOrder.LITTLE_ENDIAN)
                            .putDouble(x).putDouble(z).putDouble(size).putDouble(target).putLong(ticks).array());
                }
                double a = id >= 195 ? (int)args.get(1).bits() : id >= 193 ? args.get(1).bits() : args.get(1).f64();
                double b = id == 192 ? args.get(2).f64() : 0;
                int ticks = id == 191 || id == 197 ? (int) args.get(2).bits() : 0;
                if (!Double.isFinite(a) || !Double.isFinite(b) || (id == 193 || id == 194) && a != 0 && a != 1
                        || id == 195 && (a < 0 || a > 3) || id == 196 && a < 0 || id == 197 && (a<0||a>2||ticks<=0)
                        || id == 191 && (a < 1 || a > PreparedWorldBorder.MAX_SIZE || ticks < 0)
                        || id == 192 && (Math.abs(a) > PreparedWorldBorder.MAX_CENTER || Math.abs(b) > PreparedWorldBorder.MAX_CENTER))
                    return Reply.status(-1);
                if (id == 195 && world.pluginDifficulty(dimension).isEmpty()) return Reply.status(CalciteV1.UNSUPPORTED);
                if (id == 196 && world.pluginClock(dimension).isEmpty()) return Reply.status(CalciteV1.UNSUPPORTED);
                if(id==197&&!world.pluginWeatherSupported(dimension))return Reply.status(CalciteV1.UNSUPPORTED);
                if (changes.size() >= (8 << 20) / (256 + 48)) return Reply.status(-15);
                changes.add(new Change(dimension, border, id, a, b, ticks));
                return Reply.status(0);
            } catch (IllegalArgumentException retired) { return Reply.status(-3); }
            catch (IOException unavailable) { return Reply.status(CalciteV1.UNSUPPORTED); }
        }

        private Reply readState(int id,List<Argument> args){
            if(readWorlds==null)return Reply.status(CalciteV1.WRONG_PHASE);
            var handle=new CalciteV1.Handle(args.getFirst().bits());
            if(!handle.isKind(CalciteV1WorldView.WORLD_KIND))return Reply.status(-2);
            var name=readWorlds.name(handle);
            if(name.status()!=0)return Reply.status(name.status());
            var row=world.readStockWorldState(name.name()).orElse(null);
            if(row==null)return Reply.status(CalciteV1.WRONG_PHASE);
            // Native WorldChange.project_state applies staged changes in order,
            // leaving the sampled moon and other independent facts unchanged.
            long time=row.time();int flags=row.flags(),difficulty=row.difficulty();
            for(var c:changes)if(c.dimension().equals(name.name()))switch(c.id()){
                case 193 -> flags=c.a()!=0?flags|StockWorldState.PVP:flags&~StockWorldState.PVP;
                case 194 -> flags=c.a()!=0?flags|StockWorldState.SPAWNING:flags&~StockWorldState.SPAWNING;
                case 195 -> difficulty=row.has(StockWorldState.HARDCORE)?3:(int)c.a();
                case 196 -> time=(int)c.a();
                case 197 -> flags=(flags&~3)|((int)c.a()==0?0:(int)c.a()==1?1:3);
                default -> {}
            }
            if(id==423){
                String rule=new String(args.get(1).bytes(),java.nio.charset.StandardCharsets.UTF_8);
                String bare=rule.startsWith("minecraft:")?rule.substring(10):rule.startsWith(":")?rule.substring(1):rule;
                String value=switch(bare){
                    case "pvp" -> Boolean.toString((flags&StockWorldState.PVP)!=0);
                    case "spawn_mobs" -> Boolean.toString((flags&StockWorldState.SPAWNING)!=0);
                    default -> world.readStockWorldGameRule(name.name(),rule).orElse(null);
                };
                return value==null?Reply.status(-9):Reply.value(value.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            }
            int type=world.stockWorldStateTypeId(row.dimensionType());
            if(type<0)return Reply.status(CalciteV1.UNSUPPORTED);
            long registry=CalciteV1.Handle.make(6,type,7).raw();
            return Reply.value(ByteBuffer.allocate(48).order(ByteOrder.LITTLE_ENDIAN).putLong(time)
                .putLong(row.dayLength()==0?0:Math.floorDiv(time,row.dayLength())).putLong(registry)
                .putInt(row.dayLength()).putInt(row.moonPhase()).putInt(difficulty).putInt(flags).putLong(0).array());
        }

        @Override public void finish(boolean success) {
            check();
            finished = true;
            if (!success) {
                if (playerLoan != null) playerLoan.finish(false);
                return;
            }
            try {
                var committed=List.copyOf(changes);
                if(committed.stream().anyMatch(c->c.id()==197))
                    world.deferPluginWeatherChanges(()->apply(committed));
                else apply(committed);
            } catch(IOException failure){throw new UncheckedIOException(failure);}
            if (playerLoan != null) playerLoan.finish(true);
        }
        private void apply(List<Change> committed)throws IOException{
                for (var change : committed) {
                    PreparedWorldBorder border;
                    try { border = world.border(change.dimension()); }
                    catch (IllegalArgumentException retired) { continue; }
                    if (border != change.owner()) continue;
                    switch (change.id()) {
                        case 191 -> border.setSize(change.a(), change.ticks());
                        case 192 -> border.setCenter(change.a(), change.b());
                        case 193 -> world.commitPluginWorldStateChange(()->border.setPvp(change.a() != 0));
                        case 194 -> world.commitPluginWorldStateChange(()->border.setSpawning(change.a() != 0));
                        case 195 -> world.commitPluginWorldStateChange(()->world.pluginDifficulty(change.dimension()).ifPresent(policy ->
                                border.setDifficulty(calcite.wire.PlayJoinPackets.Difficulty.values()[(int)change.a()],
                                        policy.hardcore(), policy.locked())));
                        case 196 -> world.commitPluginWorldStateChange(()->{
                            var clock=world.pluginClock(change.dimension());
                            if(clock.isPresent())clock.orElseThrow().set((int)change.a());
                        });
                        case 197 -> world.applyPluginWeather(change.dimension(),(int)change.a(),change.ticks());
                        default -> throw new AssertionError();
                    }
                }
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
