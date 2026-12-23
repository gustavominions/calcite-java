package calcite.runtime;

import calcite.game.ChunkTickets;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.game.ChunkDistanceManager;
import calcite.wire.NbtCodec.*;
import calcite.world.ChunkPos;
import calcite.world.SavedWorldStart;
import java.io.IOException;
import java.util.*;

/**
 * Bounded SNBT reader for saved chunk-ticket roots. Implements the subset accepted by the ticket
 * schema (including numeric coercions, typed arrays and heterogeneous lists); not a general
 * command parser. Errors for a partial codec result are accumulated newest first.
 */
final class TicketSavedData {
    record Decoded(ChunkTickets data,boolean present,List<String> messages){}
    record Seq(char type,List<Object> items){}
    private static final String PREFIX="Failed to parse saved data for 'SavedDataType[minecraft:chunk_tickets]': ";
    record Restored(ChunkPos position,Ticket ticket) {}
    record StockTickets(List<Restored> tickets,int skipped) {}

    /** The stock persistent tickets from an already decoded saved-data envelope. */
    static StockTickets stockTickets(CompoundTag data)throws IOException {
        final int worldEdgeChunk=29_999_984>>4;
        var entries=data.children().get("tickets");
        if(entries==null)return new StockTickets(List.of(),0);
        if(!(entries instanceof ListTag list))return new StockTickets(List.of(),1);
        var deactivated=new ChunkTickets((simulation,chunk,level,decreased)->{});
        var unique=new HashSet<Long>();
        int skipped=0;
        for(var entry:list.elements()){
            if(!(entry instanceof CompoundTag ticket)){skipped++;continue;}
            var fields=ticket.children();
            if(!(fields.get("type") instanceof StringTag name)||
                    !(fields.get("level") instanceof IntTag level)||
                    !(fields.get("chunk_pos") instanceof IntArrayTag array)){
                skipped++;continue;
            }
            var kind=switch(name.value()){
                case "forced","minecraft:forced" -> Type.FORCED;
                case "portal","minecraft:portal" -> Type.PORTAL;
                default -> null;
            };
            int expected=kind==Type.PORTAL?ChunkDistanceManager.FULL_LEVEL-3:ChunkDistanceManager.ENTITY_LEVEL;
            if(kind==null||level.value()!=expected){skipped++;continue;}
            long left=0;
            if(kind==Type.PORTAL&&fields.containsKey("ticks_left")){
                left=switch(fields.get("ticks_left")){
                    case ByteTag n -> n.value();
                    case ShortTag n -> n.value();
                    case IntTag n -> n.value();
                    case LongTag n -> n.value();
                    default -> -1;
                };
                if(left<0||left>kind.timeout){skipped++;continue;}
            }
            var coordinates=array.value();
            if(coordinates.length!=2||Math.abs((long)coordinates[0])>=worldEdgeChunk||Math.abs((long)coordinates[1])>=worldEdgeChunk){
                skipped++;continue;
            }
            long packed=new ChunkPos(coordinates[0],coordinates[1]).pack();
            unique.add(packed);
            if(unique.size()>256)throw new IOException("too many saved ticket anchors for this stock runtime");
            var restored=new Ticket(kind,level.value(),left);
            var at=deactivated.tickets(packed,true);
            if(kind==Type.FORCED&&at.stream().anyMatch(existing->existing.type()==kind))continue;
            if(at.size()>=16){skipped++;continue;}
            deactivated.restore(packed,restored);
        }
        return new StockTickets(deactivated.chunks(true).stream().flatMap(key->deactivated.tickets(key,true).stream()
                .map(ticket->new Restored(ChunkPos.unpack(key),ticket))).toList(),skipped);
    }

    /** Unrecognized or duplicate saved records make the existing file read-only. */
    static Optional<SavedWorldStart.StockTicketSave> portalSave(SavedWorldStart.StockTicketInput source,StockTickets loaded) {
        if(source.writable().isEmpty()||loaded.skipped()!=0)return Optional.empty();
        var records=source.data().children().get("tickets");
        if(records==null)return loaded.tickets().isEmpty()?source.writable():Optional.empty();
        if(!(records instanceof ListTag rows)||rows.elements().size()!=loaded.tickets().size())return Optional.empty();
        var portals=new HashSet<Long>();
        for(var saved:loaded.tickets()){
            if(saved.ticket().type()==Type.PORTAL&&!portals.add(saved.position().pack()))return Optional.empty();
        }
        return source.writable();
    }

