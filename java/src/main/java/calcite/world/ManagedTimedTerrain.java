package calcite.world;

import calcite.game.ScheduledBlockTicks.Saved;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.nio.file.Path;
import java.util.*;

/** Existing physical current FULL cut with no new generation or mutable
 * blocks. The native queue owner may age future work during real resident
 * turns; checkpoint the exact reduced delays, never execute an unsupported
 * due callback or discard a scheduled row. */
final class ManagedTimedTerrain {
    private final Path region;
    private final ChunkPos center;
    private final Set<ChunkPos> allowed;
    private final SavedChunkTicks codec;
    private final Map<ChunkPos,byte[]> original;
    private final Map<ChunkPos,SavedChunkTicks.Queues> queues=new LinkedHashMap<>();
    private final Map<ChunkPos,Long> unpacked=new HashMap<>();
    private final Map<ChunkPos,Integer> earliest=new HashMap<>();
    private final Map<ChunkPos,StockWorldRescue.TerrainImage> staged=new LinkedHashMap<>();
    private final long age;
    private boolean published;
    ManagedTimedTerrain(Path region,ChunkPos center,Set<ChunkPos> allowed,SavedChunkTicks codec)throws IOException{
        this.region=region;this.center=center;this.allowed=allowed;this.codec=codec;
        original=ManagedRuntimeLease.physicalRows(region,center,allowed);
        if(!original.keySet().equals(allowed))throw new IOException("adopted managed Overworld requires every existing FULL dependency");
        long max=0;
        for(var entry:original.entrySet()){
            var doc=ChunkNbtDocument.read(entry.getValue());var time=RescueJournalPlan.terrainTime(entry.getKey(),doc.tag().children());
            if(time<0||time>Long.MAX_VALUE-1000)throw new IOException("invalid adopted terrain age");
            max=Math.max(max,time);var pending=codec.read(entry.getKey(),doc.tag());
            int first=Integer.MAX_VALUE;
            for(var row:all(pending)){if(row.delay()<=0)throw new IOException("adopted resident terrain contains due gameplay work");first=Math.min(first,row.delay());}
            if(first!=Integer.MAX_VALUE)earliest.put(entry.getKey(),first);
            queues.put(entry.getKey(),pending);
        }
        age=max;
    }
    long age(){return age;}
    private static List<Saved> all(SavedChunkTicks.Queues queues){
        var out=new ArrayList<Saved>(queues.blocks().size()+queues.fluids().size());out.addAll(queues.blocks());out.addAll(queues.fluids());return out;
    }
    void unpacked(ChunkPos at,long gameTime)throws IOException{
        if(!allowed.contains(at)||gameTime<age)throw new IOException("adopted queue unpack outside exact owner");
        unpacked.putIfAbsent(at,gameTime);
    }
    void beforeTurn(long time)throws IOException{
        if(published||time<age||time>Long.MAX_VALUE-1000)throw new IOException("adopted resident age or checkpoint already retired");
        for(var entry:earliest.entrySet()){
            long base=unpacked.getOrDefault(entry.getKey(),time);
            if(time-base>=entry.getValue())throw new IOException("adopted resident turn would execute unsupported due block/fluid work");
        }
    }
    private SavedChunkTicks.Queues reduced(ChunkPos at,long time)throws IOException{
        var old=queues.get(at);if(old==null)throw new IOException("foreign adopted scheduled queue");
        long elapsed=unpacked.containsKey(at)?time-unpacked.get(at):0;
        if(elapsed<0||elapsed>120)throw new IOException("adopted queue delay outside one real drain");
        return new SavedChunkTicks.Queues(reduce(old.blocks(),elapsed),reduce(old.fluids(),elapsed));
    }
    private static List<Saved> reduce(List<Saved> rows,long elapsed)throws IOException{
        if(elapsed==0)return rows;
        var out=new ArrayList<Saved>(rows.size());
        for(var row:rows){long remaining=row.delay()-elapsed;if(remaining<=0)throw new IOException("adopted due queue cannot be staged");
            out.add(new Saved(row.kind(),row.position(),(int)remaining,row.priority()));}
        return List.copyOf(out);
    }
    void stage(ChunkPos at,SavedChunkTicks.Queues actual,long time)throws IOException{
        if(published)throw new IOException("adopted scheduled terrain already published");
        var expected=reduced(at,time);
        if(!actual.equals(expected))throw new IOException("actual adopted queue projection differs from elapsed native delays");
        if(actual.equals(queues.get(at)))return;
        var doc=ChunkNbtDocument.read(original.get(at));var fields=new LinkedHashMap<>(doc.tag().children());
        fields.putAll(codec.pack(time,actual).children());var next=doc.withTag(new CompoundTag(fields));
        var image=new StockWorldRescue.TerrainImage(at,next.tag(),AnvilCompression.DEFLATE.compress(next.bytes()));
        if(image.deflate().length>900000)throw new IOException("adopted queue checkpoint exceeds inline owner");
        var previous=staged.putIfAbsent(at,image);
        if(previous!=null&&!Arrays.equals(previous.deflate(),image.deflate()))throw new IOException("adopted queue checkpoint changed after staging");
    }
    Map<ChunkPos,StockWorldRescue.TerrainImage> images(long time)throws IOException{
        if(published)return Map.of();
        for(var at:allowed)if(!reduced(at,time).equals(queues.get(at))&&!staged.containsKey(at))
            throw new IOException("missing actual adopted scheduled queue checkpoint");
        return Collections.unmodifiableMap(staged);
    }
    Map<ChunkPos,byte[]> compressed(long time)throws IOException{
        var out=new LinkedHashMap<ChunkPos,byte[]>();images(time).forEach((at,image)->out.put(at,image.deflate()));return out;
    }
    void publish(long time)throws IOException{
        var images=images(time);if(images.isEmpty())return;
        var before=ManagedRuntimeLease.physicalRows(region,center,allowed);
        if(!before.keySet().equals(original.keySet()))throw new IOException("adopted terrain before-image slots changed");
        for(var row:before.entrySet())if(!Arrays.equals(row.getValue(),original.get(row.getKey())))throw new IOException("adopted terrain before-image changed");
        try(var file=AnvilRegionFile.open(region,center.regionX(),center.regionZ(),false)){
            if(!file.diagnostics().isEmpty())throw new IOException("adopted region is no longer exact");
            for(var image:images.values())file.writePreflightCompressed(image.position(),image.deflate(),AnvilCompression.DEFLATE,(int)java.time.Instant.now().getEpochSecond());
            file.force();
        }
        RescueFilesystem.syncDirectory(region);
        var after=ManagedRuntimeLease.physicalRows(region,center,allowed);
        if(!after.keySet().equals(original.keySet()))throw new IOException("adopted terrain checkpoint slots differ");
        for(var row:after.entrySet()){
            var expected=images.get(row.getKey());byte[] raw=expected==null?original.get(row.getKey()):AnvilCompression.DEFLATE.decompress(expected.deflate());
            if(!Arrays.equals(raw,row.getValue()))throw new IOException("adopted terrain checkpoint differs");
        }
        published=true;
    }
}
