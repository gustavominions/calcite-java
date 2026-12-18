package calcite.wire;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;

/** Remaining packets in Calcite's ordinary fresh join before its first chunk batch. */
public record PlayPreChunkJoin(List<PlayPlayerListPacket.Entry> others, PlayPlayerListPacket.Entry self,
                              PlayLevelInfoPackets.Border border, PlayLevelInfoPackets.Time time,
                              PlayLevelInfoPackets.Spawn spawn, List<PlayLevelInfoPackets.GameEvent> weather,
                              PlayLevelInfoPackets.TickingState ticking, int steps,
                              PlayWorldPackets.ChunkCenter view, List<ActiveEffect> activeEffects, List<String> postEffects,
                              PlayLevelInfoPackets.Content inventory) {
    /** An effect already committed by the player owner, not a new or blending application. */
    public record ActiveEffect(int id, int amplifier, int duration, boolean ambient, boolean particles, boolean icon) {
        public ActiveEffect {
            if (id < 0 || amplifier < 0 || amplifier > 255) throw new IllegalArgumentException("invalid active effect");
        }
        private PlayMobEffectPackets.Update update(int entity) {
            int flags = (ambient ? 1 : 0) | (particles ? 2 : 0) | (icon ? 4 : 0);
            return new PlayMobEffectPackets.Update(entity, id, amplifier, duration, flags);
        }
    }

    public PlayPreChunkJoin {
        others=List.copyOf(others); Objects.requireNonNull(self); Objects.requireNonNull(border); Objects.requireNonNull(time);
        Objects.requireNonNull(spawn); weather=List.copyOf(weather); Objects.requireNonNull(ticking); Objects.requireNonNull(view);
        activeEffects=List.copyOf(activeEffects); postEffects=List.copyOf(postEffects); Objects.requireNonNull(inventory);
    }

    public PlayPreChunkJoin(List<PlayPlayerListPacket.Entry> others, PlayPlayerListPacket.Entry self,
                            PlayLevelInfoPackets.Border border, PlayLevelInfoPackets.Time time,
                            PlayLevelInfoPackets.Spawn spawn, List<PlayLevelInfoPackets.GameEvent> weather,
                            PlayLevelInfoPackets.TickingState ticking, int steps, PlayWorldPackets.ChunkCenter view,
                            List<String> postEffects, PlayLevelInfoPackets.Content inventory) {
        this(others,self,border,time,spawn,weather,ticking,steps,view,List.of(),postEffects,inventory);
    }

    /** The effect-free tail can be encoded without a Play entity assignment. */
    public List<byte[]> encode(LoginPackets.Profile authenticated) throws IOException {
        return encode(authenticated, -1, null);
    }

    /** The committed entity owns the effects in this tail. */
    public List<byte[]> encode(LoginPackets.Profile authenticated, int entity) throws IOException {
        return encode(authenticated, entity, null);
    }

    /** The admitted entity owns all active effects; stock inventory only replaces the last body. */
    public List<byte[]> encode(LoginPackets.Profile authenticated, int entity,
                        PlayContainerPackets.ContentUpdate<ScalarItemStacks.Stack> stock) throws IOException {
        if(!self.id().equals(authenticated.id()) || !self.name().equals(authenticated.name())
                || !self.properties().equals(authenticated.properties()))
            throw new ProtocolException("tab-list entry does not match the authenticated profile");
        for (var other:others) if(other.id().equals(self.id())) throw new ProtocolException("duplicate tab-list identity");
        if(inventory.container()!=0) throw new ProtocolException("initial player inventory must use container 0");
        if(weather.size()>16) throw new ProtocolException("too many weather events during join");
        if(activeEffects.size()>256 || (entity<0 && !activeEffects.isEmpty()))
            throw new ProtocolException("active effects require a bounded snapshot for the admitted entity");
        var body=new ArrayList<byte[]>(11+weather.size()+activeEffects.size());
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
        if(!activeEffects.isEmpty()) {
            var sent=new HashSet<Integer>();
            for(var effect:activeEffects) {
                if(!sent.add(effect.id())) throw new ProtocolException("duplicate active mob effect "+effect.id());
                body.add(PlayMobEffectPackets.write(effect.update(entity)));
            }
        }
        body.add(PlayLevelInfoPackets.writePostEffects(postEffects));
        if (stock == null) body.add(PlayLevelInfoPackets.writeContent(inventory));
        else {
            if (stock.container() != 0 || stock.state() != inventory.state() || stock.slots().size() != 46
                    || stock.cursor() != null || inventory.carried().count() != 0 || inventory.slots().size() != 46
                    || inventory.slots().stream().anyMatch(slot -> slot.count() != 0)) {
                throw new ProtocolException("trusted pre-chunk stock inventory does not match an empty vanilla menu envelope");
            }
            body.add(PlayContainerPackets.writeContent(stock, ScalarItemStacks.builtin().stockLiteralCodec()));
        }
        return List.copyOf(body);
    }
}
