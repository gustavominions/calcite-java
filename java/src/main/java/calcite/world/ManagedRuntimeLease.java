package calcite.world;

import calcite.runtime.TicketedStockChunks;
import calcite.wire.NbtCodec.*;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.channels.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** The bounded private live managed Anvil terrain owner. One exact stock End
 * center, no foreign stores, sidecars, guest/player capability or mutable
 * gameplay. Its separate named rescue journal is bound to the descriptor
 * and center before recovery. The actual root session lease owns both. */
public final class ManagedRuntimeLease implements TicketedStockChunks.Storage,AutoCloseable {
    private final Path root,folder,region,journal,receipt;
    private final FileLock lock;
    private final String name;
    private final CompoundTag descriptor;
    private final StockWorldGeneration generator;
    private final ChunkPos center;
    private final SavedChunkTicks ticks;
    private final StockWorldRescue rescue;
    private final byte[] identity;
    private final SavedChunkFeed.Dimension bounds;
    private boolean closed,failed,appended;
    private final Runnable release;
    @FunctionalInterface interface Cut {void appended()throws IOException;}
    private Cut witness;

    static Path receiptPath(Path root,String name){return root.resolve(".calcite-java-managed-live").resolve(ManagedRealmRollback.key(name)+".txt");}
    static void requireAbsent(Path root,String name)throws IOException{
        var file=receiptPath(root,name);var dir=file.getParent();
        if(Files.exists(dir,NOFOLLOW_LINKS)&&!Files.isDirectory(dir,NOFOLLOW_LINKS))throw new IOException("invalid managed runtime receipt directory");
        if(Files.exists(file,NOFOLLOW_LINKS))throw new IOException("managed world has a dedicated runtime journal owner");
    }
    private static void empty(Path path)throws IOException{
        try(var files=Files.list(path)){if(files.findAny().isPresent())throw new IOException("managed runtime supports no sidecars");}
    }
    private static String hash(byte[] b){return SavedWorldWritePlan.digest(b);}
    private static void exactShape(Path root,Path folder,CompoundTag descriptor)throws IOException{
        ManagedRealmSnapshot.preflight(root,folder,descriptor);
        ManagedRealmSnapshot.absent(folder.resolve("data"));
        empty(folder.resolve("entities"));empty(folder.resolve("poi"));
    }
    private static byte[] physical(Path region,ChunkPos center)throws IOException{
        Path target=region.resolve("r."+center.regionX()+"."+center.regionZ()+".mca");
        try(var names=Files.list(region)){
            var all=names.toList();
            if(all.isEmpty())return null;
            if(!all.equals(List.of(target)))throw new IOException("foreign managed runtime region files");
        }
        try(var file=AnvilRegionFile.openReadOnly(region,center.regionX(),center.regionZ())){
            if(!file.diagnostics().isEmpty())throw new IOException("unsafe managed runtime physical region");
            for(int z=0;z<32;z++)for(int x=0;x<32;x++){
                var at=new ChunkPos(center.regionX()*32+x,center.regionZ()*32+z);
                if(!at.equals(center)&&file.hasChunk(at))throw new IOException("foreign managed runtime physical slot");
            }
            return file.read(center).orElse(null);
        }
    }
    private static ChunkNbtDocument full(byte[] bytes,ChunkPos center,SavedChunkFeed.Dimension bounds,SavedChunkTicks ticks)throws IOException{
        var doc=ChunkNbtDocument.read(bytes);
        var fields=doc.tag().children();
        if(!doc.position().equals(center)||!new StringTag("minecraft:full").equals(fields.get("status"))||
                !new IntTag(calcite.wire.MinecraftProtocol.DATA_VERSION).equals(fields.get("DataVersion"))||
                !new ByteTag((byte)1).equals(fields.get("isLightOn"))||
                fields.get("block_entities")!=null&&!(fields.get("block_entities") instanceof ListTag list&&list.elements().isEmpty()))
            throw new IOException("managed runtime requires plain current FULL");
        var queues=ticks.read(center,doc.tag());
        if(!queues.blocks().isEmpty()||!queues.fluids().isEmpty())throw new IOException("managed runtime refuses nonempty gameplay queues");
        SavedChunkFeed.decodeStock(doc,bounds);return doc;
    }
    private static Map<String,byte[]> logs(Path journal,boolean known)throws IOException{
        if(!Files.exists(journal,NOFOLLOW_LINKS))return Map.of();
        var rows=OfflineWorldRecovery.journals(journal,16<<20);
        try(var files=Files.list(journal)){
            for(var file:files.toList()){
                String leaf=file.getFileName().toString();
                // Exact inert native recovery archives are kept by the
                // existing saver, never reopened or moved by this owner.
                if(!rows.containsKey(leaf)&&!(known&&leaf.matches("applied-[0-9]{4}-[0-9]{2}-[0-9]{2}_[0-9]{2}-[0-9]{2}-[0-9]{2}-[0-9a-f]{32}")
                        &&Files.isDirectory(file,NOFOLLOW_LINKS)))
                    throw new IOException("foreign managed runtime journal contents");
            }
        }
        for(var name:rows.keySet())if(!name.matches("journal-[0-9]+\\.bin"))throw new IOException("foreign runtime journal writer");
        return rows;
    }
    static ManagedRuntimeLease open(Path root,Path folder,String name,CompoundTag descriptor,StockWorldGeneration generator,
            ChunkPos center,Path requested,FileLock lock,SavedChunkTicks ticks,Runnable release)throws IOException{
        if(!lock.isValid()||lock.isShared())throw new IOException("managed runtime requires exact exclusive lease");
        if(!name.equals(generator.dimension())||generator.seed()!=((LongTag)descriptor.children().get("seed")).value())
            throw new IOException("managed runtime generator differs");
        if(Math.abs((long)center.x())>1_800_000||Math.abs((long)center.z())>1_800_000)
            throw new IOException("managed runtime center outside bounds");
        exactShape(root,folder,descriptor);
        var stage=root.resolve(".calcite-java-managed-stages").resolve(ManagedRealmRollback.key(name)+".txt");
        ManagedRealmSnapshot.absent(stage);ManagedRealmSnapshot.absent(stage.resolveSibling(stage.getFileName()+".full"));
        var journal=requested.toAbsolutePath().normalize();
        if(journal.startsWith(root)||root.startsWith(journal))throw new IOException("managed runtime journal must be separate");
        for(var parent=journal;parent!=null;parent=parent.getParent())if(Files.exists(parent,NOFOLLOW_LINKS)&&!Files.isDirectory(parent,NOFOLLOW_LINKS))
            throw new IOException("managed runtime journal path not real");
        var region=folder.resolve("region");var receipt=receiptPath(root,name);
        var identity=("managed runtime v1\n"+name+"\n"+hash(Files.readAllBytes(folder.resolve("calcite-world.dat")))+"\n"+
            hash(journal.toString().getBytes(StandardCharsets.UTF_8))+"\n"+center.x()+" "+center.z()+"\n").getBytes(StandardCharsets.US_ASCII);
        boolean known=Files.exists(receipt,NOFOLLOW_LINKS);
        var before=physical(region,center);var pending=logs(journal,known);
        if(known){
            if(!Files.isDirectory(receipt.getParent(),NOFOLLOW_LINKS)||!Arrays.equals(identity,ManagedRealmRollback.read(receipt)))
                throw new IOException("managed runtime descriptor, center or journal differs");
        }else{
            if(before!=null||!pending.isEmpty())throw new IOException("unowned runtime terrain or journal");
            requireAbsent(root,name);
            RescueFilesystem.createDirectories(receipt.getParent());
            ManagedRealmRollback.durable(receipt,identity);RescueFilesystem.syncDirectory(receipt.getParent());
        }
        var bounds=new SavedChunkFeed.Dimension(generator.level().minY(),generator.level().height()/16,generator.sky());
        if(before!=null)full(before,center,bounds,ticks);
        byte[] newest=null;
        String key="dimensions/"+name.replace(':','/')+"/region/c."+center.x()+"."+center.z()+".chunk";
        for(var image:pending.values()){
            var read=RescueJournalFrames.read(image);
            if(read.problem()!=null||read.torn()!=0)throw new IOException("invalid managed runtime journal frame");
            for(var batch:read.batches())for(var record:batch.records()){
                if(record.kind()!=1||!record.key().equals(key))throw new IOException("foreign managed runtime journal row");
                var payload=record.payload();
                if(payload.length<5||ByteBuffer.wrap(payload).getInt()!=payload.length-4||payload[4]!=AnvilCompression.DEFLATE.id())
                    throw new IOException("wrong managed runtime terrain encoding");
                var raw=AnvilCompression.DEFLATE.decompress(Arrays.copyOfRange(payload,5,payload.length));
                full(raw,center,bounds,ticks);
                if(newest!=null&&!Arrays.equals(newest,raw)||before!=null&&!Arrays.equals(before,raw))
                    throw new IOException("stale or conflicting managed runtime journal row");
                newest=raw;
            }
        }
        var rescue=StockWorldRescue.open(root,journal,root.getFileName().toString(),16L<<20,lock);
        try{
            var restored=physical(region,center);
            if(!Arrays.equals(newest!=null?newest:before,restored))throw new IOException("managed runtime cold journal recovery differs");
            return new ManagedRuntimeLease(root,folder,name,descriptor,generator,center,journal,receipt,identity,lock,ticks,rescue,bounds,release);
        }catch(IOException|RuntimeException failed){try{rescue.close();}catch(IOException close){failed.addSuppressed(close);}throw failed;}
    }
    private ManagedRuntimeLease(Path root,Path folder,String name,CompoundTag descriptor,StockWorldGeneration generator,
            ChunkPos center,Path journal,Path receipt,byte[] identity,FileLock lock,SavedChunkTicks ticks,
            StockWorldRescue rescue,SavedChunkFeed.Dimension bounds,Runnable release){
        this.root=root;this.folder=folder;this.region=folder.resolve("region");this.name=name;this.descriptor=descriptor;
        this.generator=generator;this.center=center;this.journal=journal;this.receipt=receipt;this.identity=identity;
        this.lock=lock;this.ticks=ticks;this.rescue=rescue;this.bounds=bounds;this.release=release;
    }
    public StockWorldGeneration generator(){return generator;}
    public ChunkPos center(){return center;}
    public SavedChunkTicks ticks(){return ticks;}
    public PreparedWorldBorder border(){return new PreparedWorldBorder(PreparedWorldBorder.Settings.defaults(),29_999_984);}
    void witness(Cut cut){witness=cut;}
    private void active()throws IOException{
        if(closed||failed||!lock.isValid()||rescue.failure()!=null)throw new IOException("managed runtime owner closed or fenced");
        exactShape(root,folder,descriptor);
        if(!Arrays.equals(identity,ManagedRealmRollback.read(receipt)))throw new IOException("managed runtime receipt changed");
    }
    @Override public synchronized Optional<TicketedStockChunks.BorderProbe> borderProbe(){
        return Optional.of(at->{synchronized(this){active();return !at.equals(center)||physical(region,center)==null;}});
    }
    @Override public synchronized List<ChunkNbtDocument> neighbors(ChunkPos position)throws IOException{
        active();var row=physical(region,center);
        return row==null?List.of():List.of(full(row,center,bounds,ticks));
    }
    @Override public synchronized Optional<FreshStockLighting.Full> load(ChunkPos at)throws IOException{
        active();if(!at.equals(center))return Optional.empty();byte[] row=physical(region,center);
        if(row==null)return Optional.empty();var doc=full(row,center,bounds,ticks);
        return Optional.of(new FreshStockLighting.Full(SavedChunkFeed.decodeStock(doc,bounds).packet(),ticks.read(at,doc.tag()),doc));
    }
    @Override public synchronized Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos at,FreshStockLighting.Generated body,AtomicBoolean permitted)throws IOException{
        return publishForTicket(at,body,permitted,unused->{});
    }
    @Override public synchronized Optional<FreshStockLighting.Full> publishForTicket(ChunkPos at,FreshStockLighting.Generated body,
            AtomicBoolean permitted,java.util.function.Consumer<Boolean> origin)throws IOException{
        active();if(!permitted.get())return Optional.empty();
        if(!at.equals(center))throw new IOException("managed runtime ticket outside exact owned center");
        var existing=load(at);if(existing.isPresent()){origin.accept(false);return existing;}
        if(!body.entities().isEmpty()||!body.pois().isEmpty())throw new IOException("managed runtime generation requires unsupported sidecars");
        var doc=full(body.document().bytes(),center,bounds,ticks);
        var compressed=AnvilCompression.DEFLATE.compress(doc.bytes());
        if(compressed.length>900000)throw new IOException("managed runtime terrain exceeds inline owner");
        long time=RescueJournalPlan.terrainTime(at,doc.tag().children());
        try{
            rescue.managedTerrainBatch(region,List.of(new StockWorldRescue.TerrainImage(at,doc.tag(),compressed)),time);
            appended=true;
            if(witness!=null)witness.appended();
            try(var file=AnvilRegionFile.open(region,at.regionX(),at.regionZ(),true)){
                if(file.hasChunk(at)||!file.diagnostics().isEmpty())throw new IOException("managed runtime region changed before publication");
                file.writePreflightCompressed(at,compressed,AnvilCompression.DEFLATE,(int)java.time.Instant.now().getEpochSecond());
                file.force();
            }
            RescueFilesystem.syncDirectory(region);
            if(!Arrays.equals(doc.bytes(),physical(region,center)))throw new IOException("managed runtime physical body differs");
            origin.accept(true);return load(at);
        }catch(IOException|RuntimeException failure){failed=true;throw failure;}
    }
    @Override public synchronized void save(ChunkPos at,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean permitted)throws IOException{
        active();if(!at.equals(center)||!Arrays.equals(before.bytes(),after.bytes()))
            throw new IOException("managed runtime does not admit mutable gameplay");
    }
    @Override public synchronized void close()throws IOException{
        if(closed)return;closed=true;
        try(rescue){
            if(failed||!lock.isValid()||appended&&!rescue.finishFullSave(lock))throw new IOException("managed runtime journal retained after incomplete drain");
        }finally{release.run();}
    }
}
