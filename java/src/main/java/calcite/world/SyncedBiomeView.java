package calcite.world;

import calcite.wire.ConfigurationPackets;
import calcite.wire.MinecraftProtocol.State;
import calcite.wire.NbtCodec.StringTag;
import calcite.wire.NbtCodec.Tag;
import calcite.wire.ProtocolException;
import java.io.IOException;
import java.util.Map;

/** Frozen biome IDs for a particular already-configured recipient; this does not register or negotiate biomes. */
public final class SyncedBiomeView implements ChunkSectionNbt.Registry {
    private final SyncedRegistryIds layout;
    private final int widen;
    public enum Connection { INHERIT, PERMUTATION, FALLBACK }

    private SyncedBiomeView(SyncedRegistryIds layout,int widen){this.layout=layout;this.widen=widen;}

    /**
     * Bind the world's unremapped registry_data and the specific recipient's sent packet
     * from the same known-pack selection. Fallbacks change outbound values, never the
     * configuration order. A connection map replaces the server map; it does not compose.
     */
    public static SyncedBiomeView bind(int packEntries,byte[] original,byte[] sent,Map<Integer,Integer> server,
                                       Connection mode,Map<Integer,Integer> connection) throws IOException {
        var view=fromSource(packEntries,original,server,mode,connection);
        var projected=view.registryPacket(original);
        if(!ConfigurationPackets.readRegistry(projected).equals(ConfigurationPackets.readRegistry(sent)))
            throw new ProtocolException("recipient biome registry does not match the selected map");
        return view;
    }

    /** Choose and validate a recipient layout before sending either compact or complete configuration data. */
    public static SyncedBiomeView fromSource(int packEntries,byte[] original,Map<Integer,Integer> server,
                                             Connection mode,Map<Integer,Integer> connection) throws IOException {
        var layout=new SyncedRegistryIds("minecraft:worldgen/biome",original,server,SyncedRegistryIds.Connection.valueOf(mode.name()),connection);
        if(packEntries<1||packEntries>layout.size())throw new ProtocolException("incompatible synchronized biome counts");
        if(!layout.ids.containsKey("minecraft:plains"))throw new ProtocolException("missing plains biome");
        int total=bits(layout.size());
        return new SyncedBiomeView(layout,total>8&&total>bits(packEntries)?total:0);
    }
    public byte[] registryPacket(byte[] packet)throws IOException{return layout.registryPacket(packet);}
    public byte[] tagPacket(State state,byte[] packet)throws ProtocolException{return layout.tagPacket(state,packet);}

    private static int bits(int n){return Integer.SIZE-Integer.numberOfLeadingZeros(n-1);}
    int width(int bits) throws ProtocolException {
        int result=Math.max(bits,widen);
        if(result!=bits(size()))throw new ProtocolException("invalid synchronized global biome width "+result);
        return result;
    }
    int client(int serverId)throws ProtocolException{return layout.client(serverId);}
    boolean remapped(){return layout.remapped();}
    @Override public int size(){return layout.size();}
    @Override public Tag encode(int id){return new StringTag(layout.names.get(id));}
    @Override public int decode(Tag name){
        if(name instanceof StringTag s) {
            String key=s.value();
            if(key.indexOf(':')<0)key="minecraft:"+key;
            var id=layout.ids.get(key);
            if(id!=null)return id;
        }
        throw new IllegalArgumentException("unknown saved biome: "+name);
    }
}
