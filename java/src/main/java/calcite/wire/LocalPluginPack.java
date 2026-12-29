package calcite.wire;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.nio.file.Files;
import calcite.world.LocalResourcePackBuilder;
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
    public enum Source { ZIP, FOLDER, ENTRIES }
    private static final String SLOT="plugin-assets";
    public static final UUID ID=UUID.nameUUIDFromBytes("calcite:plugin-assets".getBytes(StandardCharsets.UTF_8));
    private final InetSocketAddress address;
    private ConfigurationPackets.ResourcePackOffer offer;
    private final ResourcePackDownloads downloads;
    private boolean bound,closed,preparing,committedChange;
    private Replacement pending;
    private final ArrayList<PeerLease> peers=new ArrayList<>();
    private Path activeBuild;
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

    /** Same supervised numeric-loopback owner after a committed removal; keep HTTP 404 and offer no pack. */
    public static LocalPluginPack resumeEmpty(InetSocketAddress address)throws IOException{
        if(address.isUnresolved()||!address.getAddress().isLoopbackAddress()||address.getPort()==0)
            throw new IOException("invalid local pack successor address");
        return new LocalPluginPack(address,null,new ResourcePackDownloads("/"));
    }
    /** Ordinary cold restart only. An unchanged/unpublished worker input has no carry authority. */
    public synchronized boolean retainCommitted(String expected,Path target)throws IOException{
        if(!committedChange)return false;
        var current=offer==null?"removed":offer.hash();
        if(closed||!bound||!expected.equals(current))throw new IOException("local pack successor differs from committed change");
        if(offer!=null)downloads.retainPublished(current,target);
        return true;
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
        private final Path privateBuild;
        private boolean used;
        private Replacement(LocalPluginPack owner,ConfigurationPackets.ResourcePackOffer previous,
                ConfigurationPackets.ResourcePackOffer next,ResourcePackDownloads.CheckedPack candidate,Path privateBuild){
            this.owner=owner;this.previous=previous;this.next=next;this.candidate=candidate;this.privateBuild=privateBuild;
        }
        public boolean commit()throws IOException{return owner.commit(this);}
    }
    private synchronized ConfigurationPackets.ResourcePackOffer reserve()throws IOException{
        if(closed||preparing||pending!=null)throw new IOException("local pack publication already pending or closed");
        preparing=true;return offer;
    }
    private Replacement prepare(ConfigurationPackets.ResourcePackOffer before,Path zip,String expectedSha1)throws IOException{
        return prepare(before,zip,expectedSha1,null);
    }
    private Replacement prepare(ConfigurationPackets.ResourcePackOffer before,Path zip,String expectedSha1,Path privateBuild)throws IOException{
        ResourcePackDownloads.CheckedPack checked=null;
        try{
            if(before!=null)downloads.verifyPublishedPin(before.hash());
            if(zip!=null)checked=downloads.inspectPinned(zip,expectedSha1);
            var receipt=new Replacement(this,before,zip==null?null:offer(address,expectedSha1),checked,privateBuild);
            synchronized(this){
                if(closed||offer!=before)throw new IOException("stale local pack preparation");
                pending=receipt;checked=null;return receipt;
            }
        }finally{downloads.discard(checked);synchronized(this){preparing=false;}}
    }
    public Replacement prepareReplacement(Path zip,String expectedSha1)throws IOException{Objects.requireNonNull(zip);return prepare(reserve(),zip,expectedSha1);}
    public Replacement prepareRemoval()throws IOException{return prepare(reserve(),null,null);}
    public CompletableFuture<Replacement> prepareReplacementAsync(Path zip,String expectedSha1)throws IOException{
        return prepareReplacementAsync(zip,expectedSha1,Source.ZIP);
    }
    /** Existing explicitly pinned loopback owner only. The same worker builds a folder or native
     * unnamed entries compound into a private ZIP, validates its actual hash, then prepares the
     * same immutable publication receipt as a supplied ZIP. No plugin/guest path is admitted. */
    public CompletableFuture<Replacement> prepareReplacementAsync(Path input,String expectedSha1,Source source)throws IOException{
        Objects.requireNonNull(input);Objects.requireNonNull(source);
        if(expectedSha1==null||!expectedSha1.matches("[a-f0-9]{40}"))throw new IOException("local replacement requires lowercase SHA-1 pin");
        return submit(input,expectedSha1,source);
    }
    public CompletableFuture<Replacement> prepareRemovalAsync()throws IOException{return submit(null,null,Source.ZIP);}
    private Replacement prepareBuilt(ConfigurationPackets.ResourcePackOffer before,Path input,String expected,Source source)throws IOException{
        Path privateBuild=null;boolean transferred=false,handedToPrepare=false;
        try{
            privateBuild=Files.createTempDirectory("calcite-pack-build-");var zip=privateBuild.resolve("pack.zip");
            var built=switch(source){case FOLDER->LocalResourcePackBuilder.build(input,zip);
                case ENTRIES->LocalResourcePackBuilder.buildEntries(input,zip);case ZIP->throw new IllegalArgumentException("not a build source");};
            if(!built.sha1().equals(expected))throw new IOException("built local pack SHA-1 differs from explicit pin");
            handedToPrepare=true;var receipt=prepare(before,built.archive(),expected,privateBuild);transferred=true;return receipt;
        }finally{if(!transferred){cleanup(privateBuild);if(!handedToPrepare)synchronized(this){preparing=false;}}}
    }
    private static void cleanup(Path directory){
        if(directory==null)return;
        try{Files.deleteIfExists(directory.resolve("pack.zip"));Files.deleteIfExists(directory);}
        catch(IOException failure){System.getLogger(LocalPluginPack.class.getName()).log(System.Logger.Level.WARNING,"local private pack build cleanup failed",failure);}
    }
    private synchronized CompletableFuture<Replacement> submit(Path input,String expectedSha1,Source source)throws IOException{
        var before=reserve();var result=new CompletableFuture<Replacement>();job=result;
        try{worker.execute(()->{
            try{var receipt=source==Source.ZIP?prepare(before,input,expectedSha1):prepareBuilt(before,input,expectedSha1,source);
                if(!result.complete(receipt))abandon(receipt);}
            catch(Throwable failure){result.completeExceptionally(failure);if(failure instanceof Error error)throw error;}
        });}catch(RejectedExecutionException rejected){preparing=false;job=null;throw new IOException("local pack worker unavailable",rejected);}
        return result;
    }
    private synchronized void abandon(Replacement receipt){if(pending==receipt){pending=null;downloads.discard(receipt.candidate);cleanup(receipt.privateBuild);}}
    private synchronized boolean commit(Replacement change)throws IOException{
        if(closed||!bound||change.used||change.previous!=offer||pending!=change)throw new IOException("stale local pack receipt");
        change.used=true;pending=null;
        try{
            if(Objects.equals(offer,change.next)){
                if(offer!=null&&!downloads.stillPublished(offer.hash()))throw new IOException("old pinned pack changed");return false;
            }
            downloads.replaceNamed(SLOT,offer==null?null:offer.hash(),change.candidate);
            // The catalog verifies its publication source before a later replacement. A built
            // ZIP is our private immutable source; retain it as long as this hash is active.
            var priorBuild=activeBuild;activeBuild=change.privateBuild;offer=change.next;committedChange=true;cleanup(priorBuild);return true;
        }finally{downloads.discard(change.candidate);if(change.privateBuild!=activeBuild)cleanup(change.privateBuild);}
    }
    public synchronized Optional<ConfigurationPackets.ResourcePackOffer> currentOffer(){
        if(closed||!bound)throw new IllegalStateException("local plugin pack is not bound");
        return Optional.ofNullable(offer);
    }
    /** Native HandedPack state, belonging only to this local owner's exact
     * verified socket. No file access, renderer grant or external handoff. */
    public record PackState(UUID id,String hash,boolean loaded){}
    public record PeerSnapshot(UUID verifiedPlayer,Optional<PackState> pack){}
    /** Trusted local observation of active leases for future handoff/owner
     * accounting. Not registered as a plugin, packet or remote query. */
    public synchronized List<PeerSnapshot> peerSnapshots(){
        return peers.stream().map(peer->new PeerSnapshot(peer.player,Optional.ofNullable(peer.pack))).toList();
    }
    synchronized PeerLease openPeer(UUID verifiedPlayer){
        if(closed||!bound)throw new IllegalStateException("local pack owner is not bound");
        var peer=new PeerLease(Objects.requireNonNull(verifiedPlayer));peers.add(peer);return peer;
    }
    final class PeerLease implements AutoCloseable {
        private final UUID player;
        private PackState pack;
        private PeerLease(UUID player){this.player=player;}
        void offered(ConfigurationPackets.ResourcePackOffer sent)throws IOException{
            synchronized(LocalPluginPack.this){
                requireActive();
                if(!Objects.equals(offer,sent))throw new IOException("local offer changed before verified publication");
                replace(sent);
            }
        }
        private void replace(ConfigurationPackets.ResourcePackOffer sent){
            pack=sent==null?null:new PackState(sent.id(),sent.hash(),false);
        }
        private void requireActive(){
            if(closed||!peers.contains(this))throw new IllegalStateException("retired local pack receipt");
        }
        void answer(ConfigurationPackets.ResourcePackReply reply){
            synchronized(LocalPluginPack.this){
                // Native plugin_pack_answered: wrong id, nonterminal or
                // Declined never changes this optional pack's known receipt.
                if(closed||!peers.contains(this)||pack==null||!pack.id().equals(reply.id())
                        ||!reply.action().isTerminal()||reply.action()==ConfigurationPackets.ResourcePackAction.DECLINED)return;
                pack=reply.action()==ConfigurationPackets.ResourcePackAction.SUCCESSFULLY_LOADED
                        ?new PackState(pack.id(),pack.hash(),true):null;
            }
        }
        @Override public void close(){synchronized(LocalPluginPack.this){peers.remove(this);pack=null;}}
    }
    /** Native update_plugin_resource_pack: remove only that offer; push the
     * replacement (optional) after the new Play Login packet. */
    record ListenerTransition(Optional<ConfigurationPackets.ResourcePackOffer> current,List<byte[]> packets){}
    synchronized ListenerTransition refreshPackets(Optional<ConfigurationPackets.ResourcePackOffer> previous,PeerLease peer)throws IOException{
        if(peer==null||!peers.contains(peer))throw new IllegalStateException("missing verified local pack receipt");
        var next=currentOffer();
        if(previous.equals(next))return new ListenerTransition(next,List.of());
        var packets=new ArrayList<byte[]>(2);
        // A carried ID is authoritative. If its download failed, retain
        // native update_plugin_resource_pack's previous-publication fallback.
        var had=peer.pack==null?previous.map(ConfigurationPackets.ResourcePackOffer::id):Optional.of(peer.pack.id());
        had.ifPresent(id->packets.add(ConfigurationPackets.writeResourcePackPop(MinecraftProtocol.State.PLAY,Optional.of(id))));
        if(next.isPresent())packets.add(ConfigurationPackets.writeResourcePackOffer(MinecraftProtocol.State.PLAY,next.orElseThrow()));
        peer.replace(next.orElse(null));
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
        CompletableFuture<Replacement> inFlight;Path retiredBuild;
        synchronized(this){if(closed)return;closed=true;peers.clear();inFlight=job;retiredBuild=activeBuild;activeBuild=null;if(pending!=null){downloads.discard(pending.candidate);cleanup(pending.privateBuild);pending=null;}}
        if(inFlight!=null)inFlight.completeExceptionally(new IOException("local pack owner closed"));
        worker.shutdownNow();downloads.close();cleanup(retiredBuild);
        try{worker.awaitTermination(5,TimeUnit.SECONDS);}catch(InterruptedException interrupted){Thread.currentThread().interrupt();}
    }
}
