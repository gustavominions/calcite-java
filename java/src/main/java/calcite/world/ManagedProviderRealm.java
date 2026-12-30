package calcite.world;

import calcite.plugin.*;
import calcite.plugin.CalciteV1StorageWire.*;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.nio.channels.FileLock;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** Cold managed-provider owner. It reads the provider's own physical store under the real save
 * lease; no fallback to Anvil, provider registration, arbitrary guest file grants or unsynced write.
 * A dedicated native format-2 provider-only rescue batch admits exact whole-NBT mutations; mixed
 * stock/section journals and live shared scheduler are refused. Ordinary reads require no pending batch. */
public final class ManagedProviderRealm {
    private ManagedProviderRealm(){}
    public record Row(Key key,Optional<Revision> revision,Optional<CalciteV1StorageSections.Value> payload){}
    public record Edit(Key key,Optional<Revision> base,Optional<CalciteV1StorageSections.Value> payload){
        public Edit{Objects.requireNonNull(key);Objects.requireNonNull(base);Objects.requireNonNull(payload);}
    }
    public record Commit(int accepted,int alreadyDurable,int unchanged,boolean recovered){}
    public record Result(String world,int format,List<Row> rows,Map<Kind,List<Position>> regions,
                         Map<Key,List<Long>> presence){
        public Result{rows=List.copyOf(rows);regions=Map.copyOf(regions);presence=Map.copyOf(presence);}
    }
    /** Unforgeable outside this leased owner, tied to exact thread, directory identities, pin and metadata. */
    public static final class Binding {
        private final Thread owner=Thread.currentThread();
        private final FileLock lease;
        private final String dimension,target;
        private final StorageProviderPin.Pin pin;
        private final Path worldRoot,folder,directory,journal;
        private final Map<Path,Object> directoryKeys;
        private final WorldTimeFiles.Image descriptor,pinImage,levelImage;
        private final boolean writing,recovering;
        private boolean recoveryClock;
        private ManagedProviderJournal pending;
        private boolean active=true;
        private Binding(Path root,Path folder,String dimension,String target,StorageProviderPin.Pin pin,Path journal,
                        FileLock lease,boolean writing,boolean recovering)throws IOException{
            this.worldRoot=root;this.folder=folder;this.dimension=dimension;this.target=target;this.pin=pin;
            this.directory=folder.resolve("storage").resolve(pin.provider());this.journal=journal;this.lease=lease;
            this.writing=writing;this.recovering=recovering;this.recoveryClock=recovering;this.levelImage=WorldTimeFiles.Image.capture(root.resolve("level.dat"));
            if(levelImage.bytes()==null)throw new IOException("provider owner level.dat missing");
            this.descriptor=WorldTimeFiles.Image.capture(folder.resolve("calcite-world.dat"));
            this.pinImage=WorldTimeFiles.Image.capture(folder.resolve("storage/pin.txt"));
            var dirs=new LinkedHashMap<Path,Object>();
            for(Path leaf:List.of(directory,journal))for(Path p=leaf;p!=null;p=p.getParent())dirs.putIfAbsent(p,dirKey(p));
            directoryKeys=Map.copyOf(dirs);requireCurrent();
        }
        public String provider(){return pin.provider();}
        public int format(){return pin.format();}
        public String world(){return pin.world();}
        public String dimension(){return dimension;}
        public String target(){return target;}
        public Path directory(){return directory;}
        public boolean writesAllowed(){return active&&writing&&Thread.currentThread()==owner;}
        public boolean recoveryProfile(){return recoveryClock;}
        public void requireWrite(CalciteV1StorageSession.Write write)throws IOException{
            requireCurrent();if(!writesAllowed()||pending==null)throw new IOException("provider mutation requires current synced journal");
            pending.require(write);
        }
        public void requireCurrent()throws IOException{
            if(!active||Thread.currentThread()!=owner||!lease.isValid()||lease.isShared())throw new IOException("managed provider owner ended");
            for(var entry:directoryKeys.entrySet())if(!Objects.equals(entry.getValue(),dirKey(entry.getKey())))
                throw new IOException("managed provider directory identity changed");
            descriptor.verify();pinImage.verify();levelImage.verify();
            if(!StorageProviderPin.read(folder).filter(pin::equals).isPresent())throw new IOException("managed provider pin changed");
            absent(worldRoot.resolve(".calcite-world-ops"));absent(folder.resolve("storage/pin.txt.part"));
            for(Path p=folder.getParent();!p.equals(worldRoot);p=p.getParent())absent(p.resolve("calcite-world.dat"));
            for(String leaf:List.of("region","entities","poi","calcite-world-managed"))absent(folder.resolve(leaf));
            if(pending!=null)pending.verifyName();
            else try(var paths=Files.list(journal)){
                var files=paths.toList();
                if(recovering?!files.equals(List.of(journal.resolve("journal-1.bin"))):!files.isEmpty())
                    throw new IOException("managed provider requires exact rescue state");
            }
        }
    }
    private static Object dirKey(Path path)throws IOException{
        var attrs=Files.readAttributes(path,BasicFileAttributes.class,NOFOLLOW_LINKS);
        if(!attrs.isDirectory()||attrs.fileKey()==null)throw new IOException("managed provider requires an identified real directory");
        return attrs.fileKey();
    }
    private static void absent(Path path)throws IOException{
        try{Files.readAttributes(path,BasicFileAttributes.class,NOFOLLOW_LINKS);}catch(NoSuchFileException ok){return;}
        throw new IOException("managed provider refuses pending or mixed storage: "+path.getFileName());
    }
    private static Binding bind(Path root,Path folder,String id,CompoundTag expected,Path givenJournal,FileLock lease,
                                boolean writing,boolean recovering)throws IOException{
        if(expected==null||!expected.children().keySet().equals(Set.of("dimension_type","generator","seed","storage"))
                ||!(expected.children().get("dimension_type") instanceof StringTag type)
                ||!Set.of("minecraft:overworld","minecraft:the_nether","minecraft:the_end").contains(type.value())
                ||!(expected.children().get("generator") instanceof StringTag generator)||generator.value().isBlank()
                ||!(expected.children().get("seed") instanceof LongTag)
                ||!(expected.children().get("storage") instanceof StringTag target)
                ||!target.value().matches("[a-z][a-z0-9_-]{0,63}:[a-z0-9_-][a-z0-9_./-]{0,127}")
                ||target.value().equals("minecraft:anvil"))throw new IOException("requires exact managed provider settings");
        Path journal=givenJournal.toAbsolutePath().normalize();
        if(journal.startsWith(root)||root.startsWith(journal))throw new IOException("provider rescue directory must be dedicated and outside the save");
        for(Path p=folder.getParent();!p.equals(root);p=p.getParent())absent(p.resolve("calcite-world.dat"));
        var file=folder.resolve("calcite-world.dat");var attrs=Files.readAttributes(file,BasicFileAttributes.class,NOFOLLOW_LINKS);
        if(!attrs.isRegularFile()||attrs.size()>65536)throw new IOException("invalid managed provider metadata");
        try(var input=Files.newInputStream(file,NOFOLLOW_LINKS)){
            if(!expected.equals(NbtCodec.readCompressedNamed(input,new NbtCodec.Limits(16,256,65536,256)).tag()))
                throw new IOException("managed provider settings differ");
        }
        var pin=StorageProviderPin.read(folder).orElseThrow(()->new IOException("missing managed provider pin"));
        var binding=new Binding(root,folder,id,target.value(),pin,journal,lease,writing,recovering);
        byte[] captured=binding.descriptor.bytes();
        if(captured==null||captured.length>65536||!expected.equals(NbtCodec.readCompressedNamed(new java.io.ByteArrayInputStream(captured),
                new NbtCodec.Limits(16,256,65536,256)).tag()))throw new IOException("managed provider metadata changed before bind");
        return binding;
    }
    static void validatePayload(Key key,Optional<CalciteV1StorageSections.Value> payload)throws IOException{
        var pos=key.position();if(Math.abs((long)pos.x())>=1_875_000||Math.abs((long)pos.z())>=1_875_000)
            throw new IOException("managed provider chunk outside world bounds");
        if(payload.isEmpty()){if(key.kind()==Kind.CHUNK)throw new IOException("provider chunk tombstone unsupported");return;}
        byte[] bytes=payload.get().bytes();if(bytes.length==0||bytes.length>16*1024*1024)throw new IOException("provider NBT payload out of bounds");
        if(key.kind()==Kind.CHUNK){var doc=ChunkNbtDocument.read(bytes);
            if(!doc.position().equals(new ChunkPos(pos.x(),pos.z())))throw new IOException("provider chunk position differs");
        }else{
            var doc=ChunkSidecarNbt.read(bytes);
            if(key.kind()==Kind.ENTITIES){var coords=ChunkSidecarNbt.fixedInts(doc.children().get("Position"),2);
                if(coords.error()!=null||coords.numbers()[0]!=pos.x()||coords.numbers()[1]!=pos.z())throw new IOException("provider entity position differs");}
        }
    }
    static Result read(Path root,Path folder,String id,CompoundTag expected,Path givenJournal,FileLock lease,
                       PluginHost host,List<Key> requested)throws IOException{
        List<Key> keys=List.copyOf(requested);
        if(keys.isEmpty()||keys.size()>32||new HashSet<>(keys).size()!=keys.size())throw new IOException("invalid managed provider read batch");
        for(var key:keys)if(Math.abs((long)key.position().x())>=1_875_000||Math.abs((long)key.position().z())>=1_875_000)
            throw new IOException("managed provider chunk outside world bounds");
        var binding=bind(root,folder,id,expected,givenJournal,lease,false,false);
        try{
            var result=host.readManagedStorage(binding,view->{
                var regions=new EnumMap<Kind,List<Position>>(Kind.class);
                for(var kind:Kind.values()){
                    var found=List.copyOf(view.regions(kind));
                    if(found.size()>4096||new HashSet<>(found).size()!=found.size())throw new IOException("invalid provider region list");
                    for(var pos:found)if(Math.abs((long)pos.x())>58600||Math.abs((long)pos.z())>58600)throw new IOException("provider region too far");
                    regions.put(kind,found);
                }
                var masks=new LinkedHashMap<Key,List<Long>>();var rows=new ArrayList<Row>();long size=0;
                for(var key:keys){
                    var pos=key.position();var region=new Key(key.kind(),new Position(pos.x()>>5,pos.z()>>5));
                    if(!masks.containsKey(region)){
                        var mask=List.copyOf(view.presence(region));
                        if(mask.size()!=16)throw new IOException("invalid provider presence bitmap");masks.put(region,mask);
                    }
                    Row row=switch(view.read(key)){
                        case CalciteV1StorageSession.Missing ignored->new Row(key,Optional.empty(),Optional.empty());
                        case CalciteV1StorageSession.Record record->new Row(key,Optional.of(record.revision()),record.payload());
                        case CalciteV1StorageSession.Sections split->new Row(key,Optional.of(split.revision()),Optional.of(split.joined()));
                        case CalciteV1StorageSession.Broken broken->throw new IOException(broken.reason());
                        case CalciteV1StorageSession.ReadFailed failed->throw new IOException(failed.reason());
                    };
                    if(key.kind()==Kind.CHUNK&&row.revision().isPresent()&&row.payload().isEmpty())throw new IOException("provider chunk tombstone unsupported");
                    if(row.payload().isPresent()){
                        byte[] bytes=row.payload().get().bytes();size+=bytes.length;
                        if(size>16L*1024*1024)throw new IOException("managed provider read batch exceeds 16 MiB");
                        if(key.kind()==Kind.CHUNK){var doc=ChunkNbtDocument.read(bytes);
                            if(!doc.position().equals(new ChunkPos(pos.x(),pos.z())))throw new IOException("provider chunk position differs");
                        }else{
                            var doc=ChunkSidecarNbt.read(bytes);
                            if(key.kind()==Kind.ENTITIES){var coords=ChunkSidecarNbt.fixedInts(doc.children().get("Position"),2);
                                if(coords.error()!=null||coords.numbers()[0]!=pos.x()||coords.numbers()[1]!=pos.z())throw new IOException("provider entity position differs");}
                        }
                    }
                    rows.add(row);
                }
                return new Result(binding.world(),binding.format(),rows,regions,masks);
            });
            binding.requireCurrent();return result;
        }finally{binding.active=false;}
    }
    /** Exact queue incarnation, never inferred from a path or a later plugin's claim alone. */
    record QueueStamp(String provider,int format,String world,String target,Map<Path,Object> directories,
                      String descriptor,String pin,String level) {}
    record QueueSource(QueueStamp stamp,Map<Key,Row> pending,Map<Key,Optional<Revision>> bases,Map<Key,Row> physical,Map<Key,String> broken) {
        QueueSource{pending=Map.copyOf(pending);bases=Map.copyOf(bases);physical=Map.copyOf(physical);broken=Map.copyOf(broken);}
    }
    private static final class BrokenGeneratedBase extends IOException{
        BrokenGeneratedBase(String reason){super(reason);}
    }
    private static QueueStamp stamp(Binding binding){return new QueueStamp(binding.provider(),binding.format(),binding.world(),binding.target(),
            binding.directoryKeys,binding.descriptor.digest(),binding.pinImage.digest(),binding.levelImage.digest());}
    static QueueSource queueSource(Path root,Path folder,String id,CompoundTag descriptor,Path journal,FileLock lease,PluginHost host,
                                   QueueStamp expected,List<Key> requested)throws IOException{
        return queueSource(root,folder,id,descriptor,journal,lease,host,expected,requested,false);
    }
    static QueueSource queueSource(Path root,Path folder,String id,CompoundTag descriptor,Path journal,FileLock lease,PluginHost host,
                                   QueueStamp expected,List<Key> requested,boolean generated)throws IOException{
        var normalized=journal.toAbsolutePath().normalize();
        boolean recovering=Files.exists(normalized.resolve("journal-1.bin"),NOFOLLOW_LINKS);
        var binding=bind(root,folder,id,descriptor,normalized,lease,false,recovering);
        try{
            binding.recoveryClock=false; // a live leased retry is ordinary, not cold crash recovery
            var currentStamp=stamp(binding);
            if(expected!=null&&!expected.equals(currentStamp))throw new IOException("queued provider incarnation or physical owner changed");
            var journalRows=new LinkedHashMap<Key,Row>();var bases=new LinkedHashMap<Key,Optional<Revision>>();var physical=new LinkedHashMap<Key,Row>();var broken=new LinkedHashMap<Key,String>();
            if(recovering){
                binding.pending=ManagedProviderJournal.recover(binding.journal,root.toString(),binding.levelImage.digest(),binding.world(),id);
                for(var row:binding.pending.rows()){journalRows.put(row.key(),new Row(row.key(),Optional.of(row.next()),row.nbt()));bases.put(row.key(),row.base());}
            }
            var missing=requested.stream().filter(k->!journalRows.containsKey(k)).distinct().toList();
            if(!missing.isEmpty())host.readManagedStorage(binding,view->{
                long bytes=0;
                for(var key:missing){
                    Current row;try{row=current(view,key);}catch(BrokenGeneratedBase invalid){if(!generated)throw invalid;broken.put(key,invalid.getMessage());continue;}
                    bytes+=row.payload().map(v->v.bytes().length).orElse(0);
                    if(bytes>ManagedProviderJournal.MAX_PAYLOAD)throw new IOException("queued provider physical read batch exceeds 32 MiB");
                    physical.put(key,new Row(key,row.revision(),row.payload()));}return null;
            });
            binding.requireCurrent();return new QueueSource(currentStamp,journalRows,bases,physical,broken);
        }finally{binding.active=false;if(binding.pending!=null)binding.pending.close();}
    }

