package calcite.world;

import calcite.game.ScheduledBlockTicks.Saved;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.nio.file.Path;
import java.util.*;

/** Existing physical current FULL cut with no new generation. Future queues
 * age during real resident turns, and exact admitted native scheduled block
 * callbacks may edit the held terrain. All changes are staged with the actual
 * pending queues for the compound checkpoint; unsupported work never runs. */
final class ManagedTimedTerrain {
    private final Path region;
    private final ChunkPos center;
    private final Set<ChunkPos> allowed;
    private final SavedChunkTicks codec;
    private final Map<ChunkPos,byte[]> original;
    private final Map<ChunkPos,SavedChunkTicks.Queues> queues=new LinkedHashMap<>(),pending=new LinkedHashMap<>();
    private final Map<ChunkPos,ChunkNbtDocument> edited=new LinkedHashMap<>();
    private Saved activeBlock;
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
            queues.put(entry.getKey(),pending);this.pending.put(entry.getKey(),pending);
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
    List<Saved> beforeTurn(long time)throws IOException{
        if(published||activeBlock!=null||time<age||time>Long.MAX_VALUE-1000)throw new IOException("adopted resident age or checkpoint already retired");
        var due=new ArrayList<Saved>();
        for(var entry:earliest.entrySet()){
            long elapsed=time-unpacked.getOrDefault(entry.getKey(),time);
            if(elapsed<entry.getValue())continue;
            var rows=pending.get(entry.getKey());
            for(var row:rows.fluids())if(row.delay()<=elapsed)throw new IOException("adopted resident turn would execute unsupported due block/fluid work");
            for(var row:rows.blocks())if(row.delay()<=elapsed){
                if(row.delay()!=elapsed||due.size()>=64)throw new IOException("adopted due block batch exceeds exact private owner");
                due.add(row);
            }
        }
        return List.copyOf(due);
    }
    void beginBlock(Saved row,long time)throws IOException{
        if(activeBlock!=null)throw new IOException("managed scheduled block already active");
        var at=new ChunkPos(row.position().x()>>4,row.position().z()>>4);
        if(!pending.get(at).blocks().contains(row)||time-unpacked.get(at)!=row.delay())throw new IOException("managed due block no longer exact");
        activeBlock=row;
    }
    void completedBlock(Saved row,calcite.game.BlockPos added,int kind,long time)throws IOException{
        if(!row.equals(activeBlock))throw new IOException("foreign managed block result");
        var at=new ChunkPos(row.position().x()>>4,row.position().z()>>4);
        var old=pending.get(at);var blocks=new ArrayList<>(old.blocks());
        if(!blocks.remove(row))throw new IOException("managed block queue receipt missing");
        pending.put(at,new SavedChunkTicks.Queues(blocks,old.fluids()));refreshEarliest(at);
        if(added!=null){
            var receiver=new ChunkPos(added.x()>>4,added.z()>>4);var existing=pending.get(receiver);
            if(existing==null||!unpacked.containsKey(receiver))throw new IOException("managed scheduled receiver not unpacked");
            if(existing.blocks().stream().noneMatch(t->t.position().equals(added)&&t.kind()==kind)){
                var next=new ArrayList<>(existing.blocks());next.add(new Saved(kind,added,Math.toIntExact(time-unpacked.get(receiver)+4),0));
                pending.put(receiver,new SavedChunkTicks.Queues(next,existing.fluids()));refreshEarliest(receiver);
            }
        }
        activeBlock=null;
    }
    private void refreshEarliest(ChunkPos at){
        int first=Integer.MAX_VALUE;for(var row:all(pending.get(at)))first=Math.min(first,row.delay());
        if(first==Integer.MAX_VALUE)earliest.remove(at);else earliest.put(at,first);
    }
    void edit(ChunkPos at,ChunkNbtDocument before,ChunkNbtDocument after)throws IOException{
        if(activeBlock==null||published||!allowed.contains(at)||Math.abs(at.x()-(activeBlock.position().x()>>4))>1||Math.abs(at.z()-(activeBlock.position().z()>>4))>1)
            throw new IOException("managed mutable terrain outside actual admitted block callback");
        var current=edited.get(at);byte[] expected=current==null?original.get(at):current.bytes();
        if(!Arrays.equals(before.bytes(),expected)||!before.position().equals(after.position()))throw new IOException("managed scheduled terrain before-image differs");
        var prior=new LinkedHashMap<>(before.tag().children());var next=new LinkedHashMap<>(after.tag().children());
        for(String key:List.of("sections","Heightmaps","LastUpdate")){prior.remove(key);next.remove(key);}
        if(!prior.equals(next))throw new IOException("managed scheduled callback changed unrelated saved terrain facts");
        edited.put(at,after);
    }
    private SavedChunkTicks.Queues reduced(ChunkPos at,long time)throws IOException{
        var old=pending.get(at);if(old==null)throw new IOException("foreign adopted scheduled queue");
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
        if(actual.equals(queues.get(at))&&!edited.containsKey(at))return;
        var doc=edited.containsKey(at)?edited.get(at):ChunkNbtDocument.read(original.get(at));var fields=new LinkedHashMap<>(doc.tag().children());
        fields.putAll(codec.pack(time,actual).children());var next=doc.withTag(new CompoundTag(fields));
        var image=new StockWorldRescue.TerrainImage(at,next.tag(),AnvilCompression.DEFLATE.compress(next.bytes()));
        if(image.deflate().length>900000)throw new IOException("adopted queue checkpoint exceeds inline owner");
        var previous=staged.putIfAbsent(at,image);
        if(previous!=null&&!Arrays.equals(previous.deflate(),image.deflate()))throw new IOException("adopted queue checkpoint changed after staging");
    }
    Map<ChunkPos,StockWorldRescue.TerrainImage> images(long time)throws IOException{
        if(published)return Map.of();
        for(var at:allowed)if(!staged.containsKey(at)){
            var exact=reduced(at,time);if(!exact.equals(queues.get(at)))throw new IOException("missing actual adopted scheduled queue checkpoint");
            if(edited.containsKey(at))stage(at,exact,time);
        }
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
