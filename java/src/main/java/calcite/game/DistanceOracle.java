package calcite.game;

// Port of upstream rig/distance.calx (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.game.ChunkDistanceManager.Holder;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.BooleanSupplier;

/** Framed deterministic observation of a real chunk-distance manager, without a world or client. */
public final class DistanceOracle {
    private static final int MAX_OPERATIONS = 8192, MAX_SOURCE_CHUNKS = 512, MAX_OUTPUT = 32 << 20;

    private DistanceOracle() {}

    public static byte[] run(Map<String,Object> input) throws IOException {
        if (!(input.get("ops") instanceof List<?> operations) || operations.size()>MAX_OPERATIONS)
            throw new IllegalArgumentException("distance requires a bounded `ops` array");
        var manager = new ChunkDistanceManager();
        var output = new BoundedOutput();
        var wire = new DataOutputStream(output);
        var players = new HashSet<Integer>();
        var sources = new HashSet<Long>();
        for (int i=0;i<operations.size();i++) {
            if (!(operations.get(i) instanceof List<?> list) || list.isEmpty() || !(list.getFirst() instanceof String name))
                throw new IllegalArgumentException("operation " + i + " must be a non-empty array named by a string");
            var op = new Operation(i,list);
            switch (name) {
                case "player" -> {
                    op.expect(3);
                    int player=op.integer(1);
                    players.add(player);
                    long chunk=op.chunk(2);
                    source(sources,chunk);
                    manager.addPlayer(chunk,player);
                }
                case "unplayer" -> {
                    op.expect(3);
                    int player=op.integer(1);
                    if (!players.contains(player)) throw op.invalid("no player " + player);
                    manager.removePlayer(op.chunk(2),player);
                }
                case "view" -> {
                    op.expect(1);
                    manager.viewDistance(op.integer(1));
                }
                case "simulation" -> {
                    op.expect(1);
                    manager.simulationDistance(op.integer(1));
                }
                case "ticket", "unticket" -> {
                    op.expect(4);
                    var type=op.ticketType(1);
                    var level=op.integer(2);
                    long chunk=op.chunk(3);
                    if (name.equals("ticket")) source(sources,chunk);
                    wire.writeBoolean(name.equals("ticket")
                            ? manager.addTicket(chunk,new Ticket(type,level)) : manager.removeTicket(chunk,type,level));
                }
                case "update", "promote" -> {
                    op.expect(0);
                    wire.writeBoolean(name.equals("update") ? manager.update() : manager.promote());
                }
                case "dispatch", "main", "unload" -> {
                    op.expect(1);
                    wire.writeInt(pump(op.integer(1),switch (name) {
                        case "dispatch" -> manager::dispatch;
                        case "main" -> manager::main;
                        default -> manager::unload;
                    }));
                }
                case "ready" -> {
                    op.expect(2);
                    wire.writeBoolean(manager.markEntityReady(op.chunk(1),false));
                }
                case "ready_first" -> {
                    op.expect(1);
                    int limit=op.integer(1), count=0;
                    for (long chunk:manager.activeChunks()) {
                        if (count>=limit) break;
                        if (manager.markEntityReady(chunk,false)) count++;
                    }
                    wire.writeInt(count);
                }
                case "drop" -> {
                    op.expect(0);
                    writeKeys(wire,manager.dropUnloaded());
                }
                case "nearby" -> {
                    op.expect(2);
                    wire.writeByte(manager.nearby(op.chunk(1)).ordinal());
                }
                case "spawn_count" -> {
                    op.expect(0);
                    wire.writeInt(manager.spawnCount());
                }
                case "brief","dump" -> {
                    op.expect(0);
                    dump(wire,manager,name.equals("dump"));
                }
                default -> throw op.invalid("no operation `" + name + "`");
            }
        }
        return output.toByteArray();
    }

    private static void source(HashSet<Long> seen,long chunk) {
        if (seen.add(chunk) && seen.size()>MAX_SOURCE_CHUNKS)
            throw new IllegalArgumentException("distance input exceeds distinct source chunk budget");
    }

    private static int pump(int most,BooleanSupplier run) {
        int result=0;
        while (result<most && run.getAsBoolean()) result++;
        return result;
    }

