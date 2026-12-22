package calcite.plugin;

import calcite.runtime.PreparedCohortService;
import calcite.wire.NbtCodec;
import calcite.wire.PlayJoinPackets;
import calcite.world.StockItemData;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import calcite.wire.ScalarItemStacks;
import calcite.wire.PacketWriter;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

/** Player control proposals are applied by the live player owner after a successful callback. */
public final class CalciteV1PlayerControls implements CalciteV1HostServices.Factory {
    // Reserve the upper generation bit for event snapshots.
    private static final AtomicLong INVENTORY_SERIAL = new AtomicLong();
    private static final long INVENTORY_LIMIT = 0x007f_ffff_ffff_ffffL;
    private final Supplier<PreparedCohortService.PluginPlayers> owners;
    public CalciteV1PlayerControls(Supplier<PreparedCohortService.PluginPlayers> owners) {
        this.owners = Objects.requireNonNull(owners);
    }

    @Override public CalciteV1HostServices.Loan begin(String plugin, CalciteV1.Invocation invocation,
            CalciteV1WorldView worlds, CalciteV1PlayerView players, CalciteV1AdmissionView admission) {
        return new Loan(invocation, worlds, players, admission);
    }

    private interface Change { void apply(PreparedCohortService.PluginPlayers sink) throws IOException; }
    private final class Loan implements CalciteV1HostServices.Loan {
        private final Thread thread = Thread.currentThread();
        private final CalciteV1.Invocation invocation;
        private final CalciteV1WorldView worlds;
        private int entityOrders, bookBytes;
        private final CalciteV1PlayerView players;
        private final CalciteV1AdmissionView admission;
        private final Map<UUID, PlayJoinPackets.Abilities> projected = new HashMap<>();
        private final Map<UUID, Integer> modes = new HashMap<>();
        private final List<Change> changes = new ArrayList<>();
        private final Map<Long, Long> inventoryHandles = new HashMap<>();
        private final Map<Long, List<Optional<calcite.wire.ScalarItemStacks.Stack>>> inventories = new HashMap<>();
        private record InventoryLease(PreparedCohortService.PluginPlayers owner,PreparedCohortService.PluginInventoryWriter writer){}
        private final Map<Long,InventoryLease> inventoryWriters=new HashMap<>();
        private final Map<Long,Map<Integer,Optional<ScalarItemStacks.Stack>>> inventoryChanges=new LinkedHashMap<>();
        private int inventoryBytes;
        private boolean done;
        Loan(CalciteV1.Invocation invocation, CalciteV1WorldView worlds, CalciteV1PlayerView players, CalciteV1AdmissionView admission) {
            this.worlds=worlds; this.invocation = invocation; this.players = players; this.admission = admission;
        }
        private void check() {
            if (done || Thread.currentThread() != thread) throw new IllegalStateException("player control loan expired");
        }

