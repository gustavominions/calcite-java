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
import java.util.concurrent.*;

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
    private boolean bound,closed,preparing;
    private Replacement pending;
    private CompletableFuture<Replacement> job;
    private final ExecutorService worker=Executors.newSingleThreadExecutor(r->{var t=new Thread(r,"local-pack-publication");t.setDaemon(true);return t;});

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
    private synchronized ConfigurationPackets.ResourcePackOffer reserve()throws IOException{
        if(closed||preparing||pending!=null)throw new IOException("local pack publication already pending or closed");
        preparing=true;return offer;
    }
    private Replacement prepare(ConfigurationPackets.ResourcePackOffer before,Path zip,String expectedSha1)throws IOException{
        ResourcePackDownloads.CheckedPack checked=null;
        try{
            if(before!=null)downloads.verifyPublishedPin(before.hash());
            if(zip!=null)checked=downloads.inspectPinned(zip,expectedSha1);
            var receipt=new Replacement(this,before,zip==null?null:offer(address,expectedSha1),checked);
            synchronized(this){
                if(closed||offer!=before)throw new IOException("stale local pack preparation");
                pending=receipt;checked=null;return receipt;
            }
        }finally{downloads.discard(checked);synchronized(this){preparing=false;}}
    }
    public Replacement prepareReplacement(Path zip,String expectedSha1)throws IOException{Objects.requireNonNull(zip);return prepare(reserve(),zip,expectedSha1);}
    public Replacement prepareRemoval()throws IOException{return prepare(reserve(),null,null);}
    public CompletableFuture<Replacement> prepareReplacementAsync(Path zip,String expectedSha1)throws IOException{return submit(Objects.requireNonNull(zip),expectedSha1);}
    public CompletableFuture<Replacement> prepareRemovalAsync()throws IOException{return submit(null,null);}
    private synchronized CompletableFuture<Replacement> submit(Path zip,String expectedSha1)throws IOException{
        var before=reserve();var result=new CompletableFuture<Replacement>();job=result;
        try{worker.execute(()->{
            try{var receipt=prepare(before,zip,expectedSha1);if(!result.complete(receipt))abandon(receipt);}
            catch(Throwable failure){result.completeExceptionally(failure);if(failure instanceof Error error)throw error;}
        });}catch(RejectedExecutionException rejected){preparing=false;job=null;throw new IOException("local pack worker unavailable",rejected);}
        return result;
    }
    private synchronized void abandon(Replacement receipt){if(pending==receipt){pending=null;downloads.discard(receipt.candidate);}}
    private synchronized boolean commit(Replacement change)throws IOException{
        if(closed||!bound||change.used||change.previous!=offer||pending!=change)throw new IOException("stale local pack receipt");
        change.used=true;pending=null;
        try{
            if(Objects.equals(offer,change.next)){
                if(offer!=null&&!downloads.stillPublished(offer.hash()))throw new IOException("old pinned pack changed");return false;
            }
            downloads.replaceNamed(SLOT,offer==null?null:offer.hash(),change.candidate);offer=change.next;return true;
        }finally{downloads.discard(change.candidate);}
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
    @Override public void close() {
        CompletableFuture<Replacement> inFlight;
        synchronized(this){if(closed)return;closed=true;inFlight=job;if(pending!=null){downloads.discard(pending.candidate);pending=null;}}
        if(inFlight!=null)inFlight.completeExceptionally(new IOException("local pack owner closed"));
        worker.shutdownNow();downloads.close();
        try{worker.awaitTermination(5,TimeUnit.SECONDS);}catch(InterruptedException interrupted){Thread.currentThread().interrupt();}
    }
}