    private static void dump(DataOutputStream out,ChunkDistanceManager manager,boolean full) throws IOException {
        var active=manager.activeChunks();
        out.writeInt(active.size());
        for (long key:active) writeHolder(out,key,manager.holder(key));
        var pending=manager.pendingChunks();
        out.writeInt(pending.size());
        for (long key:pending) writeHolder(out,key,manager.pendingHolder(key));
        writeKeys(out,manager.droppingChunks());
        out.writeInt(manager.unloadCount());
        out.writeBoolean(manager.modified());
        writeKeys(out,manager.releasingChunks());
        out.writeBoolean(manager.sleeping());
        writeKeys(out,manager.executingChunks());
        out.writeInt(manager.queueTop());
        for (int level=0;level<ChunkDistanceManager.QUEUE_LEVELS;level++) {
            var queue=manager.queuedAt(level);
            if (queue.isEmpty()) continue;
            out.writeInt(level);
            writePairs(out,queue);
        }
        out.writeInt(-1);
        for (int count:manager.jobCounts()) out.writeInt(count);
        var tickets=manager.ticketChunks();
        out.writeInt(tickets.size());
        for (long chunk:tickets) {
            out.writeLong(chunk);
            var at=manager.ticketsAt(chunk);
            out.writeInt(at.size());
            for (var ticket:at) {
                out.writeByte(ticket.type().ordinal());
                out.writeInt(ticket.level());
                out.writeLong(ticket.ticksLeft());
            }
        }
        byte[] debug=manager.debug().getBytes(StandardCharsets.UTF_8);
        out.writeInt(debug.length);
        out.write(debug);
        if (!full) return;
        writePairs(out,manager.simulationLevels());
        writePairs(out,manager.spawnLevels());
        writePairs(out,manager.playerLevels());
        writePairs(out,manager.queueLevels());
        out.writeInt(manager.viewDistance());
        out.writeInt(manager.simulationDistance());
    }

    private static void writeHolder(DataOutputStream out,long chunk,Holder data) throws IOException {
        out.writeLong(chunk);
        out.writeInt(data.level());
        out.writeByte(data.readiness().ordinal());
        out.writeInt(data.waiting());
    }

    private static void writeKeys(DataOutputStream out,List<Long> chunks) throws IOException {
        out.writeInt(chunks.size());
        for (long key:chunks) out.writeLong(key);
    }
    private static void writePairs(DataOutputStream out,Map<Long,? extends Number> pairs) throws IOException {
        out.writeInt(pairs.size());
        for (var pair:pairs.entrySet()) {
            out.writeLong(pair.getKey());
            out.writeInt(pair.getValue().intValue());
        }
    }

    private record Operation(int index,List<?> list) {
        IllegalArgumentException invalid(String message) {
            return new IllegalArgumentException("operation " + index + ": " + message);
        }
        void expect(int n) {
            if (list.size()!=n+1) throw invalid("expected "+n+" arguments");
        }
        int integer(int ix) {
            Object raw=list.get(ix);
            if (raw instanceof Integer value) return value;
            if (raw instanceof Long value && value>=Integer.MIN_VALUE && value<=Integer.MAX_VALUE) return value.intValue();
            throw invalid("argument "+ix+" must be a 32-bit integer");
        }
        long chunk(int ix) { return ChunkDistanceManager.chunk(integer(ix),integer(ix+1)); }
        Type ticketType(int ix) {
            if (!(list.get(ix) instanceof String name)) throw invalid("ticket type must be a string");
            for (var type:Type.values())
                if (type.ordinal()<9 && type.name().toLowerCase(Locale.ROOT).equals(name)) return type;
            throw invalid("no ticket type `"+name+"`");
        }
    }

    private static final class BoundedOutput extends ByteArrayOutputStream {
        private void room(int added) {
            if (added>MAX_OUTPUT-count) throw new IllegalArgumentException("distance output exceeds byte budget");
        }
        @Override public synchronized void write(int b) { room(1); super.write(b); }
        @Override public synchronized void write(byte[] b,int off,int len) { room(len); super.write(b,off,len); }
    }
}