        @Override public Reply invoke(int id, List<Argument> args) {
            check();
            if(id==44)return entityVelocity(args);
            if (id == 37 || id >= 68 && id <= 70) return inventory(id, args);
            if (id != 34 && id != 145 && id != 146 && id != 164 && id != 177 && id != 188 && id != 189) return Reply.status(CalciteV1.UNSUPPORTED);
            float heal = id == 164 ? args.get(1).f32() : 0;
            if (id == 164 && (!(heal >= 0) || !Float.isFinite(heal))) return Reply.status(-1);
            int food = id == 188 ? (int)args.get(1).bits() : 0;
            float saturation = id == 188 ? args.get(2).f32() : 0;
            if (id == 188 && (food < 0 || food > 20 || !(saturation >= 0 && saturation <= food)))
                return Reply.status(-1);
            byte[] book = id == 189 ? args.get(1).bytes() : null;
            if (book != null && book.length > CalciteV1Books.MAX) return Reply.status(-1);
            int scope = invocation.token().scope();
            if (scope != CalciteV1.Scope.REGION.code() || players == null || admission == null)
                return Reply.status(CalciteV1.WRONG_PHASE);
            var player = players.session(scope, args.getFirst().bits());
            if (player == null || player.departing()) return Reply.status(-3);
            if (!admission.owns(player)) return Reply.status(-11);
            var sink = owners.get();
            if (sink == null) return Reply.status(CalciteV1.UNSUPPORTED);
            UUID uuid = player.identity().uuid();
            if (id == 189) {
                var target=sink.book(uuid).orElse(null);
                if(target==null)return Reply.status(CalciteV1.UNSUPPORTED);
                var read=CalciteV1Books.read(book);
                if(read.status()!=0)return Reply.status(read.status());
                if(orderBytes()>(8<<20)-256-read.charge())return Reply.status(-15);
                bookBytes+=read.charge();
                changes.add(live->{if(live==sink)target.open(read.book());});
                return Reply.status(0);
            }
            if (id == 164) {
                if (sink.healing(uuid).isEmpty()) return Reply.status(CalciteV1.UNSUPPORTED);
                if (orderBytes() > 8 * 1024 * 1024 - 256) return Reply.status(-15);
                changes.add(owner -> owner.healing(uuid).ifPresent(target->target.heal(heal)));
                return Reply.status(0);
            }
            if (id == 177) {
                if (!(sink instanceof PreparedCohortService.PluginExperiencePlayers xp) || !xp.hasExperienceOwner(uuid))
                    return Reply.status(CalciteV1.UNSUPPORTED);
                if (orderBytes() > 8 * 1024 * 1024 - 256) return Reply.status(-15);
                int points=(int)args.get(1).bits();
                changes.add(owner -> ((PreparedCohortService.PluginExperiencePlayers)owner).experience(uuid,points));
                return Reply.status(0);
            }
            if (id == 188) {
                if (!(sink instanceof PreparedCohortService.PluginFoodPlayers) || player.food() < 0)
                    return Reply.status(CalciteV1.UNSUPPORTED);
                if (orderBytes() > 8 * 1024 * 1024 - 256) return Reply.status(-15);
                changes.add(owner -> ((PreparedCohortService.PluginFoodPlayers)owner).food(uuid,food,saturation));
                return Reply.status(0);
            }
            var state = projected.get(uuid);
            if (state == null) state = sink.abilities(uuid).orElse(null);
            if (state == null) return Reply.status(-3);
            if (id == 145) {
                int flags = (state.invulnerable() ? 1 : 0) | (state.flying() ? 2 : 0)
                        | (state.mayFly() ? 4 : 0) | (state.instantBuild() ? 8 : 0);
                return Reply.value(ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN).putInt(flags)
                        .putFloat(state.flyingSpeed()).putFloat(state.walkingSpeed()).array());
            }
            if (changes.size()-entityOrders >= 1024 || orderBytes() > 8 * 1024 * 1024 - 256) return Reply.status(-15);
            if (id == 34) {
                int mode = (int) args.get(1).bits();
                if (mode < 0 || mode > 3) return Reply.status(-1);
                if (modes.getOrDefault(uuid, player.gameMode()) == mode) return Reply.status(0);
                var next = PlayJoinPackets.GameMode.values()[mode];
                var standard = PlayJoinPackets.Abilities.of(next);
                boolean flying = standard.flying() || next == PlayJoinPackets.GameMode.CREATIVE && state.flying();
                projected.put(uuid, new PlayJoinPackets.Abilities(standard.invulnerable(), flying, standard.mayFly(),
                        standard.instantBuild(), state.flyingSpeed(), state.walkingSpeed()));
                modes.put(uuid, mode);
                changes.add(owner -> owner.mode(uuid,next));
            } else {
                var data = args.get(1).layout();
                int flags = data.getInt(); float fly = data.getFloat(), walk = data.getFloat();
                if ((flags & ~15) != 0 || (flags & 6) == 2 || !(fly >= 0 && fly <= 1) || !(walk >= 0 && walk <= 1))
                    return Reply.status(-1);
                var next = new PlayJoinPackets.Abilities((flags & 1) != 0, (flags & 2) != 0, (flags & 4) != 0,
                        (flags & 8) != 0, fly, walk);
                // The stock owner currently supports flight changes without changing build or damage rules.
                if (next.invulnerable() != state.invulnerable() || next.instantBuild() != state.instantBuild()
                        || Float.compare(next.walkingSpeed(), state.walkingSpeed()) != 0)
                    return Reply.status(CalciteV1.UNSUPPORTED);
                projected.put(uuid, next);
                changes.add(owner -> {
                    if (!owner.abilities(uuid,next)) throw new IllegalStateException("staged player abilities rejected");
                });
            }
            return Reply.status(0);
        }