    private record Current(Optional<Revision> revision,Optional<CalciteV1StorageSections.Value> payload){}
    private static Current current(PluginHost.ManagedStorageRead view,Key key)throws IOException{
        return switch(view.read(key)){
            case CalciteV1StorageSession.Missing ignored->new Current(Optional.empty(),Optional.empty());
            case CalciteV1StorageSession.Record record->{try{validatePayload(key,record.payload());}
                catch(IOException|IllegalArgumentException invalid){throw new BrokenGeneratedBase(Objects.toString(invalid.getMessage(),"unreadable provider record"));}
                yield new Current(Optional.of(record.revision()),record.payload());}
            case CalciteV1StorageSession.Sections ignored->throw new IOException("provider negotiated section revisions; whole-NBT batch refused");
            case CalciteV1StorageSession.Broken broken->throw new BrokenGeneratedBase(broken.reason());
            case CalciteV1StorageSession.ReadFailed failed->throw new IOException(failed.reason());
        };
    }
    private static boolean needsWrite(Current current,ManagedProviderJournal.Mutation row)throws IOException{
        if(current.revision().filter(row.next()::equals).isPresent()){
            if(!current.payload().equals(row.nbt()))throw new IOException("provider revision has different contents");return false;
        }
        if(!current.revision().equals(row.base()))throw new IOException("stored revision is not in the journal chain");return true;
    }
    /** Native ProviderCheckpoint sizing: one until that kind has a measured save; its next
     * bounded worker call targets one hundredth of the 30s store call bound. */
    static final class BatchPolicy {
        private final EnumMap<Kind,Integer> limits=new EnumMap<>(Kind.class);
        int limit(Kind kind){return limits.getOrDefault(kind,1);}
        void observed(Kind kind,long each){long fits=300_000_000L/(Math.max(0,each)+1);
            limits.put(kind,(int)Math.max(1,Math.min(ManagedProviderJournal.MAX_ROWS,fits)));}
        void fault(Kind kind){limits.put(kind,1);}
        Map<Kind,Integer> snapshot(){return Map.copyOf(limits);}
    }
    private record Prepared(Edit edit,ManagedProviderJournal.Mutation mutation,long nanos,int bytes){}
    private record GroupResult(int accepted,boolean refused){}
    /** Ordinary local saver checkpoint: sorted native dimension/kind/spatial order, independent
     * adaptive homogeneous frames, one real provider worker and one final flush. Journal syncs,
     * final flush and independent cold confirmation are deliberately outside the timing sample. */
    static Commit checkpoint(Path root,Path folder,String id,CompoundTag expected,Path journal,FileLock lease,
                             PluginHost host,List<Edit> edits,long tick,QueueStamp queueStamp,BatchPolicy policy)throws IOException{
        var binding=bind(root,folder,id,expected,journal,lease,true,false);binding.recoveryClock=false;
        try{
            if(!queueStamp.equals(stamp(binding)))throw new IOException("queued checkpoint physical owner changed");
            var requested=new ArrayList<>(edits);long bytes=0;var keys=new HashSet<Key>();
            if(requested.isEmpty()||requested.size()>ManagedProviderJournal.MAX_ROWS)throw new IOException("invalid provider checkpoint count");
            for(var edit:requested){if(!keys.add(edit.key()))throw new IOException("duplicate provider checkpoint key");
                validatePayload(edit.key(),edit.payload());bytes+=edit.payload().map(v->v.bytes().length).orElse(0);
                if(bytes>ManagedProviderJournal.MAX_PAYLOAD)throw new IOException("provider checkpoint exceeds 32 MiB");}
            requested.sort(Comparator.comparing(e->ManagedProviderJournal.key(id,e.key())));
            var result=host.writeManagedStorage(binding,view->{
                if(view.takesSections())throw new IOException("provider section checkpoint not admitted");
                // Preflight all bases before any physical mutation. Every per-record preparation
                // is measured on the actual provider path, not on journal publication/force.
                var prepared=new ArrayList<Prepared>(requested.size());var entropy=new java.security.SecureRandom();int unchanged=0;
                long prepStarted=System.nanoTime();
                for(var edit:requested){
                    long began=System.nanoTime();Current present;
                    try{present=current(view,edit.key());}catch(IOException failure){
                        try{if(view.faulted())policy.fault(edit.key().kind());}catch(IOException unavailable){failure.addSuppressed(unavailable);}throw failure;
                    }
                    if(System.nanoTime()-prepStarted>=30_000_000_000L){policy.fault(edit.key().kind());throw new IOException("provider checkpoint preflight exceeded store call bound");}
                    if(!edit.base().equals(present.revision()))throw new IOException("provider checkpoint base changed");
                    ManagedProviderJournal.Mutation mutation=null;
                    if(edit.payload().equals(present.payload()))unchanged++;
                    else{Revision next;do{byte[] revision=new byte[16];entropy.nextBytes(revision);next=new Revision(revision);}while(edit.base().isPresent()&&edit.base().get().equals(next));
                        mutation=new ManagedProviderJournal.Mutation(edit.key(),edit.base(),next,edit.payload());}
                    prepared.add(new Prepared(edit,mutation,Math.max(0,System.nanoTime()-began),edit.payload().map(v->v.bytes().length).orElse(0)));
                }
                int accepted=0;boolean refused=false;int at=0;
                while(at<prepared.size()){
                    Kind kind=prepared.get(at).edit.key().kind();int most=policy.limit(kind),end=at;long raw=0,preparing=0;
                    var group=new ArrayList<ManagedProviderJournal.Mutation>();
                    while(end<prepared.size()){
                        var record=prepared.get(end);
                        if(record.edit.key().kind()!=kind||end>at&&(end-at>=most||raw+record.bytes>ManagedProviderJournal.MAX_PAYLOAD))break;
                        raw+=record.bytes;preparing+=record.nanos;if(record.mutation!=null)group.add(record.mutation);end++;
                    }
                    if(!group.isEmpty()){
                        long groupStarted=System.nanoTime();
                        binding.requireCurrent();
                        if(binding.pending==null)binding.pending=ManagedProviderJournal.publish(binding.journal,root.toString(),binding.levelImage.digest(),tick,binding.world(),id,group);
                        else binding.pending.append(tick,binding.world(),id,group);
                        long began=System.nanoTime();
                        try{
                            for(var mutation:group){
                                if(preparing+System.nanoTime()-groupStarted>=30_000_000_000L)throw new IOException("provider checkpoint store call bound exceeded; complete frames retained");
                                switch(view.write(mutation.write())){
                                    case CalciteV1StorageSession.Written ignored->accepted++;
                                    case CalciteV1StorageSession.WriteConflict ignored->refused=true;
                                    case CalciteV1StorageSession.WriteFailed ignored->refused=true;
                                }
                                if(view.faulted())throw new IOException("provider checkpoint instance fault; complete frames retained");
                                if(preparing+System.nanoTime()-groupStarted>=30_000_000_000L)throw new IOException("provider checkpoint store call bound exceeded; complete frames retained");
                            }
                            long each=preparing/(end-at)+Math.max(0,System.nanoTime()-began)/group.size();policy.observed(kind,each);
                        }catch(IOException|RuntimeException fault){policy.fault(kind);throw fault;}
                    }
                    at=end;
                }
                if(binding.pending!=null)binding.pending.verifyAll();return new Applied(accepted,0,unchanged,refused);
            });
            if(result.refused())throw new IOException("provider checkpoint refused saves; complete synced frames retained");
            confirmAndRetire(binding,host);
            return new Commit(result.accepted(),0,result.unchanged(),false);
        }finally{binding.active=false;if(binding.pending!=null)binding.pending.close();}
    }
    record GeneratedAppend(Set<Key> accepted,Map<Key,String> dropped,int journaled){
        GeneratedAppend{accepted=Set.copyOf(accepted);dropped=Map.copyOf(dropped);}
    }
    /** D2648 permits independent generated saves to take bounded journal room while
     * an earlier provider batch is refused. Admit only fresh disjoint source keys
     * into the same canonical complete pinned file. This never lends provider writes;
     * the ordinary exact recovery owner subsequently applies the whole journal. */
    static GeneratedAppend appendGenerated(Path root,Path folder,String id,CompoundTag expected,Path journal,FileLock lease,
                                           PluginHost host,List<Edit> edits,long tick,QueueStamp queueStamp,boolean force)throws IOException{
        var binding=bind(root,folder,id,expected,journal,lease,false,true);binding.recoveryClock=false;
        try{
            if(!queueStamp.equals(stamp(binding))||!host.hasTrustedLocalStorage(binding.provider()))throw new IOException("generated append provider owner changed");
            binding.pending=ManagedProviderJournal.reopenForAppend(binding.journal,root.toString(),binding.levelImage.digest(),binding.world(),id);
            var requested=List.copyOf(edits);var unique=new HashSet<Key>();
            if(requested.isEmpty()||requested.size()>ManagedProviderJournal.MAX_ROWS)throw new IOException("invalid generated append count");
            for(var edit:requested){
                if(!unique.add(edit.key())||binding.pending.contains(edit.key())||edit.key().kind()!=Kind.CHUNK||edit.base().isPresent()||edit.payload().isEmpty())
                    throw new IOException("generated append requires disjoint absent source keys");
                validatePayload(edit.key(),edit.payload());
                if(!ChunkNbtDocument.read(edit.payload().orElseThrow().bytes()).status().filter(s->s.equals("minecraft:initialize_light")||s.equals("minecraft:full")).isPresent())
                    throw new IOException("generated append requires exact retained INIT_LIGHT or finished FULL source");
            }
            var accepted=new LinkedHashSet<Key>();var dropped=new LinkedHashMap<Key,String>();
            var ready=host.readManagedStorage(binding,view->{
                var mutations=new ArrayList<ManagedProviderJournal.Mutation>();var entropy=new java.security.SecureRandom();
                long raw=binding.pending.payloadBytes();int count=binding.pending.count();
                for(var edit:requested){
                    int size=edit.payload().orElseThrow().bytes().length;
                    if(count>=ManagedProviderJournal.MAX_ROWS||!ManagedProviderSaveQueue.generatedJournalRoom(raw,size,force))break;
                    Current present;
                    try{present=current(view,edit.key());}
                    catch(BrokenGeneratedBase bad){dropped.put(edit.key(),Objects.toString(bad.getMessage(),"unreadable provider record"));continue;}
                    if(present.revision().isPresent()||present.payload().isPresent()){
                        if(present.payload().equals(edit.payload()))accepted.add(edit.key());
                        else dropped.put(edit.key(),""); // an advanced physical source is not a broken record
                        continue;
                    }
                    byte[] revision=new byte[16];entropy.nextBytes(revision);
                    mutations.add(new ManagedProviderJournal.Mutation(edit.key(),edit.base(),new Revision(revision),edit.payload()));
                    raw+=size;count++;
                }
                return mutations;
            });
            binding.requireCurrent();
            if(!host.hasTrustedLocalStorage(binding.provider()))throw new IOException("generated append provider no longer trusted");
            binding.pending.verifyAll();
            if(!ready.isEmpty()){
                binding.pending.append(tick,binding.world(),id,ready);
                binding.pending.verifyAll();
                for(var row:ready)accepted.add(row.key());
            }
            return new GeneratedAppend(accepted,dropped,binding.pending.count());
        }finally{binding.active=false;if(binding.pending!=null)binding.pending.close();}
    }
    private static void confirmAndRetire(Binding binding,PluginHost host)throws IOException{
        if(binding.pending!=null){
            host.readManagedStorage(binding,view->{
                for(var row:binding.pending.rows())if(needsWrite(current(view,row.key()),row))throw new IOException("provider flush did not persist revision");
                return null;
            });
            binding.requireCurrent();binding.pending.retire();binding.pending=null;
        }
    }
    private record Applied(int accepted,int skipped,int unchanged,boolean refused){}
    private static Applied apply(Binding binding,PluginHost.ManagedStorageWrite view,int unchanged,boolean recovering)throws IOException{
        if(binding.pending==null)throw new IOException("provider journal missing");
        var todo=new ArrayList<ManagedProviderJournal.Mutation>();int skipped=0;
        // Fresh edits were already read once before the sync and the provider CAS checks that
        // very same base. Recovery must inspect every current revision before lending any write.
        if(!recovering)todo.addAll(binding.pending.rows());
        else for(var row:binding.pending.rows())if(needsWrite(current(view,row.key()),row))todo.add(row);else skipped++;
        binding.pending.verifyAll();int accepted=0;boolean refused=false;
        for(var row:todo){
            switch(view.write(row.write())){
                case CalciteV1StorageSession.Written ignored->accepted++;
                case CalciteV1StorageSession.WriteConflict ignored->refused=true;
                case CalciteV1StorageSession.WriteFailed ignored->refused=true;
            }
            if(view.faulted())throw new IOException("provider instance fault; exact synced batch retained");
        }
        binding.pending.verifyAll();return new Applied(accepted,skipped,unchanged,refused);
    }
    static Commit write(Path root,Path folder,String id,CompoundTag expected,Path journal,FileLock lease,
                        PluginHost host,List<Edit> edits,long tick,boolean recovering)throws IOException{
        return write(root,folder,id,expected,journal,lease,host,edits,tick,recovering,null);
    }
    static Commit write(Path root,Path folder,String id,CompoundTag expected,Path journal,FileLock lease,
                        PluginHost host,List<Edit> edits,long tick,boolean recovering,QueueStamp queueStamp)throws IOException{
        var binding=bind(root,folder,id,expected,journal,lease,true,recovering);
        try{
            if(queueStamp!=null){binding.recoveryClock=false;if(!queueStamp.equals(stamp(binding)))throw new IOException("queued provider physical owner changed before mutation");}
            List<Edit> requested=List.copyOf(edits);
            if(recovering&&!requested.isEmpty()||!recovering&&(requested.isEmpty()||requested.size()>ManagedProviderJournal.MAX_ROWS))
                throw new IOException("invalid provider transaction batch");
            if(recovering)binding.pending=ManagedProviderJournal.recover(binding.journal,root.toString(),binding.levelImage.digest(),binding.world(),id);
            else {
                long bytes=0;var unique=new HashSet<Key>();
                for(var edit:requested){if(!unique.add(edit.key()))throw new IOException("duplicate provider transaction key");
                    validatePayload(edit.key(),edit.payload());bytes+=edit.payload().map(v->v.bytes().length).orElse(0);
                    if(bytes>ManagedProviderJournal.MAX_PAYLOAD)throw new IOException("provider transaction exceeds 32 MiB");}
            }
            var applied=host.writeManagedStorage(binding,view->{
                if(view.takesSections())throw new IOException("provider section writer not admitted by whole-NBT batch");
                if(recovering)return apply(binding,view,0,true);
                var pending=new ArrayList<ManagedProviderJournal.Mutation>();int unchanged=0;
                var entropy=new java.security.SecureRandom();
                for(var edit:requested){
                    var present=current(view,edit.key());
                    if(!edit.base().equals(present.revision()))throw new IOException("provider transaction base changed");
                    if(edit.payload().equals(present.payload())){unchanged++;continue;}
                    Revision next;do{byte[] revision=new byte[16];entropy.nextBytes(revision);next=new Revision(revision);}while(edit.base().isPresent()&&edit.base().get().equals(next));
                    pending.add(new ManagedProviderJournal.Mutation(edit.key(),edit.base(),next,edit.payload()));
                }
                if(pending.isEmpty())return new Applied(0,0,unchanged,false);
                binding.requireCurrent();binding.pending=ManagedProviderJournal.publish(binding.journal,root.toString(),binding.levelImage.digest(),tick,binding.world(),id,pending);
                return apply(binding,view,unchanged,false);
            });
            if(applied.refused())throw new IOException("provider refused saves; entire synced batch retained for retry");
            // The writer has actually flushed and closed; fresh provider confirms every row.
            confirmAndRetire(binding,host);
            return new Commit(applied.accepted(),applied.skipped(),applied.unchanged(),recovering);
        }finally{binding.active=false;if(binding.pending!=null)binding.pending.close();}
    }

}
