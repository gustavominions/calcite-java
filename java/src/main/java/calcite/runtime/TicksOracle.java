package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.BlockPos.ChunkPos;
import calcite.game.ScheduledBlockTicks;
import calcite.game.ScheduledBlockTicks.Saved;
import calcite.game.ScheduledBlockTicks.Tick;
import java.io.*;
import java.util.*;

/** Public v1 rig adapter for the ticks probe: big-endian condensed observation stream. */
public final class TicksOracle {
    private TicksOracle(){}
    private static List<?> list(Object o){
        if(o instanceof List<?> values)return values;
        throw new IllegalArgumentException("expected array");
    }
    private static int integer(List<?> op,int i) {
        Object o=op.get(i);
        if(o instanceof Integer n)return n;
        if(o instanceof Long n)return Math.toIntExact(n);
        throw new IllegalArgumentException("expected 32-bit integer");
    }
    private static long longAt(List<?> op,int i){return Long.parseLong((String)op.get(i));}
    private static int priority(List<?> op,int i){return Math.clamp(integer(op,i),-3,3);}
    private static int kind(List<?> op,int i){int k=integer(op,i);if(k<0||k>127)throw new IllegalArgumentException("a kind is 0 to 127");return k;}
    private static BlockPos pos(List<?> op,int i){return new BlockPos(integer(op,i),integer(op,i+1),integer(op,i+2));}
    private static ChunkPos chunk(List<?> op,int i){return new ChunkPos(integer(op,i),integer(op,i+1));}
    private static void emit(DataOutputStream out,int kind,BlockPos pos)throws IOException{
        out.writeInt(kind);out.writeInt(pos.x());out.writeInt(pos.y());out.writeInt(pos.z());
    }
    private static void size(List<?> op,int n){if(op.size()!=n+1)throw new IllegalArgumentException("bad tick operation arity");}
    public static byte[] run(Map<String,Object> input){
        var level=new ScheduledBlockTicks();
        var loaded=new LinkedHashSet<ChunkPos>();
        var bytes=new ByteArrayOutputStream();var out=new DataOutputStream(bytes);
        try{
            for(var raw:list(input.get("ops"))){
                var op=list(raw);var name=(String)op.getFirst();
                switch(name){
                    case "add" -> {
                        size(op,3);var c=chunk(op,1);
                        var saved=new ArrayList<Saved>();
                        if(op.get(3)!=null)for(var entry:list(op.get(3))){
                            var t=list(entry);if(t.size()!=6)throw new IllegalArgumentException("bad saved tick");
                            saved.add(new Saved(kind(t,0),pos(t,1),integer(t,4),priority(t,5)));
                        }
                        loaded.remove(c);loaded.add(c);
                        level.register(c,saved);
                    }
                    case "remove" -> {
                        size(op,2);var c=chunk(op,1);loaded.remove(c);level.unload(c,0);
                    }
                    case "schedule" -> {
                        size(op,7);level.schedule(new Tick(kind(op,1),pos(op,2),longAt(op,5),priority(op,6),longAt(op,7)));
                    }
                    case "unpack" -> {
                        size(op,3);var c=chunk(op,1);if(!level.loaded(c))throw new IllegalArgumentException("chunk not loaded");
                        level.unpack(c,longAt(op,3));
                    }
                    case "pack" -> {
                        size(op,3);var saved=level.save(chunk(op,1),longAt(op,3)).orElseThrow();out.writeInt(saved.size());
                        for(Saved t:saved){emit(out,t.kind(),t.position());out.writeInt(t.delay());out.writeInt(t.priority());}
                    }
                    case "has" -> {size(op,4);out.writeBoolean(level.has(kind(op,1),pos(op,2)));}
                    case "count" -> {size(op,0);out.writeInt((int)level.count());}
                    case "tick" -> {
                        size(op,3);var active=new HashSet<ChunkPos>();
                        for(var value:list(op.get(3)))active.add(chunk(list(value),0));
                        var ran=level.collect(longAt(op,1),Math.max(0,integer(op,2)),active);out.writeInt(ran.size());
                        for(var r:ran)emit(out,r.tick().kind(),r.tick().position());
                    }
                    case "dump" -> {
                        size(op,0);var times=level.nextTicks();out.writeInt(times.size());
                        for(var e:times){out.writeLong(e.getKey());out.writeLong(e.getValue());}
                        out.writeInt(loaded.size());
                        for(var c:loaded){
                            out.writeLong(c.pack());var q=level.scheduled(c);out.writeInt(q.size());
                            for(Tick t:q){emit(out,t.kind(),t.position());out.writeLong(t.trigger());out.writeInt(t.priority());out.writeLong(t.order());}
                            out.writeInt(level.count(c));
                        }
                    }
                    default -> throw new IllegalArgumentException("unexpected tick operation: "+name);
                }
            }
        }catch(IOException e){throw new UncheckedIOException(e);}
        return bytes.toByteArray();
    }
}