        private int orderBytes(){return changes.size()*256+entityOrders*40+bookBytes+inventoryBytes;}

        private Reply entityVelocity(List<Argument> args) {
            int scope=invocation.token().scope();
            if(scope!=CalciteV1.Scope.REGION.code()||admission==null||admission.region()==null)return Reply.status(CalciteV1.WRONG_PHASE);
            if(players==null||!players.hasEntities()||!players.available(scope))return Reply.status(CalciteV1.UNSUPPORTED);
            long raw=args.getFirst().bits();
            var loan=players.entity(raw);
            if(loan==null||loan.snapshot().entity()!=raw)return Reply.status(-3);
            if(!admission.owns(loan))return Reply.status(-11);
            if(!CalciteV1PlayerView.playerEntityHandle(new CalciteV1.Handle(raw)))return Reply.status(CalciteV1.UNSUPPORTED);
            var player=players.session(scope,CalciteV1AdmissionView.kindOf(raw,CalciteV1PlayerView.PLAYER_KIND));
            if(player==null||player.departing()||!player.identity().uuid().equals(loan.snapshot().uuid()))return Reply.status(-3);
            if(!admission.owns(player))return Reply.status(-11);
            var buf=args.get(1).layout();var v=new calcite.game.Vec3(buf.getDouble(),buf.getDouble(),buf.getDouble());
            if(!(Math.abs(v.x())<=10&&Math.abs(v.y())<=10&&Math.abs(v.z())<=10))return Reply.status(-1);
            var sink=owners.get();
            if(sink==null||worlds==null||!worlds.directoryAvailable())return Reply.status(CalciteV1.UNSUPPORTED);
            String dimension=worlds.publishedName(new CalciteV1.Handle(player.world()));
            if(dimension==null)return Reply.status(-3);
            var subject=sink.velocity(player.identity().uuid(),dimension,(x,z)->admission.region().ownsPoint(player.world(),x,z)).orElse(null);
            if(subject==null)return Reply.status(CalciteV1.UNSUPPORTED);
            if(orderBytes()>8*1024*1024-(256+40))return Reply.status(-15);
            changes.add(live->{if(live==sink)subject.set(v);});
            entityOrders++;return Reply.status(0);
        }

