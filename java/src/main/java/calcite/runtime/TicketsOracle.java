package calcite.runtime;

import calcite.game.ChunkTickets;
import calcite.game.ChunkTickets.Type;
import calcite.game.ChunkTickets.Ticket;
import calcite.wire.NbtCodec;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Operation adapter for the upstream `tickets` oracle, v1. */
public final class TicketsOracle {
    private TicketsOracle(){}
    private static long key(int x,int z){return Integer.toUnsignedLong(x)|((long)z<<32);}
    private static int integer(List<?> v,int i){return Math.toIntExact(((Number)v.get(i)).longValue());}
    private static long key(List<?> v,int i){return Long.parseLong((String)v.get(i));}
    private static Type type(List<?> v,int i){return Type.valueOf(((String)v.get(i)).toUpperCase(Locale.ROOT));}
    private static void text(DataOutputStream stream,String s)throws IOException{
        byte[] b=s.getBytes(StandardCharsets.UTF_8);stream.writeInt(b.length);stream.write(b);
    }
    private static void dump(DataOutputStream out,ChunkTickets s)throws IOException{
        out.writeBoolean(s.hasTickets());out.writeBoolean(s.keepsDimensionActive());out.writeBoolean(s.dirty());
        for(boolean off:new boolean[]{false,true}){
            var chunks=s.chunks(off);out.writeInt(chunks.size());
            for(long key:chunks){var ts=s.tickets(key,off);out.writeLong(key);out.writeInt(ts.size());
                for(var t:ts){text(out,t.type().id());out.writeInt(t.level());out.writeLong(t.ticksLeft());}
            }
        }
        var forced=s.forcedChunks();out.writeInt(forced.size());for(long k:forced)out.writeLong(k);
    }
    public static byte[] run(Map<String,Object> input)throws IOException{
        var bytes=new ByteArrayOutputStream();var out=new DataOutputStream(bytes);
        ChunkTickets.Listener listener=(sim,chunk,level,decreased)->{
            try{out.writeByte(1);out.writeBoolean(sim);out.writeLong(chunk);out.writeInt(level);out.writeBoolean(decreased);}
            catch(IOException e){throw new UncheckedIOException(e);}
        };
        var store=new ChunkTickets(listener);
        for(Object raw:(List<?>)input.get("ops")){
            var op=(List<?>)raw;String name=(String)op.getFirst();var afterBytes=new ByteArrayOutputStream();var after=new DataOutputStream(afterBytes);
            switch(name){
                case "add" -> after.writeBoolean(store.add(key(op,1),new Ticket(type(op,2),integer(op,3))));
                case "remove" -> after.writeBoolean(store.remove(key(op,1),type(op,2),integer(op,3)));
                case "add_radius" -> store.add(key(integer(op,2),integer(op,3)),new Ticket(type(op,1),33-integer(op,4)));
                case "remove_radius" -> store.remove(key(integer(op,2),integer(op,3)),type(op,1),33-integer(op,4));
                case "forced" -> after.writeBoolean(store.force(key(integer(op,1),integer(op,2)),(boolean)op.get(3)));
                case "replace_level" -> store.replaceLevel(integer(op,1),type(op,2));
                case "purge" -> {var busy=new HashSet<Long>();for(Object k:(List<?>)op.get(1))busy.add(Long.parseLong((String)k));store.purge(k->!busy.contains(k));}
                case "deactivate" -> store.deactivate();
                case "activate" -> store.activate();
                case "level" -> after.writeInt(store.level(key(op,1),(boolean)op.get(2)));
                case "debug" -> text(after,store.debug(key(op,1),(boolean)op.get(2)));
                case "dump" -> dump(after,store);
                case "save" -> {
                    after.writeBoolean(store.dirty());
                    byte[] file=NbtCodec.writeNamed(new NbtCodec.Named("",store.pack()));
                    after.writeInt(file.length);after.write(file);store.markSaved();
                }
                case "load" -> {
                    var decoded=TicketSavedData.decode((String)op.get(1),listener);
                    after.writeInt(decoded.messages().size());for(String msg:decoded.messages())text(after,msg);
                    after.writeBoolean(decoded.present());store=decoded.data();
                }
                default -> throw new IllegalArgumentException("unknown ticket op: "+name);
            }
            out.writeByte(0);afterBytes.writeTo(out);
        }
        return bytes.toByteArray();
    }
}
