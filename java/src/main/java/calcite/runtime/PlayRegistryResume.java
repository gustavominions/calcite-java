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

/** Explicit clean-path same-entity resume. Scope does not model optional scoreboards or packs. */
public record PlayRegistryResume(RegistryReconfiguration machine, int entityId, World world) {
    public PlayRegistryResume { Objects.requireNonNull(machine); Objects.requireNonNull(world); }

    @FunctionalInterface public interface World {
        /** Read current server-owned metadata and a new-registry chunk projection, without admitting another player. */
        State snapshot(Result retained, AuthoritativeMovement.Snapshot position) throws IOException;
    }

    /** Only a stock world owner may supply its current level and committed board. */
    interface TicketedWorld extends World {
        List<byte[]> scoreboard() throws IOException;
        List<PlayAttributePackets.Attribute> attributes();
        default List<byte[]> pendingPackPackets()throws IOException{return List.of();}
    }
    public record View(SavedChunkViewSource.Reader chunks, PlayerChunkView.Rate rate, int radius,
                       int slots, int requestsPerTick, int bytesPerTick, TicketedStockLevel level) {
        public View(SavedChunkViewSource.Reader chunks,PlayerChunkView.Rate rate,int radius,int slots,int requests,int bytes){
            this(Objects.requireNonNull(chunks),rate,radius,slots,requests,bytes,null);
        }
        static View ticketed(TicketedStockLevel level,int radius){
            return new View(null,PlayerChunkView.Rate.vanilla(),radius,1,1,PlayerChunkView.DEFAULT_BYTES_PER_TICK,Objects.requireNonNull(level));
        }
        public View {
            if((chunks==null)==(level==null))throw new IllegalArgumentException("exactly one chunk owner required");
            Objects.requireNonNull(rate);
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
        var levelPackets=level.encode(retained.profile(),entityId);
        var list=new ArrayList<>(level.others());
        list.add(level.self());
        var seen=new HashSet<java.util.UUID>();
        for(var entry:list)if(!seen.add(entry.id()))throw new ProtocolException("duplicate registry resume player list entry");
        var out=new ArrayList<>(prefix.encode());
        if(world instanceof TicketedWorld stock){
            var pack=stock.pendingPackPackets();
            var attributes=stock.attributes();
            if(!attributes.isEmpty())out.add(1,PlayAttributePackets.write(new PlayAttributePackets.Update(entityId,attributes)));
            out.addAll(1,pack);
        }
        out.add(PlayRecipePackets.writeUpdate(state.recipes()));
        out.add(PlayJoinBootstrap.writeEntityEvent(state.permissions()));
        out.add(CommandTreePacket.write(state.commands()));
        out.add(PlayRecipePackets.writeBookSettings(state.bookSettings()));
        out.add(PlayRecipePackets.writeBookAdd(state.book()));
        if(world instanceof TicketedWorld stock)out.addAll(BoundedPlayTranscript.Session.checkedBoardSnapshot(stock.scoreboard()));
        out.add(PlayPlayerListPacket.writeUpdate(new PlayPlayerListPacket.Update(255,list)));
        out.add(teleport);
        // Original resume: level info and cache view, then items_see, then post effects and inventory.
        int firstEffect=levelPackets.size()-2-level.activeEffects().size();
        out.addAll(levelPackets.subList(2,firstEffect));
        var afterPairing=new ArrayList<>(levelPackets.subList(firstEffect,levelPackets.size()-1));
        afterPairing.add(inventory==null?levelPackets.getLast():inventory);
        return new JoinedPackets(List.copyOf(out),List.copyOf(afterPairing));
    }
}