        private Reply inventory(int id, List<Argument> args) {
            long raw = args.getFirst().bits();
            if (id == 37) {
                if (invocation.token().scope() != CalciteV1.Scope.REGION.code() || players == null || admission == null)
                    return Reply.status(CalciteV1.WRONG_PHASE);
                var player = players.session(CalciteV1.Scope.REGION.code(), raw);
                if (player == null || player.departing()) return Reply.status(-3);
                if (!admission.owns(player)) return Reply.status(-11);
                Long existing = inventoryHandles.get(raw);
                if (existing != null) return Reply.word(existing, 8);
                var sink = owners.get();
                if (sink == null) return Reply.status(CalciteV1.UNSUPPORTED);
                var slots = sink.inventory(player.identity().uuid()).orElse(null);
                if (slots == null) return Reply.status(-3);
                if (slots.size() != 41) return Reply.status(-19);
                long serial = INVENTORY_SERIAL.updateAndGet(n -> n >= INVENTORY_LIMIT ? n : n + 1);
                if (serial >= INVENTORY_LIMIT) return Reply.status(-15);
                long handle = CalciteV1.Handle.make(5, serial, (int) (serial >>> 32)).raw();
                inventoryHandles.put(raw, handle);
                inventories.put(handle, new ArrayList<>(slots));
                sink.inventoryWriter(player.identity().uuid()).ifPresent(w->inventoryWriters.put(handle,new InventoryLease(sink,w)));
                return Reply.word(handle, 8);
            }
            var slots = inventories.get(raw);
            if (slots == null) return Reply.status(-3);
            if (id == 68) return Reply.status(slots.size());
            long slot = args.get(1).bits();
            if (slot >= slots.size()) return Reply.status(-1);
            if (id == 70) {
                if(!inventoryWriters.containsKey(raw))return Reply.status(CalciteV1.UNSUPPORTED);
                byte[] bytes=args.get(2).bytes();
                ScalarItemStacks.Stack stack=null;
                if(bytes.length!=0){
                    NbtCodec.Tag tag;
                    try{tag=NbtCodec.readNetwork(bytes,NbtCodec.DEFAULT_LIMITS,2_097_152);}
                    catch(IOException invalid){return Reply.status(-14);}
                    if(!(tag instanceof NbtCodec.CompoundTag compound))return Reply.status(-1);
                    var item=StockItemData.fromSavedPlay(compound);
                    if(item.status()==StockItemData.Read.DecodedStatus.UNSUPPORTED)return Reply.status(CalciteV1.UNSUPPORTED);
                    if(item.status()!=StockItemData.Read.DecodedStatus.OK||item.stack()==null)return Reply.status(-1);
                    stack=item.stack();
                    try{calcite.runtime.StockPlayerSlots.ordinary(stack);}
                    catch(IOException unsupported){return Reply.status(CalciteV1.UNSUPPORTED);}
                    try{
                        var saved=StockItemData.toSavedPlay(stack);if(saved==null)return Reply.status(-1);
                        // Reserve the two containing save levels as the native host does.
                        var lim=NbtCodec.DEFAULT_LIMITS;
                        NbtCodec.readNetwork(NbtCodec.writeNetwork(saved),new NbtCodec.Limits(lim.depth()-2,lim.tags(),lim.bytes(),lim.collectionLength()),Long.MAX_VALUE);
                        ScalarItemStacks.builtin().stockMapCodec().write(new PacketWriter(),stack);
                    }catch(IOException invalid){return Reply.status(-1);}
                }
                if(bytes.length>(8<<20)-orderBytes()-256)return Reply.status(-15);
                inventoryBytes+=256+bytes.length;
                var change=Optional.ofNullable(stack);
                inventoryChanges.computeIfAbsent(raw,k->new LinkedHashMap<>()).put((int)slot,change);
                slots.set((int)slot,change);
                return Reply.status(0);
            }
            var stack = slots.get((int) slot).orElse(null);
            if (stack == null) return Reply.value(new byte[0]);
            try {
                var saved = StockItemData.toSavedPlay(stack);
                return saved == null ? Reply.status(-19) : Reply.value(NbtCodec.writeNetwork(saved));
            } catch (IOException invalid) { return Reply.status(-19); }
        }

        @Override public void finish(boolean success) {
            check(); done = true;
            if (!success) return;
            var sink = owners.get();
            if (sink == null && (!changes.isEmpty()||!inventoryChanges.isEmpty())) throw new IllegalStateException("player owner retired");
            try {
                for (var change : changes) change.apply(sink);
                for(var change:inventoryChanges.entrySet()){
                    var lease=inventoryWriters.get(change.getKey());
                    if(lease.owner()==sink)lease.writer().apply(change.getValue());
                }
            } catch (IOException e) { throw new UncheckedIOException(e); }
        }
        @Override public void close() {
            done = true; changes.clear(); projected.clear(); modes.clear(); inventoryHandles.clear(); inventories.clear();inventoryWriters.clear();inventoryChanges.clear();
        }
    }
}
