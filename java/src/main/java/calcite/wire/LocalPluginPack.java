package calcite.wire;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * An explicit, digest-pinned local stock-pack owner. It can be recreated by a
 * clean local holder successor without changing the offered identity or URL.
 * No remote publisher, plugin asset merge, or native socket adoption.
 */
public final class LocalPluginPack implements AutoCloseable {
    public static final UUID ID=UUID.nameUUIDFromBytes("calcite:plugin-assets".getBytes(StandardCharsets.UTF_8));
    private final InetSocketAddress address;
    private final ConfigurationPackets.ResourcePackOffer offer;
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
            String name=expectedSha1+".zip";
            String actual=responder.publish(zip,name);
            if(!actual.equals(expectedSha1))throw new IOException("local plugin pack SHA-1 differs from pinned identity");
            // URL is generated exclusively from the bound numeric loopback, never a
            // peer handshake or user-supplied remote address.
            String url;
            try{url=new URI("http",null,address.getAddress().getHostAddress(),address.getPort(),"/"+name,null,null).toASCIIString();}
            catch(URISyntaxException invalid){throw new IOException("invalid local resource pack URL",invalid);}
            var offer=new ConfigurationPackets.ResourcePackOffer(ID,url,actual,false,Optional.empty());
            return new LocalPluginPack(address,offer,responder);
        }catch(IOException|RuntimeException failure){responder.close();throw failure;}
    }

    /** Binding precedes any accepts; this object's publication belongs to
     * exactly the listener whose address was used in the offer. */
    public synchronized void bind(PreparedCohortListener listener) {
        if(closed||bound||!address.equals(listener.boundAddress()))throw new IllegalStateException("local plugin pack listener identity changed");
        listener.withPackDownloads(downloads);bound=true;
    }
    public synchronized ConfigurationPackets.ResourcePackOffer offer() {
        if(closed||!bound)throw new IllegalStateException("local plugin pack is not bound");
        return offer;
    }
    @Override public synchronized void close() {
        if(closed)return;
        closed=true;downloads.close();
    }
}
