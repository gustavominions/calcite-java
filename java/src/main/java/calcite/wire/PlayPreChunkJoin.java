package calcite.wire;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** Remaining packets in Calcite's ordinary fresh join before its first chunk batch. */
public record PlayPreChunkJoin(List<PlayPlayerListPacket.Entry> others, PlayPlayerListPacket.Entry self,
                              PlayLevelInfoPackets.Border border, PlayLevelInfoPackets.Time time,
                              PlayLevelInfoPackets.Spawn spawn, List<PlayLevelInfoPackets.GameEvent> weather,
                              PlayLevelInfoPackets.TickingState ticking, int steps,
                              PlayWorldPackets.ChunkCenter view, List<String> postEffects,
                              PlayLevelInfoPackets.Content inventory) {
    public PlayPreChunkJoin {
        others=List.copyOf(others); Objects.requireNonNull(self); Objects.requireNonNull(border); Objects.requireNonNull(time);
        Objects.requireNonNull(spawn); weather=List.copyOf(weather); Objects.requireNonNull(ticking); Objects.requireNonNull(view);
        postEffects=List.copyOf(postEffects); Objects.requireNonNull(inventory);
    }

    public List<byte[]> encode(LoginPackets.Profile authenticated) throws IOException {
        if(!self.id().equals(authenticated.id()) || !self.name().equals(authenticated.name())
                || !self.properties().equals(authenticated.properties()))
            throw new ProtocolException("tab-list entry does not match the authenticated profile");
        for (var other:others) if(other.id().equals(self.id())) throw new ProtocolException("duplicate tab-list identity");
        if(inventory.container()!=0) throw new ProtocolException("initial player inventory must use container 0");
        if(weather.size()>16) throw new ProtocolException("too many weather events during join");
        var body=new ArrayList<byte[]>(11+weather.size());
        body.add(PlayPlayerListPacket.writeUpdate(new PlayPlayerListPacket.Update(255,others)));
        body.add(PlayPlayerListPacket.writeUpdate(new PlayPlayerListPacket.Update(255,List.of(self))));
        body.add(PlayLevelInfoPackets.writeBorder(border));
        body.add(PlayLevelInfoPackets.writeTime(time));
        body.add(PlayLevelInfoPackets.writeSpawn(spawn));
        for(var event:weather) body.add(PlayLevelInfoPackets.writeGameEvent(event));
        body.add(PlayLevelInfoPackets.writeGameEvent(new PlayLevelInfoPackets.GameEvent(13,0)));
        body.add(PlayLevelInfoPackets.writeTickingState(ticking));
        body.add(PlayLevelInfoPackets.writeTickingStep(steps));
        body.add(PlayWorldPackets.writeChunkCenter(view));
        body.add(PlayLevelInfoPackets.writePostEffects(postEffects));
        body.add(PlayLevelInfoPackets.writeContent(inventory));
        return List.copyOf(body);
    }
}
