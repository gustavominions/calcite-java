package calcite.world;

import calcite.wire.*;
import calcite.wire.MinecraftProtocol.State;
import java.io.IOException;
import java.util.*;

/** The damage_type layout sent to one client. No stock or shared configuration implicitly selects it. */
public final class SyncedDamageView {
    private final SyncedRegistryIds ids;
    public SyncedDamageView(byte[] original,Map<Integer,Integer> server,SyncedRegistryIds.Connection mode,
                            Map<Integer,Integer> connection)throws IOException {
        ids=new SyncedRegistryIds("minecraft:damage_type",original,server,mode,connection);
    }
    public byte[] registryPacket(byte[] source)throws IOException{return ids.registryPacket(source);}
    public byte[] tagPacket(State phase,byte[] source)throws ProtocolException{return ids.tagPacket(phase,source);}

    /** Only known embedded ID boundaries may cross a non-identity layout. Never scan opaque component payloads. */
    public byte[] play(byte[] body)throws IOException {
        if(!ids.remapped())return body;
        var r=new PacketReader(body);
        if(r.varInt()==PacketRegistry.id(State.PLAY,PacketRegistry.Direction.CLIENTBOUND,"update_tags"))return tagPacket(State.PLAY,body);
        return RecipientStackPackets.project(body,ids,null);
    }
}
