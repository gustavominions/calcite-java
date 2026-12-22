package calcite.world;

import calcite.wire.ConfigurationPackets;
import calcite.wire.MinecraftProtocol.State;
import calcite.wire.NbtCodec.*;
import calcite.wire.PacketReader;
import calcite.wire.PacketWriter;
import calcite.wire.PlayStatsPackets;
import calcite.wire.ProtocolException;
import java.util.*;

/** A custom block's displayed type is the stock block of its displayed default state, not a state ID. */
final class StockBlockTypes {
    private static final VanillaWorldRegistries STOCK=VanillaWorldRegistries.v26_4_1();
    private static final int BASE=STOCK.blockTypeCount();
    static final StockBlockTypes EMPTY=new StockBlockTypes(new int[0]);
    private final int[] types;
    private StockBlockTypes(int[] types){this.types=types;}

    /** Native registration appends one contiguous group of states per block in registration order. */
    static StockBlockTypes of(GeneratedBlockRegistry registry,int[] shown,List<Tag> defaults) {
        var rows=List.copyOf(defaults);
        if(rows.isEmpty()&&shown.length==0)return EMPTY;
        int[] types=new int[rows.size()];
        int base=STOCK.blockStates().size(),next=0;
        var names=new HashSet<String>();
        for(int i=0;i<rows.size();i++) {
            var tag=rows.get(i);int id=registry.names().decode(tag);
            if(id<base||!registry.names().encode(id).equals(tag))throw new IllegalArgumentException("invalid default state");
            String name=name(tag);
            if(!names.add(name))throw new IllegalArgumentException("duplicate block type "+name);
            int first=next;
            while(next<shown.length&&name(registry.names().encode(base+next)).equals(name)) {
                if(shown[next++]<0)throw new IllegalArgumentException("missing approved state for "+name);
            }
            if(id<base+first||id>=base+next)throw new IllegalArgumentException("invalid block type registry order");
            types[i]=STOCK.blockType(shown[id-base]);
        }
        if(next!=shown.length)throw new IllegalArgumentException("incomplete block type registry");
        return new StockBlockTypes(types);
    }
    private static String name(Tag name){return ((StringTag)(name instanceof CompoundTag c?c.children().get("id"):name)).value();}
    int eventId(int server)throws ProtocolException {
        if(server<0||server>=BASE+types.length)throw new ProtocolException("unknown block event type "+server);
        return server<BASE?server:types[server-BASE];
    }
    static byte[] tags(State phase,byte[] packet,boolean displayed,boolean fallback)throws ProtocolException {
        if(!displayed&&!fallback)return packet;
        boolean changed=false;
        var groups=new ArrayList<ConfigurationPackets.RegistryTags>();
        for(var group:ConfigurationPackets.readTags(phase,packet)) {
            if(!group.registry().equals("minecraft:block")){groups.add(group);continue;}
            var tags=new ArrayList<ConfigurationPackets.TagIds>();
            for(var tag:group.tags()) {
                var kept=new ArrayList<Integer>();var seen=fallback?new HashSet<Integer>():null;
                for(int id:tag.ids()) {
                    if(id>=BASE) {
                        if(displayed)continue;
                        throw new ProtocolException("unknown block tag ID "+id);
                    }
                    if(seen==null||seen.add(id))kept.add(id);
                }
                changed|=kept.size()!=tag.ids().size();
                tags.add(new ConfigurationPackets.TagIds(tag.name(),kept));
            }
            groups.add(new ConfigurationPackets.RegistryTags(group.registry(),tags));
        }
        return changed?ConfigurationPackets.writeTags(phase,groups):packet;
    }
    static byte[] stats(byte[] packet,int packetId,PacketReader r)throws ProtocolException {
        int n=r.count(Math.min(PlayStatsPackets.MAX_STATS,r.remaining()/3)),kept=0;
        var rows=new PacketWriter(packet.length);
        for(int i=0;i<n;i++) {
            int kind=r.varInt(),id=r.varInt(),value=r.varInt();
            if(kind==PlayStatsPackets.Kind.MINED.wireId()&&Integer.compareUnsigned(id,BASE)>=0)continue;
            rows.varInt(kind).varInt(id).varInt(value);kept++;
        }
        return n==kept?packet:new PacketWriter(rows.size()+6).varInt(packetId).varInt(kept)
                .raw(rows.toByteArray()).raw(r.bytes(r.remaining())).toByteArray();
    }
}
