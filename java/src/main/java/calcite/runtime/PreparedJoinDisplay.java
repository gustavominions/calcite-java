package calcite.runtime;

import calcite.wire.LoginConfigurationSession.Result;
import calcite.wire.PlayJoinBootstrap;
import calcite.wire.PlayPlayerListPacket;
import calcite.wire.ProtocolException;
import calcite.wire.WireServer;
import java.util.List;
import java.util.Optional;

/** Presentation only, not an admission or an authority for chat/profile keys. */
public record PreparedJoinDisplay(PlayJoinBootstrap.ServerData serverData,PlayPlayerListPacket.Entry self) {
    /** The owner opts into a fresh single-player join, with no carried chat session or rank. */
    public static PreparedJoinDisplay freshSolo(WireServer.Status advertised,Result acknowledged,
                                               PlayerPlacement.Join placed,int latencyMillis)throws ProtocolException {
        var profile=acknowledged.profile();
        if(!placed.player().equals(profile.id()))throw new ProtocolException("prepared tab player differs from placement");
        if(latencyMillis<0)throw new IllegalArgumentException("negative connection latency");
        boolean hat=(acknowledged.clientInformation().modelCustomisation()&64)!=0;
        var self=new PlayPlayerListPacket.Entry(profile.id(),profile.name(),profile.properties(),Optional.empty(),
                placed.mode(),true,latencyMillis,Optional.empty(),0,hat);
        return new PreparedJoinDisplay(advertised.playServerData(),self);
    }

    public List<PlayPlayerListPacket.Entry> others(){return List.of();}
}
