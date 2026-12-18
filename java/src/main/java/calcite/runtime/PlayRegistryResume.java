package calcite.runtime;

import calcite.game.AuthoritativeMovement;
import calcite.game.PlayerInventory;
import calcite.wire.*;
import calcite.wire.LoginConfigurationSession.Result;
import calcite.world.ChunkPos;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;

/** Explicit clean-path same-entity resume. Scope does not model optional scoreboards, packs or effects. */
public record PlayRegistryResume(RegistryReconfiguration machine, int entityId, World world) {
    public PlayRegistryResume { Objects.requireNonNull(machine); Objects.requireNonNull(world); }

    @FunctionalInterface public interface World {
        /** Read current server-owned metadata and a new-registry chunk projection, without admitting another player. */
        State snapshot(Result retained, AuthoritativeMovement.Snapshot position) throws IOException;
    }

    public record View(SavedChunkViewSource.Reader chunks, PlayerChunkView.Rate rate, int radius,
                       int slots, int requestsPerTick, int bytesPerTick) {
        public View {
            Objects.requireNonNull(chunks);Objects.requireNonNull(rate);
            if(radius<1||radius>PlayerChunkView.VANILLA_MAX_VIEW||slots<1||slots>64||
                    requestsPerTick<1||requestsPerTick>slots||bytesPerTick<1024||bytesPerTick>64<<20)
                throw new IllegalArgumentException("invalid resumed chunk view bounds");
        }
    }
    /** The parts shared with a fresh bootstrap, excluding its position and MOTD. */
    public record State(PlayJoinPackets.Prefix prefix, PlayRecipePackets.Update recipes,
                        PlayJoinBootstrap.EntityEvent permissions, CommandTreePacket.Tree commands,
                        PlayRecipePackets.BookSettings bookSettings, PlayRecipePackets.BookAdd book,
                        PlayPreChunkJoin level, View view) {
        public State {
            Objects.requireNonNull(prefix);Objects.requireNonNull(recipes);Objects.requireNonNull(permissions);
            Objects.requireNonNull(commands);Objects.requireNonNull(bookSettings);Objects.requireNonNull(book);
            Objects.requireNonNull(level);Objects.requireNonNull(view);
        }
    }

    record JoinedPackets(List<byte[]> beforePairing, List<byte[]> afterPairing) {
        List<byte[]> withPairings(List<byte[]> pairs) {
            var out=new ArrayList<byte[]>(beforePairing.size()+pairs.size()+afterPairing.size());
            out.addAll(beforePairing);out.addAll(pairs);out.addAll(afterPairing);
            return List.copyOf(out);
        }
    }

    JoinedPackets packets(Result retained,State state,AuthoritativeMovement.Snapshot position,
                         byte[] teleport,byte[] inventory) throws IOException {
        var prefix=state.prefix();var level=state.level();
        if(prefix.login().entityId()!=entityId||state.permissions().entityId()!=entityId)
            throw new ProtocolException("registry resume replaced the admitted entity");
        if(!prefix.login().spawn().mode().name().equals(position.profile().mode().name())||
                prefix.heldSlot()<0||prefix.heldSlot()>=PlayerInventory.HOTBAR_SLOTS)
            throw new ProtocolException("registry resume metadata disagrees with the active player");
        var center=ChunkPos.containing(position.position().x(),position.position().z());
        if(level.view().x()!=center.x()||level.view().z()!=center.z())
            throw new ProtocolException("registry resume view is not centered on the active player");
        // Reuse join validation/level codecs, but resume uses one combined list before position and has no server_data.
        var levelPackets=level.encode(retained.profile());
        var list=new ArrayList<>(level.others());
        list.add(level.self());
        var seen=new HashSet<java.util.UUID>();
        for(var entry:list)if(!seen.add(entry.id()))throw new ProtocolException("duplicate registry resume player list entry");
        var out=new ArrayList<>(prefix.encode());
        out.add(PlayRecipePackets.writeUpdate(state.recipes()));
        out.add(PlayJoinBootstrap.writeEntityEvent(state.permissions()));
        out.add(CommandTreePacket.write(state.commands()));
        out.add(PlayRecipePackets.writeBookSettings(state.bookSettings()));
        out.add(PlayRecipePackets.writeBookAdd(state.book()));
        out.add(PlayPlayerListPacket.writeUpdate(new PlayPlayerListPacket.Update(255,list)));
        out.add(teleport);
        // Original resume: level info and cache view, then items_see, then post effects and inventory.
        out.addAll(levelPackets.subList(2,levelPackets.size()-2));
        return new JoinedPackets(List.copyOf(out),List.of(levelPackets.get(levelPackets.size()-2),
                inventory==null?levelPackets.getLast():inventory));
    }
}
