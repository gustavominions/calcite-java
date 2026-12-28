package calcite.wire;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Objects;
import java.util.List;
import java.util.ArrayList;
import java.util.Optional;
import java.util.UUID;

/**
 * An explicit, digest-pinned local stock-pack owner. It can be recreated by a
 * clean local holder successor without changing the offered identity or URL.
 * No remote publisher, plugin asset merge, or native socket adoption.
 */
public final class LocalPluginPack implements AutoCloseable {
    private static final String SLOT="plugin-assets";
    public static final UUID ID=UUID.nameUUIDFromBytes("calcite:plugin-assets".getBytes(StandardCharsets.UTF_8));
    private final InetSocketAddress address;
    private ConfigurationPackets.ResourcePackOffer offer;
    private final ResourcePackDownloads downloads;
    private boolean bound,closed;

    private LocalPluginPack(InetSocketAddress address,ConfigurationPackets.ResourcePackOffer offer,
                            ResourcePackDownloads downloads) {
        this.address=address;this.offer=offer;this.downloads=downloads;
    }

    /** Only an explicit numeric loopback, fixed port and canonical digest. An
     * old/changed/malformed pack is refused before the listener is bound. */
    public static LocalPluginPack open(Path zip,String expectedSha1,InetSocketAddress address)throws IOException {
        Objects.requireNonNull(zip);Objects.requireNonNull(expectedSha1);Objects.requireNonNull(address);
        if(address.isUnresolved()||!address.getAddress().isLoopbackAddress()||address.getPort()==0
                ||!expectedSha1.matches("[a-f0-9]{40}"))
            throw new IllegalArgumentException("local plugin pack requires a fixed numeric loopback and lowercase SHA-1");
        var responder=new ResourcePackDownloads("/");
        try {
            var checked=responder.inspectPinned(zip,expectedSha1);
            responder.replaceNamed(SLOT,null,checked);
            String actual=checked.hash();
            // URL is generated exclusively from the bound numeric loopback, never a
            // peer handshake or user-supplied remote address.
            var offer=offer(address,actual);
            return new LocalPluginPack(address,offer,responder);
        }catch(IOException|RuntimeException failure){responder.close();throw failure;}
    }

    private static ConfigurationPackets.ResourcePackOffer offer(InetSocketAddress address,String sha)throws IOException{
        try{
            String url=new URI("http",null,address.getAddress().getHostAddress(),address.getPort(),"/"+sha+".zip",null,null).toASCIIString();
            return new ConfigurationPackets.ResourcePackOffer(ID,url,sha,false,Optional.empty());
        }catch(URISyntaxException invalid){throw new IOException("invalid local resource pack URL",invalid);}
    }
    /** A detached receipt for an explicit operator-supplied immutable ZIP. No
     * URL or file path is derived from a client; inspect before the tick cut. */
    public static final class Replacement {
        private final LocalPluginPack owner;
        private final ConfigurationPackets.ResourcePackOffer previous,next;
        private final ResourcePackDownloads.CheckedPack candidate;
        private boolean used;
        private Replacement(LocalPluginPack owner,ConfigurationPackets.ResourcePackOffer previous,
                ConfigurationPackets.ResourcePackOffer next,ResourcePackDownloads.CheckedPack candidate){
            this.owner=owner;this.previous=previous;this.next=next;this.candidate=candidate;
        }
        public boolean commit()throws IOException{return owner.commit(this);}
    }
    public Replacement prepareReplacement(Path zip,String expectedSha1)throws IOException{
        final ConfigurationPackets.ResourcePackOffer before;
        synchronized(this){if(closed)throw new IOException("local pack closed");before=offer;}
        if(before!=null)downloads.verifyPublishedPin(before.hash());
        var checked=downloads.inspectPinned(zip,expectedSha1);
        return new Replacement(this,before,offer(address,expectedSha1),checked);
    }
    public Replacement prepareRemoval()throws IOException{
        final ConfigurationPackets.ResourcePackOffer before;
        synchronized(this){if(closed)throw new IOException("local pack closed");before=offer;}
        if(before!=null)downloads.verifyPublishedPin(before.hash());
        return new Replacement(this,before,null,null);
    }
    private synchronized boolean commit(Replacement change)throws IOException{
        if(closed||!bound||change.used||change.previous!=offer)throw new IOException("stale local pack receipt");
        change.used=true;
        if(offer!=null&&!downloads.stillPublished(offer.hash()))throw new IOException("old pinned pack changed");
        if(Objects.equals(offer,change.next))return false;
        downloads.replaceNamed(SLOT,offer==null?null:offer.hash(),change.candidate);
        offer=change.next;return true;
    }
    public synchronized Optional<ConfigurationPackets.ResourcePackOffer> currentOffer(){
        if(closed||!bound)throw new IllegalStateException("local plugin pack is not bound");
        return Optional.ofNullable(offer);
    }
    /** Native update_plugin_resource_pack: remove only that offer; push the
     * replacement (optional) after the new Play Login packet. */
    record ListenerTransition(Optional<ConfigurationPackets.ResourcePackOffer> current,List<byte[]> packets){}
    synchronized ListenerTransition refreshPackets(Optional<ConfigurationPackets.ResourcePackOffer> previous)throws IOException{
        var next=currentOffer();
        if(previous.equals(next))return new ListenerTransition(next,List.of());
        var packets=new ArrayList<byte[]>(2);
        previous.ifPresent(old->packets.add(ConfigurationPackets.writeResourcePackPop(MinecraftProtocol.State.PLAY,Optional.of(old.id()))));
        if(next.isPresent())packets.add(ConfigurationPackets.writeResourcePackOffer(MinecraftProtocol.State.PLAY,next.orElseThrow()));
        return new ListenerTransition(next,List.copyOf(packets));
    }

    /** Binding precedes any accepts; this object's publication belongs to
     * exactly the listener whose address was used in the offer. */
    public synchronized void bind(PreparedCohortListener listener) {
        if(closed||bound||!address.equals(listener.boundAddress()))throw new IllegalStateException("local plugin pack listener identity changed");
        listener.withPackDownloads(downloads);bound=true;
    }
    public synchronized ConfigurationPackets.ResourcePackOffer offer() {
        return currentOffer().orElseThrow(()->new IllegalStateException("no current local pack offer"));
    }
    @Override public synchronized void close() {
        if(closed)return;
        closed=true;downloads.close();
    }
}
