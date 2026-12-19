package calcite.world;

import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.Tag;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Reconcile the POI sidecar when a live column changes block states. */
final class StockPoiUpdates {
    private StockPoiUpdates() {}
    private record Pos(int x,int y,int z) {}
    private record Change(Pos pos,int before,int after) {}
    record Plan(Path directory,ChunkPos pos,byte[] before,byte[] after) {
        void write(int timestamp)throws IOException {
            try(var file=AnvilRegionFile.open(directory,pos.regionX(),pos.regionZ(),true)) {
                if(!file.diagnostics().isEmpty())throw new IOException("unsafe POI region");
                var current=file.read(pos).orElse(null);
                if(!Arrays.equals(current,before))throw new IOException("POI section changed after preparation");
                file.write(pos,after,AnvilCompression.DEFLATE,timestamp);
            }
        }
    }

    static Optional<Plan> prepare(Path directory,ChunkNbtDocument before,ChunkNbtDocument after,
                                  int minSection,int sectionCount)throws IOException {
        var pos=before.position();
        var changes=new ArrayList<Change>();
        var oldSections=sections(before);
        var newSections=sections(after);
        var ys=new java.util.TreeSet<Integer>();
        ys.addAll(oldSections.keySet()); ys.addAll(newSections.keySet());
        for(int y:ys) {
            if(y<minSection||y>=minSection+sectionCount)continue;
            var old=oldSections.get(y);var next=newSections.get(y);
            if(java.util.Objects.equals(old==null?null:old.tag().children().get("block_states"),
                    next==null?null:next.tag().children().get("block_states")))continue;
            var a=palette(old);var b=palette(next);
            for(int i=0;i<4096;i++) {
                int from=StockPoiStates.type(a==null?0:a.get(i)),to=StockPoiStates.type(b==null?0:b.get(i));
                if(from!=to)changes.add(new Change(new Pos((pos.x()<<4)+(i&15),(y<<4)+(i>>8),
                        (pos.z()<<4)+((i>>4)&15)),from,to));
            }
        }
        if(changes.isEmpty())return Optional.empty();
        byte[] original=VoidChunkFrontier.read(directory,pos).orElse(null);
        CompoundTag root=original==null?null:ChunkSidecarNbt.read(original);
        var records=new HashMap<Integer,LinkedHashMap<Pos,PoiChunkData.Record>>();
        if(root!=null) {
            var decoded=PoiChunkData.readCurrent(minSection,sectionCount,root);
            if(!decoded.diagnostics().isEmpty())throw new IOException("invalid saved POI records");
            for(var entry:decoded.chunk().sections().entrySet()) {
                if(!entry.getValue().valid())throw new IOException("unverified saved POI section");
                var rows=new LinkedHashMap<Pos,PoiChunkData.Record>();
                for(var r:entry.getValue().records())rows.put(new Pos(r.x(),r.y(),r.z()),r);
                records.put(entry.getKey(),rows);
            }
        } else {
            // A missing sidecar is legal. Reconstruct untouched POIs from the old terrain.
            for(var entry:oldSections.entrySet()) {
                int y=entry.getKey();
                if(y<minSection||y>=minSection+sectionCount)continue;
                var palette=palette(entry.getValue());
                if(palette==null)continue;
                for(int i=0;i<4096;i++) {
                    int type=StockPoiStates.type(palette.get(i));
                    if(type<0)continue;
                    var at=new Pos((pos.x()<<4)+(i&15),(y<<4)+(i>>8),(pos.z()<<4)+((i>>4)&15));
                    records.computeIfAbsent(y,k->new LinkedHashMap<>()).put(at,StockPoiStates.record(at.x,at.y,at.z,type));
                }
            }
        }
        for(var change:changes) {
            var at=change.pos;
            var rows=records.computeIfAbsent(at.y>>4,k->new LinkedHashMap<>());
            var prior=rows.get(at);
            if(change.before>=0&&(prior==null||!prior.type().equals(StockPoiStates.name(change.before))))
                throw new IOException("saved POI does not match terrain at "+at);
            if(change.before<0&&prior!=null)throw new IOException("unexpected saved POI at "+at);
            rows.remove(at);
            if(change.after>=0)rows.put(at,StockPoiStates.record(at.x,at.y,at.z,change.after));
        }
        var sections=new HashMap<Integer,PoiChunkData.Section>();
        records.forEach((y,rows)->sections.put(y,new PoiChunkData.Section(true,List.copyOf(rows.values()))));
        var written=PoiChunkData.writeCurrent(new PoiChunkData.Chunk(minSection,sectionCount,sections));
        var fields=new LinkedHashMap<String,Tag>(root==null?Map.of():root.children());
        var fresh=(CompoundTag)written.children().get("Sections");
        var merged=new LinkedHashMap<String,Tag>();
        if(fields.get("Sections") instanceof CompoundTag prior)merged.putAll(prior.children());
        for(var entry:fresh.children().entrySet()) {
            var replacement=(CompoundTag)entry.getValue();
            var section=new LinkedHashMap<String,Tag>();
            if(merged.get(entry.getKey()) instanceof CompoundTag prior)section.putAll(prior.children());
            section.putAll(replacement.children());
            merged.put(entry.getKey(),new CompoundTag(section));
        }
        fields.putAll(written.children());fields.put("Sections",new CompoundTag(merged));
        return Optional.of(new Plan(directory,pos,original,ChunkSidecarNbt.write(new CompoundTag(fields))));
    }

    private static Map<Integer,ChunkSectionNbt> sections(ChunkNbtDocument document) {
        var result=new HashMap<Integer,ChunkSectionNbt>();
        for(var s:document.sections())if(result.put(s.y(),s)!=null)throw new IllegalArgumentException("duplicate section");
        return result;
    }
    private static RuntimePalette palette(ChunkSectionNbt section) {
        return section==null?null:section.palette(RuntimePalette.Kind.BLOCK_STATES,
                VanillaWorldRegistries.v26_4_1().blockStates()).orElse(null);
    }
}
