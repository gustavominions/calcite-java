package calcite.wire;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import static calcite.wire.ConfigurationPackets.ChatVisibility;
import static calcite.wire.PlayChatPackets.*;
import static calcite.wire.PacketRegistry.Direction.CLIENTBOUND;
import static calcite.wire.PlayPacketSupport.*;

/**
 * Pinned broadcast presentation for a message and audience the caller has already approved.
 * Does not authenticate messages, choose a world/audience, advance caches, or send anything.
 */
public final class PlayChatPresentation {
    private static final int SYSTEM = id(CLIENTBOUND,"system_chat");
    private static final NbtCodec.CompoundTag FILTERED_FULL =
            new NbtCodec.CompoundTag(Map.of("translate",new NbtCodec.StringTag("chat.filtered_full")));

    private PlayChatPresentation() {}

    /** The supplied active peers exclude the sender and stay in the caller's connection order. */
    public record Peer(ChatVisibility visibility, boolean textFiltering, boolean excluded) {
        public Peer { Objects.requireNonNull(visibility); }
    }
    public record Delivery(int offset, Mask mask) {}
    public record Broadcast(List<Delivery> peers, boolean echoSender, boolean notifySender) {
        public Broadcast { peers=List.copyOf(peers); }
        public Optional<Mask> echoMask() { return echoSender ? Optional.of(new Pass()) : Optional.empty(); }
        public Optional<SystemMessage> notice() {
            return notifySender?Optional.of(new SystemMessage(FILTERED_FULL,false)):Optional.empty();
        }
    }
    /**
     * Match Calcite's shouldFilterMessageTo choice; hidden/excluded peers still contribute to the
     * original filtered-full notice, and excluded/hidden peers never get content or advance an index.
     */
    public static Broadcast broadcast(Peer sender,List<Peer> peers,Mask filter,boolean forceMask) {
        Objects.requireNonNull(sender);Objects.requireNonNull(peers);Objects.requireNonNull(filter);
        boolean filterAllPeers=forceMask||sender.textFiltering();
        boolean notify=false;
        var deliver=new ArrayList<Delivery>();
        for(int i=0;i<peers.size();i++){
            var p=peers.get(i);
            boolean filtered=filterAllPeers||p.textFiltering();
            boolean fully=filtered&&filter instanceof FullyFiltered;
            notify|=fully;
            if(p.excluded()||p.visibility()!=ChatVisibility.FULL||fully)continue;
            deliver.add(new Delivery(i,filtered?filter:new Pass()));
        }
        return new Broadcast(deliver,!sender.excluded()&&sender.visibility()==ChatVisibility.FULL,
                notify&&sender.visibility()!=ChatVisibility.HIDDEN);
    }

    /** Server component and overlay flag, distinct from signed/disguised player messages. */
    public record SystemMessage(NbtCodec.Tag content,boolean overlay) {
        public SystemMessage {
            if(!component(content))throw new IllegalArgumentException("not a system chat text component root");
        }
        public byte[] encode() throws IOException {
            return finish(new PacketWriter().varInt(SYSTEM).raw(NbtCodec.writeNetwork(content)).bool(overlay));
        }
    }
    public static SystemMessage decodeSystem(byte[] body)throws IOException {
        var r=expect(body,SYSTEM);
        var tag=NbtCodec.readNetwork(r,NbtCodec.DEFAULT_LIMITS);
        if(!component(tag))throw new ProtocolException("not a system chat text component root");
        var out=new SystemMessage(tag,r.bool());
        r.finish();return out;
    }
    private static boolean component(NbtCodec.Tag tag){
        return tag instanceof NbtCodec.StringTag||tag instanceof NbtCodec.CompoundTag||tag instanceof NbtCodec.ListTag;
    }
}
