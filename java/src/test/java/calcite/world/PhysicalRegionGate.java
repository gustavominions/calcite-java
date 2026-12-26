package calcite.world;

import calcite.runtime.TicketedStockChunks.Storage;
import calcite.runtime.TicketedStockChunks.Storage.RegionWrite;
import calcite.runtime.TicketedStockChunks.Storage.SaveRequest;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** Holds the real region lane at a captured, not-yet-accepted independent region. */
public final class PhysicalRegionGate {
    private final SavedWorldStart owner;
    private final Storage other;
    public PhysicalRegionGate(SavedWorldStart owner,Path root)throws Exception{
        this.owner=owner;
        var settings=(CompoundTag)WorldTimeFiles.document(WorldTimeFiles.Image.capture(root.resolve("data/minecraft/world_gen_settings.dat"))).tag();
        other=owner.openStockChunkStorage("fixture:deep",(CompoundTag)settings.children().get("data"),SavedChunkTicks.stockOwner(),FreshStockLighting::project);
    }
    private SaveRequest edit(ChunkPos at)throws Exception{
        var doc=other.load(at).orElseThrow().document();
        var tags=new LinkedHashMap<>(doc.tag().children());var last=(LongTag)tags.get("LastUpdate");
        tags.put("LastUpdate",new LongTag(last.value()+1));
        return new SaveRequest(at,doc,doc.withTag(new CompoundTag(tags)),new AtomicBoolean(true));
    }
    public AutoCloseable hold()throws Exception{
        var capture=other.stageOrdinaryRegion(List.of(edit(new ChunkPos(-1,-1)),edit(new ChunkPos(-2,-1)))).orElseThrow();
        var entered=new CountDownLatch(1);var release=new CountDownLatch(1);
        var task=owner.stockRegionInbox.submit(new StockRegionInbox.Region("fixture:deep",-1,-1),10,new RegionWrite(){
            public void publish()throws IOException{
                entered.countDown();
                try{if(!release.await(10,TimeUnit.SECONDS))throw new IOException("owner test blocked on pending region");}
                catch(InterruptedException e){throw new IOException(e);}
                capture.publish();
            }
            public void close(){capture.close();}
        });
        assert entered.await(5,TimeUnit.SECONDS);
        return ()->{release.countDown();task.await();};
    }
}
