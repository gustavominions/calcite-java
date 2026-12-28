package calcite.world;

import calcite.plugin.PluginHost;
import calcite.plugin.CalciteV1StorageSections.Value;
import calcite.plugin.CalciteV1StorageWire.*;
import calcite.wire.NbtCodec.CompoundTag;
import java.io.*;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;
import java.util.zip.*;

/** Actual long-lived local realm saver. One durable provider-only batch may wait in the external
 * journal; newer whole records wait compressed beside it until the provider takes that batch.
 * All state and physical calls are serialized by the same real SavedWorldStart lease. */
public final class ManagedProviderSaveQueue implements AutoCloseable {
    private static final long PACKED_LIMIT=64L<<20,DRAIN_BYTES=8L<<20,SECOND=1_000_000_000L;
    private static final int KEY_LIMIT=65536;
    public enum Stage { PHYSICAL, JOURNALED, PACKED_ASIDE }
    public record Visible(ManagedProviderRealm.Row row,Stage stage){}
    public record Offer(Stage stage,int records,long packedBytes){}
    public record Status(int journaled,int aside,long packedBytes,long retrySeconds,long completedPasses,String refusal,boolean closed){}
    private record Packed(Key key,Optional<Revision> base,byte[] bytes,int raw,boolean deleted,long savedAt){
        long charge(){return 64L+bytes.length;}
        static Packed of(ManagedProviderRealm.Edit edit)throws IOException{
            ManagedProviderRealm.validatePayload(edit.key(),edit.payload());
            if(edit.payload().isEmpty())return new Packed(edit.key(),edit.base(),new byte[0],0,true,Long.MIN_VALUE);
            byte[] raw=edit.payload().get().bytes();long savedAt=Long.MIN_VALUE;
            if(edit.key().kind()==Kind.CHUNK){
                var doc=ChunkNbtDocument.read(raw);
                if(!doc.status().filter("minecraft:full"::equals).isPresent())throw new IOException("half-made chunk cannot wait packed");
                var update=doc.tag().children().get("LastUpdate");
                if(update instanceof calcite.wire.NbtCodec.LongTag n)savedAt=n.value();
            }
            var deflater=new Deflater(1);var compressed=new ByteArrayOutputStream(Math.min(raw.length,65536));
            try(var out=new DeflaterOutputStream(compressed,deflater,8192)){out.write(raw);out.finish();}
            finally{deflater.end();}
            return new Packed(edit.key(),edit.base(),compressed.toByteArray(),raw.length,false,savedAt);
        }
        ManagedProviderRealm.Edit edit()throws IOException{
            if(deleted)return new ManagedProviderRealm.Edit(key,base,Optional.empty());
            byte[] rawBytes=new byte[raw];var inflater=new Inflater();
            try{
                inflater.setInput(bytes);int at=0;
                while(at<raw){int n=inflater.inflate(rawBytes,at,raw-at);if(n==0)throw new IOException("packed provider save did not inflate");at+=n;}
                if(!inflater.finished()||inflater.getRemaining()!=0)throw new IOException("packed provider save length changed");
            }catch(DataFormatException wrong){throw new IOException("invalid packed provider save",wrong);}finally{inflater.end();}
            return new ManagedProviderRealm.Edit(key,base,Optional.of(new Value(rawBytes)));
        }
        Visible visible()throws IOException{var edit=edit();return new Visible(new ManagedProviderRealm.Row(key,base,edit.payload()),Stage.PACKED_ASIDE);}
    }
    private final SavedWorldStart save;
    private final String owner,dimension;
    private final CompoundTag request;
    private final Path journal;
    private final PluginHost host;
    private final ManagedProviderRealm.QueueStamp stamp;
    private final ScheduledExecutorService timer=Executors.newSingleThreadScheduledExecutor(r->Thread.ofPlatform().daemon().name("managed-provider-saver").unstarted(r));
    private final LinkedHashMap<Key,Packed> aside=new LinkedHashMap<>();
    private final ManagedProviderRealm.BatchPolicy policy=new ManagedProviderRealm.BatchPolicy();
    private long packedBytes,completedPasses,nextDue;
    private int waitSeconds=1,journaled;
    private String refusal;
    private boolean closed;
    ManagedProviderSaveQueue(SavedWorldStart save,String owner,String dimension,CompoundTag request,Path journal,PluginHost host,
                             ManagedProviderRealm.QueueSource initial){
        this.save=save;this.owner=owner;this.dimension=dimension;this.request=request;this.journal=journal;
        this.host=host;this.stamp=initial.stamp();this.journaled=initial.pending().size();
        if(journaled!=0){nextDue=System.nanoTime()+SECOND;refusal="pending provider recovery";}
    }
    String owner(){return owner;}String dimension(){return dimension;}CompoundTag request(){return request;}
    Path journal(){return journal;}PluginHost host(){return host;}ManagedProviderRealm.QueueStamp stamp(){return stamp;}
    ManagedProviderRealm.BatchPolicy policy(){return policy;}
    public Map<Kind,Integer> checkpointLimits(){synchronized(save){return policy.snapshot();}}
    void start(){timer.scheduleWithFixedDelay(()->{
        synchronized(save){if(!closed)try{drain(false);}catch(IOException|RuntimeException failure){refused(failure,false);}}
    },1,1,TimeUnit.SECONDS);}
    private void requireOpen()throws IOException{if(closed)throw new IOException("provider save queue closed");}
    private ManagedProviderRealm.QueueSource source(List<Key> requested)throws IOException{
        var state=save.queuedProviderSource(this,requested);journaled=state.pending().size();return state;
    }
    private Visible visible(Key key,ManagedProviderRealm.QueueSource source)throws IOException{
        var packed=aside.get(key);if(packed!=null)return packed.visible();
        var pending=source.pending().get(key);if(pending!=null)return new Visible(pending,Stage.JOURNALED);
        var current=source.physical().get(key);if(current==null)throw new IOException("queued provider source record missing");
        return new Visible(current,Stage.PHYSICAL);
    }
    public Visible read(Key key)throws IOException{synchronized(save){
        requireOpen();Objects.requireNonNull(key);return visible(key,source(aside.containsKey(key)?List.of():List.of(key)));
    }}
    private void schedule(){if(nextDue==0)nextDue=System.nanoTime()+SECOND;}
    private boolean waiting(){return journaled!=0||!aside.isEmpty();}
    private void refused(Throwable failure,boolean progress){
        refusal=Objects.toString(failure.getMessage(),"provider retry failed");
        waitSeconds=progress?1:Math.min(30,waitSeconds*2);nextDue=System.nanoTime()+waitSeconds*SECOND;
    }
    /** Offer exact current revisions, or the latest overlay revision if that record already waits.
     * A returned PACKED_ASIDE is explicitly memory-only and is never a durability acknowledgement. */
    public Offer offer(List<ManagedProviderRealm.Edit> edits)throws IOException{synchronized(save){
        requireOpen();if(!host.hasTrustedLocalStorage(stamp.provider()))throw new IOException("queued provider no longer enabled and trusted");
        var requested=List.copyOf(edits);if(requested.isEmpty()||requested.size()>ManagedProviderJournal.MAX_ROWS)throw new IOException("invalid provider queue batch count");
        var seen=new HashSet<Key>();var keys=new ArrayList<Key>();
        for(var edit:requested){if(!seen.add(edit.key()))throw new IOException("duplicate queued provider key");
            if(!aside.containsKey(edit.key()))keys.add(edit.key());}
        var before=source(List.of());
        if(!waiting()){
            // Existing journal owner performs one exact preflight, sync and provider batch.
            try{save.queuedProviderWrite(this,requested,false);source(List.of());return new Offer(Stage.PHYSICAL,requested.size(),packedBytes);}
            catch(IOException failure){
                var after=source(List.of());if(!published(requested,after))throw failure;
                // A fault can stop a native checkpoint between complete adaptive frames. The
                // exact journal owns its prefix; keep the remaining offered records packed in
                // their original revision order, rather than acknowledging an unwritten suffix.
                var remainder=new LinkedHashMap<Key,Packed>();long charge=0;
                for(var edit:requested)if(!after.pending().containsKey(edit.key())){
                    var packed=Packed.of(edit);charge+=packed.charge();if(charge>PACKED_LIMIT)throw new IOException("checkpoint suffix exceeds packed quota",failure);
                    remainder.put(edit.key(),packed);
                }
                aside.putAll(remainder);packedBytes=charge;refusal=failure.getMessage();schedule();
                return new Offer(aside.isEmpty()?Stage.JOURNALED:Stage.PACKED_ASIDE,requested.size(),packedBytes);
            }
        }
        before=source(keys);
        var replacements=new LinkedHashMap<Key,Packed>();long bytes=packedBytes;
        for(var edit:requested){
            var current=visible(edit.key(),before);if(!current.row().revision().equals(edit.base()))throw new IOException("queued provider overlay revision changed");
            if(current.row().payload().equals(edit.payload()))continue;
            var packed=Packed.of(edit);var prior=aside.get(edit.key());
            if(prior!=null&&prior.savedAt>packed.savedAt)throw new IOException("older queued terrain save refused");
            if(prior==null&&edit.key().kind()==Kind.CHUNK&&current.row().payload().isPresent()){
                var saved=ChunkNbtDocument.read(current.row().payload().get().bytes()).tag().children().get("LastUpdate");
                if(saved instanceof calcite.wire.NbtCodec.LongTag updated&&updated.value()>packed.savedAt)
                    throw new IOException("older queued terrain save refused");
            }
            bytes=Math.addExact(bytes-packedCharge(prior),packed.charge());
            if(bytes>PACKED_LIMIT)throw new IOException("packed provider quota full; earlier saves retained");
            replacements.put(edit.key(),packed);
        }
        long added=replacements.keySet().stream().filter(k->!aside.containsKey(k)).count();
        if(aside.size()+added>KEY_LIMIT)throw new IOException("packed provider record count full; earlier saves retained");
        // LinkedHashMap replaces in place, as native aside_queue keeps the first wait position.
        aside.putAll(replacements);packedBytes=bytes;schedule();
        Stage stage=Stage.PHYSICAL;
        for(var edit:requested){if(aside.containsKey(edit.key())){stage=Stage.PACKED_ASIDE;break;}
            if(before.pending().containsKey(edit.key()))stage=Stage.JOURNALED;}
        return new Offer(stage,requested.size(),packedBytes);
    }}
    private static long packedCharge(Packed p){return p==null?0:p.charge();}
    /** A failed write may nevertheless have admitted the complete exact journal; only then can
     * memory alone let those records go. An unexpected/foreign journal cannot discharge them. */
    private static boolean published(List<ManagedProviderRealm.Edit> offered,ManagedProviderRealm.QueueSource after){
        if(after.pending().isEmpty())return false;
        var asked=new HashMap<Key,ManagedProviderRealm.Edit>();for(var edit:offered)asked.put(edit.key(),edit);
        for(var row:after.pending().values()){
            var edit=asked.get(row.key());if(edit==null||!edit.payload().equals(row.payload())||!edit.base().equals(after.bases().get(row.key())))return false;
        }
        return true;
    }
    private void remove(List<ManagedProviderRealm.Edit> drained){for(var row:drained){var packed=aside.remove(row.key());packedBytes-=packedCharge(packed);}}
    private void drain(boolean forced)throws IOException{
        requireOpen();if(!waiting()&&!forced)return;
        if(!forced&&nextDue!=0&&System.nanoTime()-nextDue<0)return;
        boolean progress=false;
        try{
            var current=source(List.of());
            if(!current.pending().isEmpty()){
                save.queuedProviderWrite(this,List.of(),true);journaled=0;progress=true;
            }
            if(!aside.isEmpty()){
                var batch=new ArrayList<ManagedProviderRealm.Edit>();long raw=0;
                for(var packed:aside.values()){
                    if(!batch.isEmpty()&&(raw+packed.raw>DRAIN_BYTES||batch.size()==ManagedProviderJournal.MAX_ROWS))break;
                    batch.add(packed.edit());raw+=packed.raw;
                }
                try{save.queuedProviderWrite(this,batch,false);remove(batch);progress=true;}
                catch(IOException failed){
                    var after=source(List.of());
                    // Only exact payloads present in the synced frame can leave aside. Other rows
                    // might have been unchanged; keep them until a physical base is proven again.
                    var given=new ArrayList<ManagedProviderRealm.Edit>();
                    for(var item:batch){var durable=after.pending().get(item.key());if(durable!=null&&durable.payload().equals(item.payload())&&item.base().equals(after.bases().get(item.key())))given.add(item);}
                    remove(given);progress|=!given.isEmpty();throw failed;
                }
            }
            completedPasses++;source(List.of());refusal=null;waitSeconds=1;
            nextDue=waiting()?System.nanoTime()+SECOND:0;
        }catch(IOException failure){refused(failure,progress);if(forced)throw failure;}
    }
    public Status status(){synchronized(save){return new Status(journaled,aside.size(),packedBytes,
            nextDue==0?0:Math.max(0,(nextDue-System.nanoTime()+SECOND-1)/SECOND),completedPasses,refusal,closed);}}
    public void flush()throws IOException{synchronized(save){requireOpen();drain(true);
        if(waiting())throw new IOException("provider still has queued saves; lease retained");}}
    @Override public void close()throws IOException{synchronized(save){
        if(closed)return;flush();closed=true;timer.shutdownNow();save.releaseManagedProviderQueue(this);
    }}
}
