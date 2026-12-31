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
    private record Pos(int x,int y,int z) {
        int key(){return ((x&15)<<8)|((z&15)<<4)|(y&15);}
    }
    private record Change(Pos pos,int before,int after) {}
    private record RecordKey(int x,int y,int z,String type) {}
    record Plan(Path directory,ChunkPos pos,byte[] before,byte[] after,boolean ordinaryCheckpoint,boolean ordinaryAddition) {
        Plan(Path directory,ChunkPos pos,byte[] before,byte[] after){this(directory,pos,before,after,false,false);}
        Plan(Path directory,ChunkPos pos,byte[] before,byte[] after,boolean ordinaryCheckpoint){
            this(directory,pos,before,after,ordinaryCheckpoint,false);
        }
        void write(int timestamp,Runnable beginWrite)throws IOException {
            if(java.nio.file.Files.notExists(directory.resolve(pos.regionFilename()),java.nio.file.LinkOption.NOFOLLOW_LINKS))
                beginWrite.run();
            try(var file=AnvilRegionFile.open(directory,pos.regionX(),pos.regionZ(),true)) {
                if(!file.diagnostics().isEmpty())throw new IOException("unsafe POI region");
                var current=file.read(pos).orElse(null);
                if(!Arrays.equals(current,before))throw new IOException("POI section changed after preparation");
                beginWrite.run();
                file.write(pos,after,AnvilCompression.DEFLATE,timestamp);
            }
        }
    }

    /** Only same-region, bounded, existing inline repairs. This original
     * unjournaled prefix uses durable body/header/close; the separate ordinary
     * journaled ready cut has its own explicit final fence. Stop at every
     * boundary so an ordinary direct error still preserves its exact prefix. */
    static int checkpointPrefix(java.util.Iterator<Plan> pending,int timestamp,Runnable beginWrite)throws IOException{
        Plan first=pending.next();
        if(!first.ordinaryCheckpoint()||!pending.hasNext())return 0;
        var rows=new ArrayList<Plan>(16);
        rows.add(first);
        long bytes=first.before().length+(long)first.after().length;
        while(pending.hasNext()&&rows.size()<32){
            var p=pending.next();
            if(!p.ordinaryCheckpoint()||!p.directory().equals(first.directory())
                    ||p.pos().regionX()!=first.pos().regionX()||p.pos().regionZ()!=first.pos().regionZ())break;
            bytes+=p.before().length+(long)p.after().length;
            if(bytes>(4L<<20))break;
            rows.add(p);
        }
        if(rows.size()<2)return 0;
        Path directory=first.directory();
        if(!java.nio.file.Files.isRegularFile(directory.resolve(first.pos().regionFilename()),java.nio.file.LinkOption.NOFOLLOW_LINKS))
            return 0;
        try(var file=AnvilRegionFile.openExistingDurable(directory,first.pos().regionX(),first.pos().regionZ())){
            if(!file.diagnostics().isEmpty())return 0;
            var packed=new ArrayList<AnvilRegionFile.EncodedChunk>(rows.size());
            for(var p:rows){
                var at=p.pos();
                // Stale or unreadable rows must fail through their original
                // scalar write, only after the preceding accepted rows retire.
                try{
                    if(!file.hasChunk(at)||file.isExternal(at)
                            ||!java.nio.file.Files.notExists(directory.resolve(at.externalFilename()),java.nio.file.LinkOption.NOFOLLOW_LINKS)
                            ||!Arrays.equals(file.read(at).orElse(null),p.before()))break;
                }
                catch(IOException unreadable){break;}
                var body=AnvilCompression.DEFLATE.compress(p.after());
                if((body.length+5L+AnvilRegionFile.SECTOR_BYTES-1)/AnvilRegionFile.SECTOR_BYTES>=256)break;
                packed.add(new AnvilRegionFile.EncodedChunk(at,body));
            }
            if(packed.size()<2)return 0;
            beginWrite.run();
            file.writePreflightBatch(packed,AnvilCompression.DEFLATE,timestamp);
            return packed.size(); // try-with-resources closes/fences before caller retires anything
        }
    }

    record StartupPoi(CompoundTag raw,CompoundTag root,PoiChunkData.Loaded decoded){}
    static StartupSidecarRead<StartupPoi> captureStartup(Path directory,ChunkPos pos,int minSection,int count,long remaining)throws IOException{
        return captureStartup(directory,pos,minSection,count,remaining,null);
    }
    static StartupSidecarRead<StartupPoi> captureStartup(Path directory,ChunkPos pos,int minSection,int count,long remaining,
            StartupRegionReads scope)throws IOException{
        return StartupSidecarRead.capture(directory,pos,remaining,bytes->{
            var raw=ChunkSidecarNbt.read(bytes);
            if(PoiChunkData.storedVersion(raw)!=calcite.wire.MinecraftProtocol.DATA_VERSION)return null;
            return new StartupPoi(raw,raw,PoiChunkData.loadCurrent(minSection,count,raw));
        },scope);
    }
    /** Read the sidecar with its own version and check unverified sections against disk terrain. */
    static Optional<Plan> load(Path directory,ChunkPos pos,int minSection,int sectionCount,
                               List<ChunkSectionNbt> diskSections)throws IOException {
        return load(directory,pos,minSection,sectionCount,diskSections,null,null);
    }
    static Optional<Plan> load(Path directory,ChunkPos pos,int minSection,int sectionCount,List<ChunkSectionNbt> diskSections,
                               StartupSidecarRead<StartupPoi> early,StartupSidecarRead.Stats stats)throws IOException {
        StartupSidecarRead.Resolved<StartupPoi> current=null;
        if(early!=null){
            try{current=early.revalidate(directory,pos);}catch(IOException changed){/* existing read path judges changed source */}
            stats.consume(early,current!=null&&current.reused());
        }
        byte[] original=current==null?VoidChunkFrontier.read(directory,pos).orElse(null):current.raw();
        if(current!=null&&current.reused()){
            var decoded=current.decoded();
            return reconcile(directory,pos,minSection,sectionCount,diskSections,original,decoded.raw(),decoded.root(),decoded.decoded());
        }
        CompoundTag raw=original==null?null:ChunkSidecarNbt.read(original);
        CompoundTag root=raw==null?null:PoiChunkData.upgrade(raw);
        PoiChunkData.Loaded decoded;
        try { decoded=PoiChunkData.loadCurrent(minSection,sectionCount,root); }
        catch(IllegalArgumentException failure){throw new IOException("unsupported POI data at "+pos,failure);}
        return reconcile(directory,pos,minSection,sectionCount,diskSections,original,raw,root,decoded);
    }
    private static Optional<Plan> reconcile(Path directory,ChunkPos pos,int minSection,int sectionCount,
            List<ChunkSectionNbt> diskSections,byte[] original,CompoundTag raw,CompoundTag root,
            PoiChunkData.Loaded decoded)throws IOException{
        var sections=new HashMap<Integer,PoiChunkData.Slots>();
        boolean dirty=false;
        for(var entry:decoded.sections().entrySet()){
            sections.put(entry.getKey(),entry.getValue().slots());
            if(!entry.getValue().valid()||!decoded.diagnostics().isEmpty()
                    ||raw!=null&&PoiChunkData.storedVersion(raw)<calcite.wire.MinecraftProtocol.DATA_VERSION)dirty=true;
        }
        var valid=new java.util.HashSet<Integer>();
        decoded.sections().forEach((y,s)->{if(s.valid())valid.add(y);});
        var terrain=new HashMap<Integer,ChunkSectionNbt>();
        for(var section:diskSections)terrain.put(section.y(),section);
        for(int y=minSection;y<minSection+sectionCount;y++){
            if(valid.contains(y))continue;
            var palette=palette(terrain.get(y));
            var previous=sections.get(y);
            if(previous==null&&palette==null)continue;
            // Keep the native table capacity even when the terrain contains
            // fewer points now; previous remains the record lookup witness.
            var refreshed=previous==null?new PoiChunkData.Slots():previous.emptyAtCapacity();
            boolean hasPoints=palette!=null&&palette.counts().stream().anyMatch(c->StockPoiStates.type(c.value())>=0);
            // Native Section.may_have_pois is also true for a registry
            // palette even when none of its cells are currently a POI.
            // Such an empty valid section is held and included on a later
            // dirty chunk write, but does not alone make the chunk dirty.
            boolean may=hasPoints||palette!=null&&palette.bits()>8;
            if(hasPoints)for(int z=0;z<16;z++)for(int localY=0;localY<16;localY++)for(int x=0;x<16;x++){
                int type=StockPoiStates.type(palette.get(x,localY,z));
                if(type<0)continue;
                var next=StockPoiStates.record((pos.x()<<4)+x,(y<<4)+localY,(pos.z()<<4)+z,type);
                var prior=previous==null?null:previous.get(next.key());
                refreshed.putNew(prior==null?next:prior);
                if(previous==null)dirty=true;
            }
            if(previous!=null)dirty=true;
            if(previous!=null||may)sections.put(y,refreshed);
        }
        if(!dirty)return Optional.empty();
        var target=encode(root,minSection,sectionCount,sections);
        // Missing/external, migrated, malformed and extension-bearing rows keep
        // the previous single-slot path. Match the exact native current codec;
        // its ordering, not just the incoming size or tag names, is the proof.
        boolean ordinary=raw!=null&&original.length<=256*1024&&target.length<=256*1024
                &&PoiChunkData.storedVersion(raw)==calcite.wire.MinecraftProtocol.DATA_VERSION
                &&decoded.diagnostics().isEmpty()
                &&canonicalCheckpoint(original,minSection,sectionCount,decoded);
        return Optional.of(new Plan(directory,pos,original,target,ordinary));
    }

    private static boolean canonicalCheckpoint(byte[] raw,int min,int count,PoiChunkData.Loaded held)throws IOException{
        var rows=new HashMap<Integer,PoiChunkData.Section>();
        held.sections().forEach((y,s)->rows.put(y,new PoiChunkData.Section(s.valid(),s.slots().writeOrder())));
        return Arrays.equals(raw,ChunkSidecarNbt.write(PoiChunkData.writeCurrent(new PoiChunkData.Chunk(min,count,rows))));
    }

    static Optional<Plan> prepare(Path directory,ChunkNbtDocument before,ChunkNbtDocument after,
                                  int minSection,int sectionCount,List<ChunkSectionNbt> diskSections,
                                  Plan staged)throws IOException {
        return prepare(directory,before,after,minSection,sectionCount,diskSections,staged,false);
    }
    static Optional<Plan> prepare(Path directory,ChunkNbtDocument before,ChunkNbtDocument after,
                                  int minSection,int sectionCount,List<ChunkSectionNbt> diskSections,
                                  Plan staged,boolean proveAddition)throws IOException {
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
        // A repair discovered on load remains queued for the POI checkpoint. An unrelated
        // terrain save must not publish it. Edits below incorporate the staged repair.
        if(changes.isEmpty())return Optional.empty();
        byte[] original=staged==null?VoidChunkFrontier.read(directory,pos).orElse(null):staged.before();
        byte[] source=staged==null?original:staged.after();
        CompoundTag root=source==null?null:PoiChunkData.upgrade(ChunkSidecarNbt.read(source));
        // Native POI storage treats omitted sections as unlisted, then checks the disk terrain.
        Tag savedSections=root==null?null:root.children().get("Sections");
        if(savedSections!=null&&!(savedSections instanceof CompoundTag))
            throw new IOException("invalid saved POI section map");
        var records=PoiChunkData.editableCurrent(minSection,sectionCount,root);
        // Generated columns never enter the native disk consistency scan.
        for(var section:diskSections) {
            int y=section.y();
            if(y<minSection||y>=minSection+sectionCount||records.containsKey(y))continue;
            var palette=palette(section);
            if(palette==null)continue;
            if(palette.bits()>8)records.put(y,new PoiChunkData.Slots());
            for(int z=0;z<16;z++)for(int localY=0;localY<16;localY++)for(int x=0;x<16;x++) {
                int type=StockPoiStates.type(palette.get(x,localY,z));
                if(type<0)continue;
                var record=StockPoiStates.record((pos.x()<<4)+x,(y<<4)+localY,(pos.z()<<4)+z,type);
                records.computeIfAbsent(y,k->new PoiChunkData.Slots()).putNew(record);
            }
        }
        for(var change:changes) {
            var at=change.pos;
            var rows=records.computeIfAbsent(at.y>>4,k->new PoiChunkData.Slots());
            var prior=rows.get(at.key());
            if(change.before>=0&&(prior==null||!prior.type().equals(StockPoiStates.name(change.before))
                    ||prior.x()!=at.x||prior.y()!=at.y||prior.z()!=at.z))
                throw new IOException("saved POI does not match terrain at "+at);
            if(change.before<0&&prior!=null)throw new IOException("unexpected saved POI at "+at);
            rows.remove(at.key());
            if(change.after>=0)rows.putNew(StockPoiStates.record(at.x,at.y,at.z,change.after));
        }
        byte[] target=encode(root,minSection,sectionCount,records);
        boolean addition=proveAddition&&staged==null&&changes.size()==1&&changes.getFirst().before()<0
                &&StockPoiStates.dryWorkstation(changes.getFirst().after())
                &&exactOrdinaryAddition(original,target,minSection,sectionCount,before,after,changes.getFirst());
        return Optional.of(new Plan(directory,pos,original,target,false,addition));
    }

    /** Existing current inline canonical POI section, exactly one positive
     * workstation row, no extension, new section, replacement or clear.
     * An ordinary source outside this proof keeps its previous save route. */
    private static boolean exactOrdinaryAddition(byte[] before,byte[] after,int min,int count,
                                                  ChunkNbtDocument beforeTerrain,ChunkNbtDocument afterTerrain,Change change) {
        if(before==null||before.length>256*1024||after.length>256*1024)return false;
        try{
            var original=ChunkSidecarNbt.read(before);var next=ChunkSidecarNbt.read(after);
            if(PoiChunkData.storedVersion(original)!=calcite.wire.MinecraftProtocol.DATA_VERSION
                    ||PoiChunkData.storedVersion(next)!=calcite.wire.MinecraftProtocol.DATA_VERSION)return false;
            var a=PoiChunkData.readCurrent(min,count,original);var b=PoiChunkData.readCurrent(min,count,next);
            if(!a.diagnostics().isEmpty()||!b.diagnostics().isEmpty()
                    ||!a.chunk().sections().keySet().equals(b.chunk().sections().keySet())
                    ||!a.chunk().sections().containsKey(change.pos().y()>>4)
                    ||!Arrays.equals(before,ChunkSidecarNbt.write(PoiChunkData.writeCurrent(a.chunk())))
                    ||!Arrays.equals(after,ChunkSidecarNbt.write(PoiChunkData.writeCurrent(b.chunk()))))return false;
            var prior=healthyRows(a.chunk(),beforeTerrain);var updated=healthyRows(b.chunk(),afterTerrain);
            if(prior==null||updated==null||prior.containsKey(change.pos()))return false;
            var at=change.pos();
            return StockPoiStates.record(at.x(),at.y(),at.z(),change.after()).equals(updated.remove(at))
                    &&updated.equals(prior);
        }catch(IOException|IllegalArgumentException invalid){return false;}
    }

    private static Map<Pos,PoiChunkData.Record> healthyRows(PoiChunkData.Chunk chunk,ChunkNbtDocument terrain){
        var position=terrain.position();
        var out=new HashMap<Pos,PoiChunkData.Record>();
        for(var section:chunk.sections().entrySet()){
            if(!section.getValue().valid())return null;
            for(var record:section.getValue().records()){
                if((record.x()>>4)!=position.x()||(record.z()>>4)!=position.z()||(record.y()>>4)!=section.getKey()
                        ||record.freeTickets()<0||record.freeTickets()>StockPoiStates.tickets(record.type())
                        ||out.put(new Pos(record.x(),record.y(),record.z()),record)!=null)return null;
            }
        }
        // Validate the actual already held stock block palette in both
        // before/after documents. No unlisted or stale POI can borrow
        // this healthy existing-file checkpoint.
        int found=0;
        for(var section:terrain.sections()){
            int y=section.y();
            if(y<chunk.minSection()||y>=chunk.minSection()+chunk.sectionCount())continue;
            var states=palette(section);
            if(states==null||states.counts().stream().noneMatch(c->StockPoiStates.type(c.value())>=0))continue;
            for(int i=0;i<4096;i++){
                int type=StockPoiStates.type(states.get(i));if(type<0)continue;
                var at=new Pos((position.x()<<4)+(i&15),(y<<4)+(i>>8),(position.z()<<4)+((i>>4)&15));
                var saved=out.get(at);
                if(saved==null||!StockPoiStates.name(type).equals(saved.type()))return null;
                found++;
            }
        }
        return found==out.size()?out:null;
    }

    private static byte[] encode(CompoundTag root,int minSection,int sectionCount,
                                 Map<Integer,PoiChunkData.Slots> records)throws IOException {
        var sections=new HashMap<Integer,PoiChunkData.Section>();
        records.forEach((y,rows)->sections.put(y,new PoiChunkData.Section(true,rows.writeOrder())));
        var written=PoiChunkData.writeCurrent(new PoiChunkData.Chunk(minSection,sectionCount,sections));
        var fields=new LinkedHashMap<String,Tag>(root==null?Map.of():root.children());
        var fresh=(CompoundTag)written.children().get("Sections");
        var merged=new LinkedHashMap<String,Tag>();
        if(fields.get("Sections") instanceof CompoundTag prior)merged.putAll(prior.children());
        // Native unpack discards a malformed known section, then write emits
        // only held sections. Do this at an actual dirty checkpoint/edit,
        // not during detached load and not for unknown/out-of-range keys.
        // Strict editableCurrent still rejects malformed new edit bases.
        for(int y=minSection;y<minSection+sectionCount;y++)
            if(!records.containsKey(y))merged.remove(Integer.toString(y));
        for(var entry:fresh.children().entrySet()) {
            var replacement=(CompoundTag)entry.getValue();
            var section=new LinkedHashMap<String,Tag>();
            if(merged.get(entry.getKey()) instanceof CompoundTag prior)section.putAll(prior.children());
            // Refresh adds Valid to a previously invalid row. Replace the
            // known fields in native writer order (Valid then Records), while
            // retaining all unknown section/record fields.
            var oldRecords=section.remove("Records");
            section.remove("Valid");
            if(oldRecords instanceof calcite.wire.NbtCodec.ListTag old
                    &&replacement.children().get("Records") instanceof calcite.wire.NbtCodec.ListTag freshRecords){
                var previous=new HashMap<RecordKey,CompoundTag>();
                for(var tag:ChunkSidecarNbt.elements(old))
                    if(tag instanceof CompoundTag record&&recordKey(record)!=null)previous.put(recordKey(record),record);
                var rows=new ArrayList<Tag>();
                for(var tag:ChunkSidecarNbt.elements(freshRecords)){
                    if(tag instanceof CompoundTag record){
                        var prior=previous.get(recordKey(record));
                        if(prior!=null){
                            var recordFields=new LinkedHashMap<>(prior.children());
                            recordFields.remove("pos");
                            recordFields.remove("type");
                            recordFields.remove("free_tickets");
                            recordFields.putAll(record.children());
                            tag=new CompoundTag(recordFields);
                        }
                    }
                    rows.add(tag);
                }
                section.putAll(replacement.children());
                section.put("Records",ChunkSidecarNbt.mixedList(rows));
            }else section.putAll(replacement.children());
            merged.put(entry.getKey(),new CompoundTag(section));
        }
        // Appending newly held sections to the old map would give them the
        // wrong slot order. Use the native writer's current known-section
        // order; unknown/extension keys keep their relative order afterwards.
        var ordered=new LinkedHashMap<String,Tag>();
        for(String key:fresh.children().keySet())ordered.put(key,merged.remove(key));
        ordered.putAll(merged);
        fields.putAll(written.children());fields.put("Sections",new CompoundTag(ordered));
        return ChunkSidecarNbt.write(new CompoundTag(fields));
    }

    private static RecordKey recordKey(CompoundTag record){
        var fields=record.children();
        var pos=ChunkSidecarNbt.fixedInts(fields.get("pos"),3);
        if(pos.error()!=null||!(fields.get("type") instanceof calcite.wire.NbtCodec.StringTag type))return null;
        String id=type.value();
        if(id.indexOf(':')<0)id="minecraft:"+id;
        else if(id.startsWith(":"))id="minecraft"+id;
        int[] xyz=pos.numbers();
        return new RecordKey(xyz[0],xyz[1],xyz[2],id);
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
