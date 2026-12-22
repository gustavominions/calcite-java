package calcite.world;

import calcite.wire.*;
import calcite.wire.MinecraftProtocol.State;
import java.io.IOException;
import java.util.*;

/** Select a frozen numeric layout for a synchronized registry; only fallback tag lists lose duplicates. */
public final class SyncedRegistryIds {
    public enum Connection { INHERIT, PERMUTATION, FALLBACK }
    final String registry;
    final List<String> names;
    final Map<String,Integer> ids;
    private final Map<Integer,Integer> map;
    private final boolean fallback;

    SyncedRegistryIds(String registry,byte[] original,Map<Integer,Integer> server,
                      Connection mode,Map<Integer,Integer> connection)throws IOException {
        this.registry=registry;
        var source=ConfigurationPackets.readRegistry(original);
        if(!source.id().equals(registry))throw new ProtocolException("expected registry "+registry);
        names=source.entries().stream().map(ConfigurationPackets.RegistryEntry::id).toList();
        var nameIds=new HashMap<String,Integer>();
        for(int i=0;i<names.size();i++)
            if(nameIds.put(names.get(i),i)!=null)throw new ProtocolException("duplicate synchronized entry "+names.get(i));
        ids=Map.copyOf(nameIds);
        int n=size();
        if(n==0)throw new ProtocolException("empty synchronized registry "+registry);
        var srv=Map.copyOf(server);var conn=Map.copyOf(connection);Objects.requireNonNull(mode);
        validate(srv,n,true);validate(conn,n,mode!=Connection.FALLBACK);
        if(mode==Connection.INHERIT&&!conn.isEmpty())throw new ProtocolException("unexpected inherited registry override");
        map=mode==Connection.INHERIT||conn.isEmpty()?srv:conn;
        fallback=mode==Connection.FALLBACK&&!conn.isEmpty();
    }
    int size(){return names.size();}
    int client(int id)throws ProtocolException {
        if(id<0||id>=size())throw new ProtocolException("unknown "+registry+" ID "+id);
        return map.getOrDefault(id,id);
    }
    boolean remapped(){return !map.isEmpty();}
    boolean fallback(){return fallback;}
    /** Move complete encoded entries, including omission flags and original NBT field order. */
    public byte[] registryPacket(byte[] packet) throws IOException {
        var r=new PacketReader(packet);
        int id=r.varInt();
        if(id!=PacketRegistry.id(State.CONFIGURATION,PacketRegistry.Direction.CLIENTBOUND,"registry_data")
                ||!ConfigurationPackets.id(r.string(32767)).equals(registry)||r.count(65536)!=size())
            throw new ProtocolException("synchronized registry packet layout changed");
        int header=r.position();
        int[] start=new int[size()],end=new int[size()];
        for(int i=0;i<size();i++) {
            int at=fallback?i:client(i);start[at]=r.position();
            if(!ConfigurationPackets.id(r.string(32767)).equals(names.get(i)))throw new ProtocolException("synchronized registry names changed");
            if(r.bool())NbtCodec.readNetwork(r,NbtCodec.DEFAULT_LIMITS);
            end[at]=r.position();
        }
        r.finish();
        if(fallback||!remapped())return packet;
        var out=new java.io.ByteArrayOutputStream(packet.length);
        out.write(packet,0,header);
        for(int i=0;i<size();i++)out.write(packet,start[i],end[i]-start[i]);
        return out.toByteArray();
    }

    /** Native update_tags: fallbacks deduplicate *after* translation, preserving first appearance per tag. */
    public byte[] tagPacket(State state,byte[] packet)throws ProtocolException {
        if(!remapped())return packet;
        var groups=new ArrayList<ConfigurationPackets.RegistryTags>();
        boolean changed=false;
        for(var group:ConfigurationPackets.readTags(state,packet)) {
            if(!group.registry().equals(registry)){groups.add(group);continue;}
            var tags=new ArrayList<ConfigurationPackets.TagIds>();
            for(var tag:group.tags()) {
                var values=new ArrayList<Integer>(tag.ids().size());
                var seen=fallback?new HashSet<Integer>():null;
                for(int id:tag.ids()) {
                    int mapped=client(id);
                    if(seen==null||seen.add(mapped))values.add(mapped);
                }
                changed|=!values.equals(tag.ids());
                tags.add(new ConfigurationPackets.TagIds(tag.name(),values));
            }
            groups.add(new ConfigurationPackets.RegistryTags(group.registry(),tags));
        }
        return changed?ConfigurationPackets.writeTags(state,groups):packet;
    }

    private static void validate(Map<Integer,Integer> pairs,int n,boolean permutation) throws ProtocolException {
        for(var e:pairs.entrySet())if(e.getKey()<0||e.getKey()>=n||e.getValue()<0||e.getValue()>=n)
            throw new ProtocolException("registry remap ID is outside the synchronized registry");
        if(permutation&&!pairs.keySet().equals(new HashSet<>(pairs.values())))
            throw new ProtocolException("registry remap collides with another entry");
    }
}
