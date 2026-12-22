package calcite.world;

import calcite.wire.ConfigurationPackets;
import calcite.wire.NbtCodec.StringTag;
import calcite.wire.NbtCodec.Tag;
import calcite.wire.ProtocolException;
import java.io.IOException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Frozen biome IDs for a particular already-configured recipient; this does not register or negotiate biomes. */
public final class SyncedBiomeView implements ChunkSectionNbt.Registry {
    private final List<String> names;
    private final Map<String,Integer> ids;
    private final Map<Integer,Integer> map;
    private final int widen;
    public enum Connection { INHERIT, PERMUTATION, FALLBACK }

    private SyncedBiomeView(List<String> names,Map<String,Integer> ids,Map<Integer,Integer> map,int widen) {
        this.names=names;this.ids=ids;this.map=map;this.widen=widen;
    }

    /**
     * Bind the world's unremapped registry_data and the specific recipient's sent packet
     * from the same known-pack selection. Fallbacks change outbound values, never the
     * configuration order. A connection map replaces the server map; it does not compose.
     */
    public static SyncedBiomeView bind(int packEntries,byte[] original,byte[] sent,Map<Integer,Integer> server,
                                       Connection mode,Map<Integer,Integer> connection) throws IOException {
        var source=ConfigurationPackets.readRegistry(original);
        var target=ConfigurationPackets.readRegistry(sent);
        if(!source.id().equals("minecraft:worldgen/biome")||!source.id().equals(target.id()))
            throw new ProtocolException("expected matching biome registry packets");
        var entries=source.entries();int n=entries.size();
        if(packEntries<1||packEntries>n||target.entries().size()!=n)
            throw new ProtocolException("incompatible synchronized biome counts");
        var srv=Map.copyOf(server);var conn=Map.copyOf(connection);Objects.requireNonNull(mode);
        validate(srv,n,true);validate(conn,n,mode!=Connection.FALLBACK);
        if(mode==Connection.INHERIT&&!conn.isEmpty())throw new ProtocolException("unexpected inherited biome map");
        var map=mode==Connection.INHERIT||conn.isEmpty()?srv:conn;
        boolean fallback=mode==Connection.FALLBACK&&!conn.isEmpty();
        var ids=new HashMap<String,Integer>();
        for(int i=0;i<n;i++) {
            var from=entries.get(i);
            if(ids.put(from.id(),i)!=null)throw new ProtocolException("duplicate synchronized biome "+from.id());
            int at=fallback?i:map.getOrDefault(i,i);
            if(!from.equals(target.entries().get(at)))
                throw new ProtocolException("recipient biome registry does not match the selected map at "+i);
        }
        if(!ids.containsKey("minecraft:plains"))throw new ProtocolException("missing plains biome");
        int total=bits(n);
        return new SyncedBiomeView(entries.stream().map(ConfigurationPackets.RegistryEntry::id).toList(),Map.copyOf(ids),
                map,total>8&&total>bits(packEntries)?total:0);
    }

    private static void validate(Map<Integer,Integer> pairs,int n,boolean permutation) throws ProtocolException {
        for(var e:pairs.entrySet())if(e.getKey()<0||e.getKey()>=n||e.getValue()<0||e.getValue()>=n)
            throw new ProtocolException("biome remap ID is outside the synchronized registry");
        if(permutation&&!pairs.keySet().equals(new HashSet<>(pairs.values())))
            throw new ProtocolException("biome remap collides with another entry");
    }
    private static int bits(int n){return Integer.SIZE-Integer.numberOfLeadingZeros(n-1);}
    int width(int bits) throws ProtocolException {
        int result=Math.max(bits,widen);
        if(result!=bits(size()))throw new ProtocolException("invalid synchronized global biome width "+result);
        return result;
    }
    int client(int serverId)throws ProtocolException {
        if(serverId<0||serverId>=size())throw new ProtocolException("unknown synchronized biome ID "+serverId);
        return map.getOrDefault(serverId,serverId);
    }
    boolean remapped(){return !map.isEmpty();}
    @Override public int size(){return names.size();}
    @Override public Tag encode(int id){return new StringTag(names.get(id));}
    @Override public int decode(Tag name){
        if(name instanceof StringTag s) {
            String key=s.value();
            if(key.indexOf(':')<0)key="minecraft:"+key;
            var id=ids.get(key);
            if(id!=null)return id;
        }
        throw new IllegalArgumentException("unknown saved biome: "+name);
    }
}
