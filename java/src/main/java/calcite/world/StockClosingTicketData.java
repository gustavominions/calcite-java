package calcite.world;

import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.util.*;

/** Exact current already-admitted forced/portal stop serialization.
 * This cannot restore tickets, add a holder or acquire a generation lease. */
final class StockClosingTicketData {
    record Rows(Set<Long> forced,Map<Long,Long> portals){}
    static String key(String dimension)throws IOException{
        String name=switch(dimension){
            case "minecraft:overworld" -> "overworld";
            case "minecraft:the_nether" -> "the_nether";
            case "minecraft:the_end" -> "the_end";
            default -> throw new IOException("unsupported closing ticket dimension");
        };
        return "dimensions/minecraft/"+name+"/data/minecraft/chunk_tickets.dat";
    }
    static CompoundTag canonical(WorldTimeFiles.Image image)throws IOException{
        if(image.bytes()==null||image.bytes().length>64*1024)throw new IOException("missing or oversized closing ticket source");
        var doc=WorldTimeFiles.document(image);byte[] raw=image.bytes();
        if(raw.length>=2&&(raw[0]&255)==31&&(raw[1]&255)==139)raw=AnvilCompression.GZIP.decompress(raw);
        if(raw.length>64*1024||!Arrays.equals(raw,NbtCodec.writeNamed(doc))||!doc.name().isEmpty()
                ||!(doc.tag() instanceof CompoundTag envelope)||!envelope.children().keySet().equals(Set.of("data","DataVersion"))
                ||!new IntTag(MinecraftProtocol.DATA_VERSION).equals(envelope.children().get("DataVersion"))
                ||!(envelope.children().get("data") instanceof CompoundTag data))
            throw new IOException("unsupported closing ticket envelope");
        rows(data);return data;
    }
    static Rows rows(CompoundTag data)throws IOException{
        var fields=data.children();
        if(!fields.keySet().equals(Set.of("tickets"))||!(fields.get("tickets") instanceof ListTag list)
                ||list.elementType()!=10||list.elements().isEmpty()||list.elements().size()>32)
            throw new IOException("unsupported closing ticket list");
        final int edge=29_999_984>>4;
        var forced=new HashSet<Long>();var portals=new HashMap<Long,Long>();var anchors=new HashSet<Long>();
        for(Tag t:list.elements()){
            if(!(t instanceof CompoundTag row)||!(row.children().get("type") instanceof StringTag type)
                    ||!(row.children().get("level") instanceof IntTag level)||!(row.children().get("chunk_pos") instanceof IntArrayTag at)
                    ||at.value().length!=2||Math.abs((long)at.value()[0])>=edge||Math.abs((long)at.value()[1])>=edge)
                throw new IOException("unsupported closing ticket row");
            long k=new ChunkPos(at.value()[0],at.value()[1]).pack();anchors.add(k);
            if(anchors.size()>16)throw new IOException("closing ticket anchors exceed exact scope");
            var f=row.children();Tag timer=f.get("ticks_left");
            if(type.value().equals("minecraft:forced")&&level.value()==31&&f.keySet().equals(Set.of("type","level","chunk_pos"))&&forced.add(k))continue;
            if(type.value().equals("minecraft:portal")&&level.value()==30&&
                    (timer==null?f.keySet().equals(Set.of("type","level","chunk_pos")):
                            f.keySet().equals(Set.of("type","level","chunk_pos","ticks_left"))
                                    &&timer instanceof LongTag n&&n.value()>0&&n.value()<=300)
                    &&portals.putIfAbsent(k,timer==null?0L:((LongTag)timer).value())==null)continue;
            throw new IOException("unsupported or duplicate closing ticket row");
        }
        return new Rows(Set.copyOf(forced),Map.copyOf(portals));
    }
}