    private static final class Reader{
        final String text;int p,nodes;
        Reader(String text){this.text=text;if(text.length()>8_388_608)throw new IllegalArgumentException("SNBT too large");}
        char ch(){space();return p<text.length()?text.charAt(p):0;}
        void space(){while(p<text.length()&&Character.isWhitespace(text.charAt(p)))p++;}
        void eat(char c){if(ch()!=c)throw new IllegalArgumentException("expected "+c+" at "+p);p++;}
        String token(boolean key){
            char c=ch();
            if(c=='"'||c=='\''){
                p++;var s=new StringBuilder();
                while(p<text.length()){char v=text.charAt(p++);if(v==c)return s.toString();
                    if(v=='\\'){if(p==text.length())break;v=text.charAt(p++);}
                    s.append(v);}
                throw new IllegalArgumentException("unterminated SNBT string");
            }
            int start=p;while(p<text.length()){
                char v=text.charAt(p);if(Character.isWhitespace(v)||v==','||v==']'||v=='}'||(key&&v==':'))break;p++;
            }if(start==p)throw new IllegalArgumentException("missing SNBT value at "+p);return text.substring(start,p);
        }
        Object value(int depth){
            if(depth>64||++nodes>100000)throw new IllegalArgumentException("SNBT exceeds parser budget");
            char c=ch();
            if(c=='{'){p++;var m=new TreeMap<String,Object>();if(ch()!='}')for(;;){
                String k=token(true);eat(':');m.put(k,value(depth+1));if(ch()!=',')break;p++;
            }eat('}');return m;}
            if(c=='['){p++;char t=0;if(p+1<text.length()&&"BIL".indexOf(text.charAt(p))>=0&&text.charAt(p+1)==';'){t=text.charAt(p);p+=2;}
                var v=new ArrayList<Object>();if(ch()!=']')for(;;){v.add(value(depth+1));if(ch()!=',')break;p++;}
                eat(']');return new Seq(t,v);}
            String raw=token(false);if(c=='"'||c=='\'')return raw;
            if(raw.equalsIgnoreCase("true"))return Byte.valueOf((byte)1);
            if(raw.equalsIgnoreCase("false"))return Byte.valueOf((byte)0);
            char suffix=Character.toLowerCase(raw.charAt(raw.length()-1));String digits=raw.substring(0,raw.length()-1);
            try{
                switch(suffix){case 'b':return Byte.valueOf(digits);case 's':return Short.valueOf(digits);case 'l':return Long.valueOf(digits);
                    case 'f':return Float.valueOf(digits);case 'd':return Double.valueOf(digits);default:break;}
                try{return Integer.valueOf(raw);}catch(NumberFormatException ex){return Double.valueOf(raw);}
            }catch(NumberFormatException ex){return raw;}
        }
    }
    static Decoded decode(String source,ChunkTickets.Listener listener){
        var r=new Reader(source);Object root=r.value(0);if(r.ch()!=0||!(root instanceof Map<?,?> m))throw new IllegalArgumentException("expected SNBT compound root");
        var s=new ChunkTickets(listener);Object data=m.get("data");
        if(!(data instanceof Map<?,?> fields))return new Decoded(s,false,List.of(PREFIX+"Not a map: "+show(data)));
        if(!fields.containsKey("tickets"))return new Decoded(s,true,List.of());
        var list=fields.get("tickets");if(!(list instanceof Seq entries))return new Decoded(s,true,List.of(PREFIX+"Not a list: "+show(list)));
        var errors=new ArrayList<String>();for(Object item:entries.items)read(s,item,errors);
        return new Decoded(s,true,errors.isEmpty()?List.of():List.of(PREFIX+String.join("; ",errors.reversed())));
    }
    private static String quote(String s){
        char q=s.indexOf('"')>=0&&(s.indexOf('\'')<0||s.indexOf('"')<s.indexOf('\''))?'\'':'"';
        return q+s.replace("\\","\\\\").replace(""+q,"\\"+q)+q;
    }
    private static String show(Object val){
        if(val==null)return "null";if(val instanceof String s)return quote(s);
        if(val instanceof Number n){
            String suffix=n instanceof Byte?"b":n instanceof Short?"s":n instanceof Long?"L":n instanceof Float?"f":n instanceof Double?"d":"";
            return n+suffix;
        }
        if(val instanceof Seq seq){
            var join=new StringJoiner(",",seq.type==0?"[":"["+seq.type+";","]");
            for(Object item:seq.items){String s=show(item);join.add(seq.type=='B'?s.toUpperCase(Locale.ROOT):s);}return join.toString();
        }
        var join=new StringJoiner(",","{","}");for(var e:((Map<?,?>)val).entrySet()){
            String k=(String)e.getKey();join.add((k.matches("[a-zA-Z0-9._+-]+")?k:quote(k))+":"+show(e.getValue()));}
        return join.toString();
    }
    private static String noKey(String key,Object item){return "No key "+key+" in MapLike["+show(item)+"]";}
    private static Type resolve(Object name){
        if(!(name instanceof String s))throw new IllegalArgumentException("Not a string");
        int colon=s.indexOf(':');String ns=colon<=0?"minecraft":s.substring(0,colon),path=colon<0?s:s.substring(colon+1);
        String id=ns+":"+path;
        if(!ns.matches("[a-z0-9_.-]+")||ns.equals(".."))
            throw new IllegalArgumentException("Not a valid resource location: "+s+" Non [a-z0-9_.-] character in namespace of identifier: "+id);
        if(!path.matches("[a-z0-9/._-]*"))
            throw new IllegalArgumentException("Not a valid resource location: "+s+" Non [a-z0-9/._-] character in path of location: "+id);
        for(Type t:Type.values())if(t.id().startsWith("minecraft:")&&t.id().equals(id))return t;
        throw new IllegalArgumentException("Unknown registry key in ResourceKey[minecraft:root / minecraft:ticket_type]: "+id);
    }
    private static void read(ChunkTickets s,Object obj,List<String> errors){
        if(!(obj instanceof Map<?,?> m)){errors.add("Not a map: "+show(obj));return;}
        if(!m.containsKey("chunk_pos")){errors.add(noKey("chunk_pos",obj));return;}
        Object pos=m.get("chunk_pos");if(!(pos instanceof Seq a)){errors.add("Not a list");return;}
        if(!a.items.stream().allMatch(Number.class::isInstance)){errors.add("Some elements are not ints: "+show(a));return;}
        String posProblem=a.items.size()!=2?"Input is not a list of 2 ints":null;
        if(a.items.size()<2){errors.add(posProblem);return;}
        int x=((Number)a.items.get(0)).intValue(),z=((Number)a.items.get(1)).intValue();
        var problems=new ArrayList<String>();Type type=null;
        if(!m.containsKey("type"))problems.add(noKey("type",obj));
        else try{type=resolve(m.get("type"));}catch(IllegalArgumentException ex){problems.add(ex.getMessage());}
        int level=0;
        if(!m.containsKey("level"))problems.add(noKey("level",obj));
        else if(m.get("level") instanceof Number n){level=n.intValue();if(level<0)problems.add("Value must be non-negative: "+level);}
        else problems.add("Not a number");
        boolean read=problems.isEmpty();long left=0;
        if(m.containsKey("ticks_left")){
            if(m.get("ticks_left") instanceof Number n)left=n.longValue();else problems.add("Not a number");
        }
        if(read)s.restore(Integer.toUnsignedLong(x)|((long)z<<32),new Ticket(type,level,left));
        if(!problems.isEmpty()){
            String msg=String.join("; ",problems.reversed());errors.add(posProblem==null?msg:posProblem+"; "+msg);
        }else if(posProblem!=null)errors.add(posProblem);
    }
}
