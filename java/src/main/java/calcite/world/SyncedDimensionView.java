package calcite.world;

import calcite.wire.*;
import calcite.wire.MinecraftProtocol.State;
import java.io.IOException;
import java.util.*;

/** A synchronized dimension_type layout affects the numeric spawn holder, never a world's name. */
public final class SyncedDimensionView {
    private final SyncedRegistryIds ids;
    private static final int LOGIN=playId("login"),RESPAWN=playId("respawn"),TAGS=playId("update_tags");
    private static int playId(String s){return PacketRegistry.id(State.PLAY,PacketRegistry.Direction.CLIENTBOUND,s);}
    /** These three protocol-779 PLAY IDs cannot be configuration bodies, including re-offered update_tags. */
    public static boolean isPlaySpecific(byte[] packet)throws ProtocolException {
        int id=new PacketReader(packet).varInt();return id==LOGIN||id==RESPAWN||id==TAGS;
    }
    public SyncedDimensionView(byte[] source,Map<Integer,Integer> server,SyncedRegistryIds.Connection mode,
                                Map<Integer,Integer> connection)throws IOException {
        ids=new SyncedRegistryIds("minecraft:dimension_type",source,server,mode,connection);
    }
    public byte[] registryPacket(byte[] source)throws IOException{return ids.registryPacket(source);}
    public byte[] tagPacket(State phase,byte[] source)throws ProtocolException{return ids.tagPacket(phase,source);}
    public byte[] play(byte[] raw)throws ProtocolException {
        var r=new PacketReader(raw);int id=r.varInt();
        if(id==TAGS)return tagPacket(State.PLAY,raw);
        if(id==RESPAWN) {
            int from=r.varInt(),to=ids.client(from);
            return from==to?raw:new PacketWriter(raw.length).varInt(RESPAWN).varInt(to).raw(r.bytes(r.remaining())).toByteArray();
        }
        if(id!=LOGIN)return raw;
        var p=PlayJoinPackets.readLogin(raw);var s=p.spawn();
        int to=ids.client(s.dimensionType());
        if(to==s.dimensionType())return raw;
        var spawn=new PlayJoinPackets.SpawnInfo(to,s.dimension(),s.mode(),s.previousMode(),s.flat(),s.lastDeath(),s.portalCooldown(),s.seaLevel());
        return PlayJoinPackets.writeLogin(new PlayJoinPackets.Login(p.entityId(),p.hardcore(),p.dimensions(),p.maxPlayers(),
                p.chunkRadius(),p.simulationDistance(),p.reducedDebug(),p.showDeathScreen(),p.limitedCrafting(),spawn,
                p.onlineMode(),p.enforcesSecureChat()));
    }
    /** Validate a whole shared group before the recipient's first frame is queued. Keep shared frames when unchanged. */
    public List<byte[]> play(List<byte[]> packets)throws ProtocolException {
        ArrayList<byte[]> changed=null;
        for(int i=0;i<packets.size();i++) {
            byte[] raw=packets.get(i),sent=play(raw);
            if(raw!=sent&&changed==null)changed=new ArrayList<>(packets.subList(0,i));
            if(changed!=null)changed.add(sent);
        }
        return changed==null?packets:changed;
    }
}
