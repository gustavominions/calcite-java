package calcite.world;

import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.IntTag;
import calcite.wire.NbtCodec.Tag;
import java.io.IOException;
import java.io.ByteArrayInputStream;
import java.nio.channels.FileChannel;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.LinkedHashMap;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.zip.GZIPOutputStream;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** Bounded exact-target staging for the explicit saved-time owner. No journal or multi-file atomicity. */
final class WorldTimeFiles {
    @FunctionalInterface interface Witness { void published(Path target) throws IOException; }
    record Staged(Path target, Path temporary) {}
    @FunctionalInterface interface StagedWitness { void staged(List<Staged> files) throws IOException; }
    private static void notifyStaged(StagedWitness observer,List<Stage> stages)throws IOException {
        observer.staged(stages.stream().map(s->new Staged(s.target(),s.temporary())).toList());
    }

    record Image(Path path, byte[] bytes, String digest) {
        static Image capture(Path path) throws IOException {
            try {
                if (!Files.readAttributes(path, BasicFileAttributes.class, NOFOLLOW_LINKS).isRegularFile())
                    throw new IOException("expected a regular time save file: " + path.getFileName());
                int limit = NbtCodec.DEFAULT_LIMITS.bytes() + 65_536;
                try (var input = Files.newInputStream(path, NOFOLLOW_LINKS)) {
                    var bytes = input.readNBytes(limit + 1);
                    if (bytes.length > limit)
                        throw new IOException("time save input exceeds byte budget: " + path.getFileName());
                    return new Image(path, bytes, SavedWorldWritePlan.digest(bytes));
                }
            } catch (NoSuchFileException missing) {
                if (Files.exists(path, NOFOLLOW_LINKS)) throw missing;
                return new Image(path, null, null);
            }
        }

        void verify() throws IOException {
            if (!Objects.equals(digest, capture(path).digest))
                throw new IOException("time save source changed: " + path.getFileName());
        }

        /** Native replace_file opens an existing target writable even for a no-op. */
        void verifyWritable()throws IOException{
            if(bytes==null){verify();return;}
            if(!Files.readAttributes(path,BasicFileAttributes.class,NOFOLLOW_LINKS).isRegularFile())
                throw new IOException("saved data target is not a regular file: "+path);
            try(var file=FileChannel.open(path,StandardOpenOption.READ,StandardOpenOption.WRITE,NOFOLLOW_LINKS)){
                if(file.size()!=bytes.length)throw new IOException("saved data changed before publication: "+path);
                var block=ByteBuffer.allocate(Math.min(8192,bytes.length));
                int offset=0;
                while(offset<bytes.length){
                    block.clear();block.limit(Math.min(block.capacity(),bytes.length-offset));
                    int read=file.read(block);
                    if(read<=0||!Arrays.equals(block.array(),0,read,bytes,offset,offset+read))
                        throw new IOException("saved data changed before publication: "+path);
                    offset+=read;
                }
                if(file.size()!=bytes.length)throw new IOException("saved data changed before publication: "+path);
            }
        }
    }

    record Sources(Image level, Image backup, Image clocks) {
        static Sources capture(Path world, Path clocks) throws IOException {
            var level = Image.capture(world.resolve("level.dat"));
            if (level.bytes == null) throw new NoSuchFileException(level.path.toString());
            return new Sources(level, Image.capture(world.resolve("level.dat_old")), Image.capture(clocks));
        }

        void verify() throws IOException {
            level.verify();
            backup.verify();
            clocks.verify();
        }
    }

    /** The dimension border files also contain Calcite's optional local clock banks. */
    record StockSources(Sources global, Map<String,Image> borders, Image weather, Image rules) {
        StockSources { borders=Map.copyOf(borders); }
        void verify() throws IOException {
            global.level.verify();global.backup.verify();verifyOther();
        }
        private void verifyOther()throws IOException{
            global.clocks.verify();weather.verify();rules.verify();
            for(var image:borders.values()) image.verify();
        }

        private StockSources withStages(List<Stage> stages)throws IOException {
            var expected=new java.util.HashMap<Path,Image>();
            for(var stage:stages)expected.put(stage.target(),stage.image());
            var next=new Sources(expected.getOrDefault(global.level.path(),global.level),
                    expected.getOrDefault(global.backup.path(),global.backup),
                    expected.getOrDefault(global.clocks.path(),global.clocks));
            var nextBorders=new LinkedHashMap<String,Image>();
            borders.forEach((name,image)->nextBorders.put(name,expected.getOrDefault(image.path(),image)));
            return new StockSources(next,nextBorders,expected.getOrDefault(weather.path(),weather),
                    expected.getOrDefault(rules.path(),rules));
        }
        StockSources withLevelPair(Image level,Image backup){
            return new StockSources(new Sources(level,backup,global.clocks),borders,weather,rules);
        }
    }

    /** Decode the captured bytes so a later write can retain fields unknown to this server. */
    static NbtCodec.Named document(Image image) throws IOException {
        if(image.bytes==null) throw new NoSuchFileException(image.path.toString());
        byte[] bytes=image.bytes;
        NbtCodec.Named named;
        if(bytes.length>=2&&(bytes[0]&255)==31&&(bytes[1]&255)==139){
            named=NbtCodec.readCompressedNamed(new ByteArrayInputStream(bytes),NbtCodec.DEFAULT_LIMITS);
        }else{
            if(bytes.length>NbtCodec.DEFAULT_LIMITS.bytes())throw new IOException("time save exceeds NBT byte budget");
            named=NbtCodec.readNamed(bytes,NbtCodec.DEFAULT_LIMITS);
        }
        if(!(named.tag() instanceof CompoundTag))throw new IOException("time save root must be a compound");
        return named;
    }

    private static CompoundTag child(CompoundTag parent,String key)throws IOException {
        if(parent.children().get(key) instanceof CompoundTag c)return c;
        throw new IOException("missing time save compound "+key);
    }

    private static CompoundTag replace(CompoundTag parent,String key,Tag value) {
        var fields=new LinkedHashMap<>(parent.children());
        fields.put(key,value);
        return new CompoundTag(fields);
    }

    /** Upgrade the entire border envelope before patching any of its shared fields. */
    private static NbtCodec.Named currentBorder(NbtCodec.Named doc,String dimension)throws IOException {
        if(!(doc.tag() instanceof CompoundTag root))throw new IOException("invalid saved border "+dimension);
        Tag rawVersion=root.children().get("DataVersion");
        int version=rawVersion==null?1343:rawVersion instanceof IntTag v?v.value():-1;
        if(version<1343||version>MinecraftProtocol.DATA_VERSION)
            throw new IOException("unsupported saved border version for "+dimension);
        if(version==MinecraftProtocol.DATA_VERSION)return doc;
        root=SavedDataMigration.upgrade("world_border",root,version,MinecraftProtocol.DATA_VERSION).data();
        return new NbtCodec.Named(doc.name(),replace(root,"DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION)));
    }

    private static CompoundTag clockPayload(CompoundTag old,SavedWorldClocks clocks) {
        var fields=new LinkedHashMap<>(old.children());
        clocks.pack().children().forEach((name,value)->{
            var next=(CompoundTag)value;
            Tag oldState=fields.get(name);
            // The loader accepts both vanilla aliases; save the same entry under its canonical key.
            if(oldState==null) {
                String bare=name.substring("minecraft:".length());
                oldState=fields.remove(bare);
                if(oldState==null)oldState=fields.remove(":"+bare);
            }
            if(oldState instanceof CompoundTag prior) {
                var state=new LinkedHashMap<>(prior.children());
                for(String key:List.of("total_ticks","partial_tick","rate","paused"))state.remove(key);
                state.putAll(next.children());
                fields.put(name,new CompoundTag(state));
            }else fields.put(name,value);
        });
        return new CompoundTag(fields);
    }

    /** Publish one completed stock owner snapshot after all sources and encodings are checked. */
    static StockSources writeStock(StockSources source,long gameTime,WorldClockBanks clocks,WorldClockBanks publishedClocks,
                           SavedWorldWeather.Banks weather,SavedWorldWeather.Banks publishedWeather,
                           Map<String,PreparedWorldBorder.Settings> borders,Map<String,PreparedWorldBorder.Settings> publishedBorders,
                           long lastPlayed,String difficulty,Runnable begins,Witness witness)throws IOException {
        return writeStock(source,gameTime,clocks,publishedClocks,weather,publishedWeather,borders,publishedBorders,
                lastPlayed,difficulty,begins,witness,ignored->{});
    }

    static StockSources writeStock(StockSources source,long gameTime,WorldClockBanks clocks,WorldClockBanks publishedClocks,
                           SavedWorldWeather.Banks weather,SavedWorldWeather.Banks publishedWeather,
                           Map<String,PreparedWorldBorder.Settings> borders,Map<String,PreparedWorldBorder.Settings> publishedBorders,
                           long lastPlayed,String difficulty,Runnable begins,Witness witness,StagedWitness observer)throws IOException {
        return writeStock(source,gameTime,clocks,publishedClocks,weather,publishedWeather,borders,publishedBorders,
                null,null,lastPlayed,difficulty,begins,witness,observer);
    }

    static StockSources writeStock(StockSources source,long gameTime,WorldClockBanks clocks,WorldClockBanks publishedClocks,
                           SavedWorldWeather.Banks weather,SavedWorldWeather.Banks publishedWeather,
                           Map<String,PreparedWorldBorder.Settings> borders,Map<String,PreparedWorldBorder.Settings> publishedBorders,
                           StockGameRules.Snapshot rules,StockGameRules.Snapshot publishedRules,
                           long lastPlayed,String difficulty,Runnable begins,Witness witness,StagedWitness observer)throws IOException {
        try(var plan=prepareStock(source,gameTime,clocks,publishedClocks,weather,publishedWeather,
                borders,publishedBorders,rules,publishedRules,lastPlayed,difficulty)){
            plan.seal(observer);
            return plan.publish(begins,witness);
        }
    }

    /** Finish every immutable image and force the temporary files; this step
     * cannot replace a live target. The caller owns the journal/lease. */
    static StockPlan prepareStock(StockSources source,long gameTime,WorldClockBanks clocks,WorldClockBanks publishedClocks,
                           SavedWorldWeather.Banks weather,SavedWorldWeather.Banks publishedWeather,
                           Map<String,PreparedWorldBorder.Settings> borders,Map<String,PreparedWorldBorder.Settings> publishedBorders,
                           StockGameRules.Snapshot rules,StockGameRules.Snapshot publishedRules,
                           long lastPlayed,String difficulty)throws IOException {
        return prepareStock(source,gameTime,clocks,publishedClocks,weather,publishedWeather,borders,publishedBorders,
                rules,publishedRules,lastPlayed,difficulty,java.util.Set.of());
    }
    static StockPlan prepareStock(StockSources source,long gameTime,WorldClockBanks clocks,WorldClockBanks publishedClocks,
                           SavedWorldWeather.Banks weather,SavedWorldWeather.Banks publishedWeather,
                           Map<String,PreparedWorldBorder.Settings> borders,Map<String,PreparedWorldBorder.Settings> publishedBorders,
                           StockGameRules.Snapshot rules,StockGameRules.Snapshot publishedRules,
                           long lastPlayed,String difficulty,java.util.Set<String> authorizedWeather)throws IOException {
        return prepareStock(source,gameTime,clocks,publishedClocks,weather,publishedWeather,borders,publishedBorders,
                rules,publishedRules,lastPlayed,difficulty,authorizedWeather,false);
    }
    static StockPlan prepareStock(StockSources source,long gameTime,WorldClockBanks clocks,WorldClockBanks publishedClocks,
                           SavedWorldWeather.Banks weather,SavedWorldWeather.Banks publishedWeather,
                           Map<String,PreparedWorldBorder.Settings> borders,Map<String,PreparedWorldBorder.Settings> publishedBorders,
                           StockGameRules.Snapshot rules,StockGameRules.Snapshot publishedRules,
                           long lastPlayed,String difficulty,java.util.Set<String> authorizedWeather,boolean levelRetry)throws IOException {
        return prepareStock(source,gameTime,clocks,publishedClocks,weather,publishedWeather,borders,publishedBorders,
                rules,publishedRules,lastPlayed,difficulty,authorizedWeather,levelRetry,false);
    }
    static StockPlan prepareStock(StockSources source,long gameTime,WorldClockBanks clocks,WorldClockBanks publishedClocks,
                           SavedWorldWeather.Banks weather,SavedWorldWeather.Banks publishedWeather,
                           Map<String,PreparedWorldBorder.Settings> borders,Map<String,PreparedWorldBorder.Settings> publishedBorders,
                           StockGameRules.Snapshot rules,StockGameRules.Snapshot publishedRules,
                           long lastPlayed,String difficulty,java.util.Set<String> authorizedWeather,boolean levelRetry,
                           boolean namedPendingClockRules)throws IOException {
        return captureStock(source,gameTime,clocks,publishedClocks,weather,publishedWeather,borders,publishedBorders,
                rules,publishedRules,lastPlayed,difficulty,authorizedWeather,levelRetry,namedPendingClockRules).prepare();
    }

    /** An immutable ordered byte cut, before any private file is created,
     * journaled, or accepted. The original source and typed pending proofs
     * still control every later staging and physical publication. */
    static StockCapture captureStock(StockSources source,long gameTime,WorldClockBanks clocks,WorldClockBanks publishedClocks,
                           SavedWorldWeather.Banks weather,SavedWorldWeather.Banks publishedWeather,
                           Map<String,PreparedWorldBorder.Settings> borders,Map<String,PreparedWorldBorder.Settings> publishedBorders,
                           StockGameRules.Snapshot rules,StockGameRules.Snapshot publishedRules,
                           long lastPlayed,String difficulty,java.util.Set<String> authorizedWeather,boolean levelRetry,
                           boolean namedPendingClockRules)throws IOException {
        source.verify();
        var levelBefore=levelRetry?LevelPairBefore.capture(source):null;
        var levelDoc=document(source.global.level);
        var levelRoot=(CompoundTag)levelDoc.tag();
        var levelFields=new LinkedHashMap<>(child(levelRoot,"Data").children());
        levelFields.put("Time",new calcite.wire.NbtCodec.LongTag(gameTime));
        levelFields.put("LastPlayed",new calcite.wire.NbtCodec.LongTag(lastPlayed));
        levelFields.put("Version",LevelData.currentVersionTag(levelFields.get("Version")));
        levelFields.put("version_history",LevelData.currentHistoryTag(levelFields.get("version_history")));
        levelFields.put("difficulty_settings",LevelData.currentDifficultyTag(levelFields.get("difficulty_settings"),difficulty));
        var level=replace(levelRoot,"Data",new CompoundTag(levelFields));
        var captured=new ArrayList<MetadataImage>();
        var next=AnvilCompression.GZIP.compress(encode(levelDoc.name(),level));
        if(levelBefore!=null&&!canonicalLevel(next))levelBefore=null;
        if(levelBefore!=null)levelBefore.verify();
        captured.add(new MetadataImage(source.global.backup.path,null,source.global.level.bytes.clone(),levelBefore!=null));
        captured.add(new MetadataImage(source.global.level.path,null,next,levelBefore!=null));
        // The initial named-cut candidate must not force exact sidecar
        // staging on a filesystem lacking the level/parent identities.
        boolean dirtyRules=rules!=null&&rules!=publishedRules;
        boolean dirtyClock=clocks.global().dirty()&&(publishedClocks==null||publishedClocks.global()!=clocks.global());
        boolean exactClockRules=namedPendingClockRules&&levelBefore!=null&&(dirtyRules||dirtyClock)&&
                RandomSequenceParents.capture(levelBefore.directory)!=null;
        if(dirtyRules) {
            String name="";
            CompoundTag root;
            if(source.rules.bytes()!=null) {
                var doc=document(source.rules);name=doc.name();root=(CompoundTag)doc.tag();
            } else root=new CompoundTag(Map.of("DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION)));
            root=replace(replace(root,"data",rules.pack()),"DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION));
            captureSaved(captured,source.rules,encode(name,root),exactClockRules);
        }
        // Every native clock step dirties a bank, even when the readings didn't change.
        // Only skip a snapshot we've actually published, not a fresh one with equal readings.
        if(dirtyClock) {
            CompoundTag envelope;
            String name="";
            if(source.global.clocks.bytes!=null) {
                var doc=document(source.global.clocks);
                envelope=(CompoundTag)doc.tag();name=doc.name();
            }else envelope=new CompoundTag(Map.of("DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION),"data",new CompoundTag(Map.of())));
            var data=clockPayload(child(envelope,"data"),clocks.global());
            captureSaved(captured,source.global.clocks,encode(name,replace(envelope,"data",data)),exactClockRules);
        }
        // Border documents can contain both clock and weather overrides. Compose all
        // changes against the same captured document and publish each target once.
        var borderUpdates=new LinkedHashMap<String,NbtCodec.Named>();
        if(weather!=null) {
            var globalWeather=source.weather.bytes()==null?java.util.Optional.<NbtCodec.Named>empty()
                    :java.util.Optional.of(document(source.weather));
            var weatherBorders=new LinkedHashMap<String,NbtCodec.Named>();
            for(String dimension:weather.overrides().keySet()) {
                var image=source.borders.get(dimension);
                if(image==null)throw new IOException("unknown saved weather override "+dimension);
                NbtCodec.Named doc=image.bytes()!=null?currentBorder(document(image),dimension):null;
                if(doc==null&&authorizedWeather.contains(dimension)&&borders!=null&&borders.containsKey(dimension))
                    doc=new NbtCodec.Named("",new CompoundTag(Map.of("DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION),
                            "data",PreparedWorldBorder.pack(borders.get(dimension)))));
                if(doc==null)throw new IOException("missing border document for weather override "+dimension);
                weatherBorders.put(dimension,doc);
            }
            var update=SavedWorldWeather.plan(globalWeather,weatherBorders,weather,
                    java.util.Optional.ofNullable(publishedWeather),authorizedWeather);
            if(update.global().isPresent()) {
                var doc=update.global().orElseThrow();
                captureSaved(captured,source.weather,encode(doc.name(),(CompoundTag)doc.tag()));
            }
            borderUpdates.putAll(update.borders());
        }
        for(var entry:clocks.overrides().entrySet()) {
            if(!entry.getValue().dirty()||(publishedClocks!=null
                    &&publishedClocks.overrides().get(entry.getKey())==entry.getValue()))continue;
            var image=source.borders.get(entry.getKey());
            if(image==null)throw new IOException("unknown saved clock override "+entry.getKey());
            var doc=borderUpdates.get(entry.getKey());
            if(doc==null&&image.bytes()!=null)doc=currentBorder(document(image),entry.getKey());
            if(doc==null){
                var state=borders==null?null:borders.get(entry.getKey());
                if(state==null)throw new IOException("missing live border for new realm clock");
                doc=new NbtCodec.Named("",new CompoundTag(Map.of("DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION),
                        "data",PreparedWorldBorder.pack(state))));
            }
            var root=(CompoundTag)doc.tag();
            var data=child(root,"data");
            var settings=data.children().containsKey("calcite:world_settings")?child(data,"calcite:world_settings"):new CompoundTag(Map.of());
            var old=settings.children().containsKey("clocks")?child(settings,"clocks"):new CompoundTag(Map.of());
            var bank=clockPayload(old,entry.getValue());
            var updated=replace(root,"data",replace(data,"calcite:world_settings",replace(settings,"clocks",bank)));
            borderUpdates.put(entry.getKey(),new NbtCodec.Named(doc.name(),updated));
        }
        if(borders!=null)for(var entry:borders.entrySet()) {
            String dimension=entry.getKey();
            if(publishedBorders!=null&&Objects.equals(publishedBorders.get(dimension),entry.getValue()))continue;
            var image=source.borders.get(dimension);
            if(image==null)throw new IOException("unknown saved border "+dimension);
            NbtCodec.Named doc;
            if(borderUpdates.containsKey(dimension))doc=borderUpdates.get(dimension);
            else if(image.bytes()!=null)doc=document(image);
            else {
                var root=new LinkedHashMap<String,Tag>();
                root.put("DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION));
                root.put("data",new CompoundTag(Map.of()));
                doc=new NbtCodec.Named("",new CompoundTag(root));
            }
            doc=currentBorder(doc,dimension);
            var root=(CompoundTag)doc.tag();
            var data=child(root,"data");
            var fields=new LinkedHashMap<>(data.children());
            var state=entry.getValue();
            fields.putAll(PreparedWorldBorder.pack(state).children());
            if(state.pvp()!=null||state.spawning()!=null||state.difficulty()!=null){
                var previous=fields.get("calcite:world_settings");
                if(previous!=null&&!(previous instanceof CompoundTag))throw new IOException("expected saved world settings compound");
                var settings=new LinkedHashMap<String,Tag>();
                if(previous instanceof CompoundTag old)settings.putAll(old.children());
                if(state.pvp()!=null)settings.put("pvp",new NbtCodec.ByteTag((byte)(state.pvp()?1:0)));
                if(state.spawning()!=null)settings.put("spawning",new NbtCodec.ByteTag((byte)(state.spawning()?1:0)));
                if(state.difficulty()!=null)settings.put("difficulty",new IntTag(state.difficulty().ordinal()));
                fields.put("calcite:world_settings",new CompoundTag(settings));
            }
            borderUpdates.put(dimension,new NbtCodec.Named(doc.name(),replace(root,"data",new CompoundTag(fields))));
        }
        for(var entry:borderUpdates.entrySet()) {
            var image=source.borders.get(entry.getKey());
            var doc=entry.getValue();
            captureSaved(captured,image,encode(doc.name(),(CompoundTag)doc.tag()));
        }
        return new StockCapture(source,levelBefore,exactClockRules,captured);
    }

    private record MetadataImage(Path path,Image saved,byte[] bytes,boolean existing){
        boolean writes(){return saved==null||!Arrays.equals(saved.bytes,bytes);}
    }
    private static void captureSaved(List<MetadataImage> rows,Image image,byte[] raw)throws IOException{
        captureSaved(rows,image,raw,false);
    }
    private static void captureSaved(List<MetadataImage> rows,Image image,byte[] raw,boolean exact)throws IOException{
        byte[] packed=AnvilCompression.GZIP.compress(raw);
        image.verifyWritable();
        boolean owned=exact&&!Arrays.equals(image.bytes(),packed)&&image.bytes()!=null&&Files.readAttributes(image.path(),BasicFileAttributes.class,NOFOLLOW_LINKS).fileKey()!=null;
        rows.add(new MetadataImage(image.path(),image,packed,owned));
    }
    /** Separate capture and seal calls can span a tick. Only an existing
     * real parent and an exact physical before-image (or witnessed absence)
     * may cross that gap; scalar calls retain their original platform scope. */
    private record DeferredMetadataSource(Image image,StockMapCheckpointCut.Parents parents,ExactRandomSequenceFile file){
        static DeferredMetadataSource capture(Path world,Image image)throws IOException{
            var parents=StockMapCheckpointCut.Parents.capture(world,image.path().getParent());
            if(parents==null)throw new IOException("deferred metadata parents unavailable");
            var identity=image.bytes()==null?null:ExactRandomSequenceFile.capture(image.path(),image.bytes());
            if(image.bytes()!=null&&identity==null)throw new IOException("deferred metadata file identity unavailable");
            var cut=new DeferredMetadataSource(image,parents,identity);cut.verify();return cut;
        }
        void verify()throws IOException{
            parents.verify();
            if(file==null){if(!Files.notExists(image.path(),NOFOLLOW_LINKS))throw new IOException("deferred metadata name changed");}
            else{
                if(StockMapCheckpointCut.Identity.file(image.path())==null)throw new IOException("deferred metadata source no longer exclusive");
                file.verify(image.path(),image.bytes());
            }
            parents.verify();
        }
    }
    static final class StockCapture {
        private final StockSources source;
        private final LevelPairBefore levelBefore;
        private final boolean exactClockRules;
        private final List<MetadataImage> rows;
        private boolean consumed;
        private StockCapture(StockSources source,LevelPairBefore levelBefore,boolean exactClockRules,List<MetadataImage> rows){
            this.source=source;this.levelBefore=levelBefore;this.exactClockRules=exactClockRules;this.rows=List.copyOf(rows);
        }
        Map<Path,byte[]> exactImages(){
            var result=new LinkedHashMap<Path,byte[]>();
            for(var r:rows)if(r.writes())result.put(r.path(),r.bytes().clone());
            return java.util.Collections.unmodifiableMap(result);
        }
        private List<DeferredMetadataSource> deferred=List.of();
        void bindDeferred(Path world)throws IOException{
            var held=new ArrayList<DeferredMetadataSource>();
            for(var row:rows){
                Image before=row.saved()!=null?row.saved():(row.path().equals(source.global.level.path())?source.global.level:source.global.backup);
                held.add(DeferredMetadataSource.capture(world,before));
            }
            deferred=List.copyOf(held);
        }
        synchronized StockPlan prepare()throws IOException{
            if(consumed)throw new IOException("stock metadata byte cut already used");
            consumed=true;
            for(var guard:deferred)guard.verify();
            source.verify();var stages=new ArrayList<Stage>();
            try{
                for(var r:rows){
                    if(r.saved()!=null)r.saved().verifyWritable();
                    if(!r.writes())continue;
                    if(levelBefore!=null&&r.saved()==null)levelBefore.verify();
                    stages.add(Stage.stage(r.path(),r.bytes(),false,r.saved(),r.bytes(),r.existing()));
                    if(levelBefore!=null&&r.saved()==null)levelBefore.verify();
                }
                for(var guard:deferred)guard.verify();
                return new StockPlan(source,source.withStages(stages),stages,levelBefore,exactClockRules,deferred);
            }catch(IOException|RuntimeException failure){
                try{closeStages(stages);}catch(IOException cleanup){failure.addSuppressed(cleanup);}
                throw failure;
            }
        }
    }

    private static void closeStages(List<Stage> staged)throws IOException {
        IOException failure=null;
        for(var stage:staged)try{stage.close();}catch(IOException ex){if(failure==null)failure=ex;else failure.addSuppressed(ex);}
        if(failure!=null)throw failure;
    }

    /** Exact once-only before/after images across a journal witness and the
     * later actual filesystem write. Only the world owner may use the plan. */
    static final class StockPlan implements AutoCloseable {
        private final StockSources source,expected;
        private final List<Stage> stages;
        private final LevelStagedProof levelProof;
        private final List<PendingClockRuleProof> clockRules;
        private boolean sealed,used,closed,sidecarsUsed;
        private final List<DeferredMetadataSource> deferred;
        private StockPlan(StockSources source,StockSources expected,List<Stage> stages,LevelPairBefore before,boolean namedPendingClockRules,
                List<DeferredMetadataSource> deferred)throws IOException{
            this.deferred=deferred;this.source=source;this.expected=expected;this.stages=List.copyOf(stages);
            var proofs=new ArrayList<PendingClockRuleProof>(2);
            if(namedPendingClockRules&&before!=null&&stages.size()>2&&stages.size()<=4){
                for(int i=2;i<stages.size();i++){
                    var stage=stages.get(i);
                    if(!stage.target().equals(source.rules.path())&&!stage.target().equals(source.global.clocks.path())){
                        proofs.clear();break;
                    }
                    var proof=PendingClockRuleProof.capture(before.directory,stage);
                    if(proof==null){proofs.clear();break;}
                    proofs.add(proof);
                }
            }
            clockRules=List.copyOf(proofs);
            levelProof=before==null||stages.size()>2&&clockRules.size()!=stages.size()-2?null:
                    LevelStagedProof.capture(before,this.stages.get(0),this.stages.get(1),expected.global.level.bytes());
        }
        boolean levelRetryEligible(){return levelProof!=null&&stages.size()==2;}
        boolean pendingClockRulesEligible(){return levelProof!=null&&!clockRules.isEmpty();}
        byte[] levelImage(){return expected.global.level.bytes().clone();}
        boolean matchesPending(PendingLevel pending)throws IOException{
            if(levelProof==null)return false;
            pending.before.verify();
            return levelProof.before.same(pending.before);
        }
        PendingLevel pendingAfterRefusal(IOException refused)throws IOException{
            if(levelProof==null||!RescueJournalFile.transientRefusal(refused))throw refused;
            var pending=levelProof.pending(refused);
            source.verifyOther();
            return pending;
        }

        private Image expectedImage(Path target)throws IOException{
            if(target.equals(expected.global.level.path()))return expected.global.level;
            if(target.equals(expected.global.backup.path()))return expected.global.backup;
            if(target.equals(expected.global.clocks.path()))return expected.global.clocks;
            if(target.equals(expected.weather.path()))return expected.weather;
            if(target.equals(expected.rules.path()))return expected.rules;
            return expected.borders.values().stream().filter(row->row.path().equals(target)).findFirst()
                    .orElseThrow(()->new IOException("unknown staged stock time target"));
        }
        private void verifyStages()throws IOException{
            if(levelProof!=null)levelProof.verifyStaged();
            for(var proof:clockRules)proof.verify();
            for(var stage:stages)if(!Objects.equals(expectedImage(stage.target()).digest(),stage.image().digest()))
                throw new IOException("staged time save changed: "+stage.target().getFileName());
        }
        /** The exact images against which later physical publication is checked,
         * not a second read from potentially changing temporary filenames. */
        Map<Path,byte[]> journalImages()throws IOException{
            if(used||closed)throw new IOException("stock time plan already used");
            var images=new LinkedHashMap<Path,byte[]>();
            for(var stage:stages)images.put(stage.target(),expectedImage(stage.target()).bytes().clone());
            return images;
        }

        void seal(StagedWitness witness)throws IOException{
            if(sealed||used||closed)throw new IOException("stock time plan already sealed or used");
            for(var guard:deferred)guard.verify();
            source.verify();
            verifyStages();
            verifySavedTargets(stages);
            notifyStaged(witness,stages);
            sealed=true;
        }

        StockSources publish(Runnable begins,Witness witness)throws IOException{
            if(!sealed||used||closed)throw new IOException("stock time plan is not sealed or already used");
            used=true;
            for(var guard:deferred)guard.verify();
            source.verify();
            verifyStages();
            begins.run();
            verifySavedTargets(stages);
            if(stages.size()<2||!stages.get(0).target().equals(source.global.backup.path())
                    ||!stages.get(1).target().equals(source.global.level.path()))
                throw new IOException("stock level publication pair changed");
            publishMetadataPair(stages.get(0),stages.get(1),witness);
            if(levelProof!=null)levelProof.verifyPublished();
            if(pendingClockRulesEligible())publishClockRules(witness);
            else for(int i=2;i<stages.size();i++)stages.get(i).publish(witness);
            return expected;
        }

        /** The existing named pending level may wait while these already
         * journaled, current typed sidecars finish. No retry of a sidecar or
         * unknown partial level move enters this path. */
        StockSources publishClockRulesWhilePending(PendingLevel pending,Runnable begins,Witness witness)throws IOException{
            if(!sealed||closed||sidecarsUsed||!pendingClockRulesEligible())throw new IOException("pending clock/rule cut not owned");
            pending.verify();
            if(!used){
                if(!matchesPending(pending))throw new IOException("pending clock/rule level proof differs");
                verifyStages();
                used=true;
            }
            source.verifyOther();
            for(var proof:clockRules)proof.verify();
            begins.run();
            publishClockRules(witness);
            pending.verify();
            return pending.sources(expected);
        }

        private void publishClockRules(Witness witness)throws IOException{
            if(sidecarsUsed)throw new IOException("pending clock/rule cut already used");
            sidecarsUsed=true;
            for(var proof:clockRules)proof.publish(witness);
        }

        @Override public void close()throws IOException{
            if(!closed){closed=true;closeStages(stages);}
        }
    }

    /** Only existing native current clocks/rules under the same physical
     * world's data/minecraft directory, with real before and staged inodes. */
    private record PendingClockRuleProof(Stage stage,RandomSequenceParents parents,
            ExactRandomSequenceFile before,ExactRandomSequenceFile staged,byte[] raw){
        static PendingClockRuleProof capture(Path world,Stage stage)throws IOException{
            var key=world.relativize(stage.target()).toString().replace('\\','/');
            if(!key.equals("data/minecraft/world_clocks.dat")&&!key.equals("data/minecraft/game_rules.dat")
                    ||stage.savedSource()==null||stage.savedSource().bytes()==null||stage.heldKey()==null)return null;
            byte[] raw=stage.image().bytes();
            try{
                RescueJournalPlan.validateTimedFile(key,stage.savedSource().bytes());
                RescueJournalPlan.validateTimedFile(key,raw);
            }catch(IOException|RuntimeException noncanonical){return null;}
            var parents=RandomSequenceParents.capture(world);
            var before=ExactRandomSequenceFile.capture(stage.target(),stage.savedSource().bytes());
            var staged=ExactRandomSequenceFile.capture(stage.temporary(),raw);
            if(parents==null||before==null||staged==null||!stage.heldKey().equals(staged.key())||before.key().equals(staged.key()))return null;
            var proof=new PendingClockRuleProof(stage,parents,before,staged,raw);proof.verify();return proof;
        }
        void verify()throws IOException{
            parents.verify();before.verify(stage.target(),stage.savedSource().bytes());
            staged.verify(stage.temporary(),raw);stage.verifySavedSource();
        }
        void publish(Witness witness)throws IOException{
            verify();stage.publish(witness);parents.verify();staged.verify(stage.target(),raw);
            if(!Files.notExists(stage.temporary(),NOFOLLOW_LINKS))throw new IOException("clock/rule owned temporary name survived");
        }
    }

    private static boolean canonicalLevel(byte[] image){
        try{RescueJournalPlan.validateTimedFile("level.dat",image);return true;}
        catch(IOException|RuntimeException invalid){return false;}
    }

    /** Exact current physical level pair only. An unavailable file key,
     * unknown alias, missing backup or untyped source keeps old strict path. */
    private record LevelPairBefore(Path directory,Object key,Image primary,Image backup,
            ExactRandomSequenceFile primaryIdentity,ExactRandomSequenceFile backupIdentity){
        static LevelPairBefore capture(StockSources source)throws IOException{
            var primary=source.global.level;var backup=source.global.backup;
            if(primary.bytes()==null||backup.bytes()==null||!canonicalLevel(primary.bytes())||!canonicalLevel(backup.bytes()))return null;
            Path dir=primary.path().getParent();
            if(!dir.equals(backup.path().getParent()))return null;
            var attrs=Files.readAttributes(dir,BasicFileAttributes.class,NOFOLLOW_LINKS);
            if(!attrs.isDirectory()||attrs.fileKey()==null)return null;
            try{
                if(!Integer.valueOf(1).equals(Files.getAttribute(primary.path(),"unix:nlink",NOFOLLOW_LINKS))||
                        !Integer.valueOf(1).equals(Files.getAttribute(backup.path(),"unix:nlink",NOFOLLOW_LINKS)))return null;
            }catch(UnsupportedOperationException|IllegalArgumentException unavailable){return null;}
            var first=ExactRandomSequenceFile.capture(primary.path(),primary.bytes());
            var old=ExactRandomSequenceFile.capture(backup.path(),backup.bytes());
            if(first==null||old==null||first.key().equals(old.key()))return null;
            var before=new LevelPairBefore(dir,attrs.fileKey(),primary,backup,first,old);before.verify();return before;
        }
        void directoryExact()throws IOException{
            var a=Files.readAttributes(directory,BasicFileAttributes.class,NOFOLLOW_LINKS);
            if(!a.isDirectory()||!key.equals(a.fileKey()))throw new IOException("pending level directory identity changed");
        }
        void verify()throws IOException{
            directoryExact();primaryIdentity.verify(primary.path(),primary.bytes());backupIdentity.verify(backup.path(),backup.bytes());
            if(!Integer.valueOf(1).equals(Files.getAttribute(primary.path(),"unix:nlink",NOFOLLOW_LINKS))||
                    !Integer.valueOf(1).equals(Files.getAttribute(backup.path(),"unix:nlink",NOFOLLOW_LINKS)))
                throw new IOException("pending level physical link changed");
        }
        boolean same(LevelPairBefore other){
            return directory.equals(other.directory)&&key.equals(other.key)&&primaryIdentity.equals(other.primaryIdentity)&&
                    backupIdentity.equals(other.backupIdentity)&&Objects.equals(primary.digest(),other.primary.digest())&&Objects.equals(backup.digest(),other.backup.digest());
        }
    }
    private record LevelStagedProof(LevelPairBefore before,Stage stagedBackup,Stage stagedPrimary,
            ExactRandomSequenceFile backupStageIdentity,ExactRandomSequenceFile primaryStageIdentity,byte[] intended){
        static LevelStagedProof capture(LevelPairBefore before,Stage backup,Stage primary,byte[] intended)throws IOException{
            before.verify();
            var old=ExactRandomSequenceFile.capture(backup.temporary(),before.primary.bytes());
            var next=ExactRandomSequenceFile.capture(primary.temporary(),intended);
            if(old==null||next==null||!Objects.equals(old.key(),backup.heldKey())||!Objects.equals(next.key(),primary.heldKey()))
                throw new IOException("pending level owned stages changed before publication");
            return new LevelStagedProof(before,backup,primary,old,next,intended);
        }
        void verifyStaged()throws IOException{
            before.verify();backupStageIdentity.verify(stagedBackup.temporary(),before.primary.bytes());
            primaryStageIdentity.verify(stagedPrimary.temporary(),intended);
        }
        void verifyPublished()throws IOException{
            before.directoryExact();primaryStageIdentity.verify(before.primary.path(),intended);
            backupStageIdentity.verify(before.backup.path(),before.primary.bytes());
            if(!Files.notExists(stagedPrimary.temporary(),NOFOLLOW_LINKS)||!Files.notExists(stagedBackup.temporary(),NOFOLLOW_LINKS))
                throw new IOException("pending level stage name survived publication");
        }
        PendingLevel pending(IOException refused)throws IOException{
            try{
                before.directoryExact();
                // A primary that moved, even if its final fence failed, is
                // never restaged/replaced through this owner (CAL-3142).
                before.primaryIdentity.verify(before.primary.path(),before.primary.bytes());
                primaryStageIdentity.verify(stagedPrimary.temporary(),intended);
                LevelPairBefore current=before;
                if(Files.notExists(stagedBackup.temporary(),NOFOLLOW_LINKS)){
                    backupStageIdentity.verify(before.backup.path(),before.primary.bytes());
                    var moved=new Image(before.backup.path(),before.primary.bytes(),before.primary.digest());
                    current=new LevelPairBefore(before.directory,before.key,before.primary,moved,before.primaryIdentity,backupStageIdentity);
                }else{
                    before.backupIdentity.verify(before.backup.path(),before.backup.bytes());
                    backupStageIdentity.verify(stagedBackup.temporary(),before.primary.bytes());
                }
                current.verify();return new PendingLevel(current,intended,refused);
            }catch(IOException changed){refused.addSuppressed(changed);throw refused;}
        }
    }
    static final class PendingLevel{
        private final LevelPairBefore before;
        private final byte[] intended;
        private final IOException refusal;
        private PendingLevel(LevelPairBefore before,byte[] intended,IOException refusal){this.before=before;this.intended=intended;this.refusal=refusal;}
        byte[] intended(){return intended.clone();}
        IOException refusal(){return refusal;}
        void verify()throws IOException{before.verify();}
        StockSources sources(StockSources current){return current.withLevelPair(before.primary,before.backup);}
        PendingLevel newer(byte[] raw)throws IOException{
            verify();if(!canonicalLevel(raw))throw new IOException("newest pending level image is not canonical");
            return new PendingLevel(before,raw.clone(),refusal);
        }
    }
    record LevelRetryResult(StockSources saved,PendingLevel pending){}
    /** Full exact pair restage before a known unperformed primary move.
     * The journal/lease prove the newest intended bytes outside this helper. */
    static LevelRetryResult retryPendingLevel(PendingLevel pending,StockSources sources,Witness witness)throws IOException{
        pending.verify();sources.verify();var before=pending.before;
        try(var backup=Stage.copyExisting(before.backup.path(),before.primary.bytes());
            var primary=Stage.copyExisting(before.primary.path(),pending.intended)){
            var proof=LevelStagedProof.capture(before,backup,primary,pending.intended);
            try{publishMetadataPair(backup,primary,witness);}
            catch(IOException refused){
                if(!RescueJournalFile.transientRefusal(refused))throw refused;
                return new LevelRetryResult(null,proof.pending(refused));
            }
            proof.verifyPublished();
            var next=new Image(before.primary.path(),pending.intended,SavedWorldWritePlan.digest(pending.intended));
            var prior=new Image(before.backup.path(),before.primary.bytes(),before.primary.digest());
            return new LevelRetryResult(sources.withLevelPair(next,prior),null);
        }
    }

    private static void publishMetadataPair(Stage backup,Stage level,Witness witness)throws IOException{
        backup.verifySavedSource();
        level.verifySavedSource();
        MetadataPublication.replacePair(backup.temporary,backup.target,level.temporary,level.target,witness::published);
    }

    static void write(Sources source, LevelData data, long lastPlayed, SavedWorldClocks clocks,
                      SavedWorldStart.BeforeWorldTimePublish before, Runnable begins, Witness witness) throws IOException {
        write(source,data,lastPlayed,clocks,before,begins,witness,ignored->{});
    }

    static void write(Sources source, LevelData data, long lastPlayed, SavedWorldClocks clocks,
                      SavedWorldStart.BeforeWorldTimePublish before, Runnable begins, Witness witness,
                      StagedWitness observer) throws IOException {
        source.verify();
        var levelDoc=document(source.level);
        var levelRoot=(CompoundTag)levelDoc.tag();
        var levelBytes=encode(levelDoc.name(),replace(levelRoot,"Data",
                data.writePreserving(child(levelRoot,"Data"),lastPlayed)));
        byte[] clockBytes = null;
        if (clocks.dirty()) {
            // Match the native SavedFiles root; immutable Map iteration can vary by JVM.
            var envelope = new LinkedHashMap<String,Tag>();
            envelope.put("data", clocks.pack());
            envelope.put("DataVersion", new IntTag(MinecraftProtocol.DATA_VERSION));
            clockBytes = encode(new CompoundTag(envelope));
        }
        // Finish encoding, temporary files and force before any target is touched.
        try (var backup = Stage.copy(source.backup.path, source.level.bytes);
             var level = Stage.gzip(source.level.path, levelBytes);
             var clock = clockBytes == null ? null : Stage.saved(source.clocks,clockBytes)) {
            source.verify();
            before.run();
            source.verify();
            var stages=new ArrayList<Stage>();
            stages.add(backup);
            stages.add(level);
            if(clock!=null){clock.image();stages.add(clock);}
            notifyStaged(observer,stages);
            begins.run();
            verifySavedTargets(stages);
            publishMetadataPair(backup,level,witness);
            if (clock != null) clock.publish(witness);
        }
    }

    /** Publish the validated previous level while preserving the exact old
     * name and a corrupt primary archive. Uses the same forced temporary
     * images, compare-before-publish and directory-fence owner as metadata
     * saves; no rotation of a damaged primary into the valid backup. */
    static void publishPreviousLevel(Image primary,Image previous,Path archive)throws IOException {
        if(previous.bytes()==null||(primary.bytes()==null)!=(archive==null))
            throw new IOException("invalid previous level publication images");
        var archiveBefore=archive==null?null:Image.capture(archive);
        if(archiveBefore!=null&&archiveBefore.bytes()!=null)throw new IOException("previous level archive already exists");
        try(var kept=archive==null?null:Stage.copy(archive,primary.bytes());
            var next=Stage.copy(primary.path(),previous.bytes())){
            if(!Arrays.equals(next.image().bytes(),previous.bytes())||
                    kept!=null&&!Arrays.equals(kept.image().bytes(),primary.bytes()))
                throw new IOException("previous level staged image differs");
            primary.verify();previous.verify();
            if(kept!=null){
                archiveBefore.verify();kept.publishMetadata(ignored->{});
                if(!Objects.equals(primary.digest(),Image.capture(archive).digest()))
                    throw new IOException("corrupt level archive differs");
            }
            primary.verify();previous.verify();
            next.publishMetadata(ignored->{});
            previous.verify();
            if(!Objects.equals(previous.digest(),Image.capture(primary.path()).digest()))
                throw new IOException("published previous level differs");
        }
    }

    /** The native reopened current-version first level's immutable source and
     * replacement. No temp files or target writes are made by its capture. */
    static FirstLevelPlan prepareFirstLevel(Path world,LevelData expected,long lastPlayed)throws IOException{
        var level=Image.capture(world.resolve("level.dat"));
        var backup=Image.capture(world.resolve("level.dat_old"));
        var doc=document(level);var root=(CompoundTag)doc.tag();var data=child(root,"Data");
        LevelData.requireCurrent(data);
        if(!expected.initialized()||!LevelData.parse(data).equals(expected))
            throw new IOException("reopened first level source changed or not initialized");
        var next=expected.writePreserving(data,lastPlayed);
        var raw=encode(doc.name(),replace(root,"Data",next));
        return new FirstLevelPlan(level,backup,raw,LevelData.parse(next));
    }

    static final class FirstLevelPlan {
        private final Image level,backup;
        private final byte[] raw;
        private final LevelData next;
        private boolean used;
        private FirstLevelPlan(Image level,Image backup,byte[] raw,LevelData next){this.level=level;this.backup=backup;this.raw=raw;this.next=next;}
        LevelData nextMetadata(){return next;}
        String originalDigest(){return level.digest();}
        void verifyOriginal()throws IOException{level.verify();backup.verify();}
        String publish(Runnable begins)throws IOException{
            if(used)throw new IOException("first level plan already used");
            used=true;verifyOriginal();
            try(var prior=Stage.copy(backup.path(),level.bytes());
                var next=Stage.gzip(level.path(),raw)){
                // The old primary and its own exact previous backup are the
                // before-images; neither is replaced if either drifted.
                if(!java.util.Arrays.equals(prior.image().bytes(),level.bytes()))
                    throw new IOException("staged first level backup differs");
                var replacement=next.image();
                if(!java.util.Arrays.equals(AnvilCompression.GZIP.decompress(replacement.bytes()),raw))
                    throw new IOException("staged first level replacement differs");
                verifyOriginal();
                begins.run();
                publishMetadataPair(prior,next,ignored->{});
                if(!Objects.equals(level.digest(),Image.capture(backup.path()).digest())
                        ||!Objects.equals(replacement.digest(),Image.capture(level.path()).digest()))
                    throw new IOException("published first level or exact backup differs");
                return replacement.digest();
            }
        }
    }

    /** Initialize only the spawn and initialized fields, retaining all other level data. */
    static void initializeSpawn(Path world, LevelData expected, LevelData.Spawn spawn,
                                Runnable begins, StagedWitness observer)throws IOException {
        var level=Image.capture(world.resolve("level.dat"));
        var backup=Image.capture(world.resolve("level.dat_old"));
        var doc=document(level);
        var root=(CompoundTag)doc.tag();
        var data=child(root,"Data");
        if(expected.initialized()||!LevelData.parse(data).equals(expected))
            throw new IOException("uninitialized level source changed");
        var fields=new LinkedHashMap<>(data.children());
        var pos=new LinkedHashMap<String,Tag>();
        if(fields.get("spawn") instanceof CompoundTag old)pos.putAll(old.children());
        pos.put("dimension",new calcite.wire.NbtCodec.StringTag(spawn.dimension()));
        pos.put("pos",new calcite.wire.NbtCodec.IntArrayTag(new int[]{spawn.pos().x(),spawn.pos().y(),spawn.pos().z()}));
        pos.put("yaw",new calcite.wire.NbtCodec.FloatTag(spawn.yaw()));
        pos.put("pitch",new calcite.wire.NbtCodec.FloatTag(spawn.pitch()));
        fields.put("spawn",new CompoundTag(pos));
        fields.put("initialized",new calcite.wire.NbtCodec.ByteTag((byte)1));
        try(var prior=Stage.copy(backup.path(),level.bytes());
            var next=Stage.gzip(level.path(),encode(doc.name(),replace(root,"Data",new CompoundTag(fields))))) {
            level.verify();backup.verify();
            notifyStaged(observer,List.of(prior,next));
            begins.run();
            publishMetadataPair(prior,next,ignored->{});
        }
    }

    static Image writeTicketData(Image source,CompoundTag data,Runnable begins)throws IOException {
        return writeTicketData(source,data,begins,ignored->{});
    }

    /** Publish a current-version map or map-index saved-data envelope. */
    static Image writeMapData(Image source,CompoundTag data)throws IOException {
        return writeSingleSavedData(source,data,()->{},ignored->{});
    }

    static Image writeTicketData(Image source,CompoundTag data,Runnable begins,StagedWitness observer)throws IOException {
        return writeSingleSavedData(source,data,begins,observer);
    }

    static Image writeSavedData(Image source,CompoundTag data,StagedWitness observer)throws IOException {
        return writeSingleSavedData(source,data,()->{},observer);
    }

    /** Only the existing periodic map owner lends the identity of its
     * exact private stage and before-image across this physical move. */
    static Image writeOwnedMapData(Image source,CompoundTag data,StagedWitness observer,
            StagedWitness beforeMove)throws IOException{
        return writeSingleSavedData(source,data,()->{},observer,beforeMove);
    }

    /** A complete immutable saved-data image of one of the existing fixed
     * ordinary banks. Capturing encodes and verifies only; it creates no
     * slot, private file, journal record or live dirty acknowledgement.
     * The particular typed source supplies all subsequent identity checks. */
    sealed interface FixedOrdinarySource<S> permits OrdinaryTraderSource,OrdinaryEmptyRaidSource,OrdinaryPlainBossSource,OrdinaryInitialScoreSource {
        Image image();
        void verify()throws IOException;
        void verifyParents()throws IOException;
        S replacement(Image image,ExactRandomSequenceFile identity);
    }
    @FunctionalInterface interface FixedOrdinaryJournal {
        void durable(OrdinaryPlainBossWitness witness,byte[] exact)throws IOException;
    }
    static final class FixedOrdinaryCapture<S extends FixedOrdinarySource<S>> {
        private final S source;
        private final byte[] exact;
        private final boolean changed,journalUnchanged;
        private boolean prepared,acknowledged,deferred;
        private FixedOrdinaryCapture(S source,CompoundTag data,boolean freshEnvelope,boolean journalUnchanged)throws IOException {
            this.source=source;this.journalUnchanged=journalUnchanged;
            var before=source.image();
            var envelope=freshEnvelope?new Image(before.path(),null,null):before;
            exact=AnvilCompression.GZIP.compress(savedDataBytes(envelope,data));
            source.verify();changed=!Arrays.equals(before.bytes(),exact);
        }
        S source(){return source;}
        Path target(){return source.image().path();}
        byte[] exact(){return exact.clone();}
        boolean changed(){return changed;}
        boolean hasIntent(){return changed()||journalUnchanged;}
        /** Staging is a subsequent step, not part of capture. An actual
         * existing saver can stage all its captured images before lending
         * any of their journal intents; this path still owns its old CAS. */
        PreparedFixedOrdinary<S> prepare()throws IOException{
            if(acknowledged||prepared&&!deferred)throw new IOException("ordinary fixed saved data capture already prepared");
            prepared=true;deferred=false;
            if(!changed())return new PreparedFixedOrdinary<>(this,null,null);
            source.verify();
            var stage=Stage.copyExisting(target(),exact);
            try{
                var identity=ExactRandomSequenceFile.capture(stage.temporary(),exact);
                if(identity==null||!identity.key().equals(stage.heldKey())
                        ||StockMapCheckpointCut.Identity.file(stage.temporary())==null)
                    throw new IOException("ordinary fixed saved data stage identity missing");
                return new PreparedFixedOrdinary<>(this,stage,identity);
            }catch(IOException|RuntimeException failure){
                try{stage.close();}catch(IOException cleanup){failure.addSuppressed(cleanup);}
                throw failure;
            }
        }
        FixedOrdinaryReceipt<S> publish(FixedOrdinaryJournal journal)throws IOException{
            try(var stage=prepare()){return stage.publish(journal);}
        }
        /** Only the exact physical result from this captured image is
         * accepted once; neither snapshot equality nor a journal callback
         * alone is a live owner acknowledgement. */
        S accept(FixedOrdinaryReceipt<S> receipt)throws IOException{
            if(acknowledged||receipt==null||receipt.capture!=this)
                throw new IOException("ordinary fixed saved data receipt differs");
            acknowledged=true;return receipt.saved;
        }
    }
    static final class FixedOrdinaryReceipt<S extends FixedOrdinarySource<S>> {
        private final FixedOrdinaryCapture<S> capture;
        private final S saved;
        private FixedOrdinaryReceipt(FixedOrdinaryCapture<S> capture,S saved){this.capture=capture;this.saved=saved;}
        Image image(){return saved.image();}
    }
    static final class PreparedFixedOrdinary<S extends FixedOrdinarySource<S>> implements AutoCloseable {
        private final FixedOrdinaryCapture<S> capture;
        private final Stage stage;
        private final ExactRandomSequenceFile identity;
        private boolean used,closed;
        private PreparedFixedOrdinary(FixedOrdinaryCapture<S> capture,Stage stage,ExactRandomSequenceFile identity){
            this.capture=capture;this.stage=stage;this.identity=identity;
        }
        private void verify()throws IOException{
            capture.source.verify();
            if(stage!=null)identity.verify(stage.temporary(),capture.exact);
        }
        S source(){return capture.source;}
        byte[] exact(){return capture.exact();}
        /** Only an unchanged, still privately held stage after a known
         * transient write refusal may become a typed durable debt. */
        void defer(IOException refused)throws IOException{
            if(!used||closed||stage==null||!RescueJournalFile.transientRefusal(refused))throw refused;
            verify();
            if(StockMapCheckpointCut.Identity.file(stage.temporary())==null)throw refused;
            close();capture.deferred=true;
        }
        OrdinaryPlainBossWitness intent()throws IOException{
            if(used||closed)throw new IOException("ordinary fixed saved data stage already used");
            verify();
            if(!capture.hasIntent())return null;
            return new OrdinaryPlainBossWitness(capture.target(),stage==null?capture.target():stage.temporary(),stage==null);
        }
        FixedOrdinaryReceipt<S> publish(FixedOrdinaryJournal journal)throws IOException{
            var intent=intent();used=true;
            if(intent!=null)journal.durable(intent,capture.exact());
            // Same exact original and staged identity checks before move.
            // An already named boss intent does not replace the file.
            if(stage==null){
                if(intent!=null)capture.source.verify();
                return new FixedOrdinaryReceipt<>(capture,capture.source);
            }
            verify();
            stage.publish(ignored->{});
            capture.source.verifyParents();identity.verify(stage.target(),capture.exact);
            if(!Files.notExists(stage.temporary(),NOFOLLOW_LINKS)||StockMapCheckpointCut.Identity.file(stage.target())==null)
                throw new IOException("ordinary fixed saved data moved identity changed");
            var next=new Image(stage.target(),capture.exact(),SavedWorldWritePlan.digest(capture.exact));
            return new FixedOrdinaryReceipt<>(capture,capture.source.replacement(next,identity));
        }
        @Override public void close()throws IOException{
            if(!closed){closed=true;if(stage!=null)stage.close();}
        }
    }

    /** Only the native ordinary trader bank: hold its actual existing
     * parent identities and either its exact original regular source or
     * the witnessed absent name. No generic save-data behavior changes. */
    record OrdinaryTraderSource(Image image,RandomSequenceParents parents,ExactRandomSequenceFile identity) implements FixedOrdinarySource<OrdinaryTraderSource>{
        static OrdinaryTraderSource capture(Path world)throws IOException{
            Path target=world.resolve("data/minecraft/wandering_trader.dat");
            var parents=RandomSequenceParents.capture(world);
            if(parents==null||!Files.getFileStore(target.getParent()).supportsFileAttributeView("unix"))return null;
            parents.verify();
            var image=Image.capture(target);
            ExactRandomSequenceFile identity=null;
            if(image.bytes()!=null){
                if(StockMapCheckpointCut.Identity.file(target)==null)return null;
                identity=ExactRandomSequenceFile.capture(target,image.bytes());
                if(identity==null)return null;
            }
            var source=new OrdinaryTraderSource(image,parents,identity);
            source.verify();return source;
        }
        public void verifyParents()throws IOException{parents.verify();}
        public OrdinaryTraderSource replacement(Image next,ExactRandomSequenceFile held){return new OrdinaryTraderSource(next,parents,held);}
        public void verify()throws IOException{
            try{
                parents.verify();
                if(identity!=null){
                    if(StockMapCheckpointCut.Identity.file(image.path())==null)
                        throw new IOException("wandering trader source has no unique identity");
                    identity.verify(image.path(),image.bytes());
                }
                image.verifyWritable();
                if(identity!=null)identity.verify(image.path(),image.bytes());
                parents.verify();
            }catch(IOException changed){throw new IOException("ordinary wandering trader source identity changed",changed);}
        }
    }

    /** Capture only the already bound typed trader bank. */
    static FixedOrdinaryCapture<OrdinaryTraderSource> captureOrdinaryTraderData(OrdinaryTraderSource source,CompoundTag data)throws IOException{
        return new FixedOrdinaryCapture<>(source,data,false,false);
    }

    /** Exact ordinary empty raid dimension source; no writable path is
     * accepted from data or a plugin. Attest the actual name and parents. */
    record OrdinaryEmptyRaidSource(Image image,StockMapCheckpointCut.Parents parents,ExactRandomSequenceFile identity) implements FixedOrdinarySource<OrdinaryEmptyRaidSource>{
        static OrdinaryEmptyRaidSource capture(Path world,String dimension)throws IOException{
            var target=world.resolve(StockEmptyRaidsData.key(dimension));
            var parents=StockMapCheckpointCut.Parents.capture(world,target.getParent());
            if(parents==null||!Files.getFileStore(target.getParent()).supportsFileAttributeView("unix"))return null;
            parents.verify();
            var image=Image.capture(target);
            var identity=image.bytes()==null?null:ExactRandomSequenceFile.capture(target,image.bytes());
            if(image.bytes()!=null&&(identity==null||StockMapCheckpointCut.Identity.file(target)==null))return null;
            var source=new OrdinaryEmptyRaidSource(image,parents,identity);
            source.verify();return source;
        }
        public void verifyParents()throws IOException{parents.verify();}
        public OrdinaryEmptyRaidSource replacement(Image next,ExactRandomSequenceFile held){return new OrdinaryEmptyRaidSource(next,parents,held);}
        public void verify()throws IOException{
            parents.verify();
            if(identity!=null){
                if(StockMapCheckpointCut.Identity.file(image.path())==null)throw new IOException("empty raids source lacks unique identity");
                identity.verify(image.path(),image.bytes());
            }
            image.verifyWritable();
            if(identity!=null)identity.verify(image.path(),image.bytes());
            parents.verify();
        }
    }

    static FixedOrdinaryCapture<OrdinaryEmptyRaidSource> captureOrdinaryEmptyRaidData(OrdinaryEmptyRaidSource source,CompoundTag data)throws IOException{
        return new FixedOrdinaryCapture<>(source,data,false,false);
    }

    /** Fixed world-level plaintext boss data name only, with the
     * complete original parent/source and replacement identity. */
    record OrdinaryPlainBossSource(Image image,RandomSequenceParents parents,ExactRandomSequenceFile identity) implements FixedOrdinarySource<OrdinaryPlainBossSource>{
        static OrdinaryPlainBossSource capture(Path world)throws IOException{
            var target=world.resolve(StockPlainBossBarsData.KEY);
            var parents=RandomSequenceParents.capture(world);
            if(parents==null||!Files.getFileStore(target.getParent()).supportsFileAttributeView("unix"))return null;
            parents.verify();
            var image=Image.capture(target);
            var identity=image.bytes()==null?null:ExactRandomSequenceFile.capture(target,image.bytes());
            if(image.bytes()!=null&&(identity==null||StockMapCheckpointCut.Identity.file(target)==null))return null;
            var result=new OrdinaryPlainBossSource(image,parents,identity);result.verify();return result;
        }
        public void verifyParents()throws IOException{parents.verify();}
        public OrdinaryPlainBossSource replacement(Image next,ExactRandomSequenceFile held){return new OrdinaryPlainBossSource(next,parents,held);}
        public void verify()throws IOException{
            parents.verify();
            if(identity!=null){
                if(StockMapCheckpointCut.Identity.file(image.path())==null)throw new IOException("plaintext boss source lacks unique identity");
                identity.verify(image.path(),image.bytes());
            }
            image.verifyWritable();
            if(identity!=null)identity.verify(image.path(),image.bytes());
            parents.verify();
        }
    }
    record OrdinaryPlainBossWitness(Path target,Path physical,boolean alreadyNamed){}

    static FixedOrdinaryCapture<OrdinaryPlainBossSource> captureOrdinaryPlainBossData(OrdinaryPlainBossSource source,CompoundTag data)throws IOException{
        return new FixedOrdinaryCapture<>(source,data,true,true);
    }

    /** Fixed existing local initial scoreboard source. Only its bounded
     * dummy/fake-holder projection may replace the original exact file. */
    record OrdinaryInitialScoreSource(Image image,RandomSequenceParents parents,ExactRandomSequenceFile identity) implements FixedOrdinarySource<OrdinaryInitialScoreSource>{
        static OrdinaryInitialScoreSource capture(Path world)throws IOException{
            var target=world.resolve("data/minecraft/scoreboard.dat");
            var parents=RandomSequenceParents.capture(world);
            if(parents==null||!Files.getFileStore(target.getParent()).supportsFileAttributeView("unix"))return null;
            parents.verify();
            var image=Image.capture(target);
            var identity=image.bytes()==null?null:ExactRandomSequenceFile.capture(target,image.bytes());
            if(image.bytes()!=null&&(identity==null||StockMapCheckpointCut.Identity.file(target)==null))return null;
            var source=new OrdinaryInitialScoreSource(image,parents,identity);source.verify();return source;
        }
        public void verifyParents()throws IOException{parents.verify();}
        public OrdinaryInitialScoreSource replacement(Image next,ExactRandomSequenceFile held){return new OrdinaryInitialScoreSource(next,parents,held);}
        public void verify()throws IOException{
            parents.verify();
            if(identity!=null){
                if(StockMapCheckpointCut.Identity.file(image.path())==null)throw new IOException("initial scoreboard source lacks unique identity");
                identity.verify(image.path(),image.bytes());
            }
            image.verifyWritable();
            if(identity!=null)identity.verify(image.path(),image.bytes());
            parents.verify();
        }
        CompoundTag canonicalData()throws IOException{
            return canonicalInitialScoreData(image);
        }
    }
    static CompoundTag canonicalInitialScoreData(Image image)throws IOException{
        if(image.bytes()==null)return new CompoundTag(Map.of());
        if(image.bytes().length>64*1024)throw new IOException("initial scoreboard source exceeds bounded input");
        var doc=document(image);byte[] raw=image.bytes();
        if(raw.length>=2&&(raw[0]&255)==31&&(raw[1]&255)==139)raw=AnvilCompression.GZIP.decompress(raw);
        if(raw.length>64*1024||!Arrays.equals(raw,NbtCodec.writeNamed(doc))||!doc.name().isEmpty()
                ||!(doc.tag() instanceof CompoundTag envelope)||!envelope.children().keySet().equals(java.util.Set.of("data","DataVersion"))
                ||!new IntTag(MinecraftProtocol.DATA_VERSION).equals(envelope.children().get("DataVersion"))
                ||!(envelope.children().get("data") instanceof CompoundTag data))
            throw new IOException("unsupported initial scoreboard envelope");
        calcite.runtime.StockInitialScoreboardData.packed(data);
        return data;
    }

    static FixedOrdinaryCapture<OrdinaryInitialScoreSource> captureOrdinaryInitialScoreData(OrdinaryInitialScoreSource source,CompoundTag next)throws IOException{
        return new FixedOrdinaryCapture<>(source,next,true,false);
    }

    /** Narrow current ordinary terminal ticket source; no creation or
     * alternative path. Only exact previously owned physical parents. */
    record OrdinaryClosingTicketSource(Image image,StockMapCheckpointCut.Parents parents,ExactRandomSequenceFile identity){
        static OrdinaryClosingTicketSource capture(Path world,String dimension)throws IOException{
            var target=world.resolve(StockClosingTicketData.key(dimension));
            var parents=StockMapCheckpointCut.Parents.capture(world,target.getParent());
            if(parents==null||!Files.getFileStore(target.getParent()).supportsFileAttributeView("unix"))return null;
            parents.verify();var image=Image.capture(target);
            if(image.bytes()==null||StockMapCheckpointCut.Identity.file(target)==null)return null;
            var identity=ExactRandomSequenceFile.capture(target,image.bytes());
            if(identity==null)return null;
            var result=new OrdinaryClosingTicketSource(image,parents,identity);result.verify();return result;
        }
        void verify()throws IOException{
            parents.verify();
            if(StockMapCheckpointCut.Identity.file(image.path())==null)throw new IOException("closing ticket source lacks unique identity");
            identity.verify(image.path(),image.bytes());image.verifyWritable();identity.verify(image.path(),image.bytes());
            parents.verify();
        }
    }
    @FunctionalInterface interface OrdinaryClosingTicketJournal {void durable(Staged stage,byte[] exact)throws IOException;}
    static OrdinaryClosingTicketSource writeOrdinaryClosingTicketData(OrdinaryClosingTicketSource source,CompoundTag data,
            OrdinaryClosingTicketJournal journal)throws IOException{
        var before=source.image;
        var encoded=AnvilCompression.GZIP.compress(savedDataBytes(new Image(before.path(),null,null),data));
        source.verify();
        if(Arrays.equals(before.bytes(),encoded))return source;
        try(var stage=Stage.copyExisting(before.path(),encoded)){
            var identity=ExactRandomSequenceFile.capture(stage.temporary(),encoded);
            if(identity==null||!identity.key().equals(stage.heldKey())
                    ||StockMapCheckpointCut.Identity.file(stage.temporary())==null)
                throw new IOException("closing ticket stage identity missing");
            source.verify();identity.verify(stage.temporary(),encoded);
            journal.durable(new Staged(stage.target(),stage.temporary()),encoded.clone());
            source.verify();identity.verify(stage.temporary(),encoded);
            stage.publish(ignored->{});
            source.parents.verify();identity.verify(stage.target(),encoded);
            if(!Files.notExists(stage.temporary(),NOFOLLOW_LINKS)||StockMapCheckpointCut.Identity.file(stage.target())==null)
                throw new IOException("closing ticket moved identity changed");
            return new OrdinaryClosingTicketSource(new Image(stage.target(),encoded,SavedWorldWritePlan.digest(encoded)),source.parents,identity);
        }
    }

    @FunctionalInterface interface OrdinaryMapJournal {void durable(List<Image> exact)throws IOException;}
    private record OwnedMapStage(StockMapCheckpointCut cut,Stage stage,Image image){
        Staged witness(){return new Staged(stage.target(),stage.temporary());}
        void verify()throws IOException{
            verifyOwnedName();
            cut.beforeMove(witness());stage.image();
            verifyOwnedName();
        }
        private void verifyOwnedName()throws IOException{
            var identity=Files.readAttributes(stage.temporary(),BasicFileAttributes.class,NOFOLLOW_LINKS);
            if(stage.heldKey()==null||!identity.isRegularFile()||!stage.heldKey().equals(identity.fileKey()))
                throw new IOException("ordinary map stage no longer has its original held identity");
        }
    }
    private static final class OwnedMapStages implements AutoCloseable{
        final List<OwnedMapStage> rows=new ArrayList<>();
        @Override public void close()throws IOException{
            IOException failure=null;
            for(var row:rows)try{row.stage.close();}
            catch(IOException e){if(failure==null)failure=e;else failure.addSuppressed(e);}
            if(failure!=null)throw failure;
        }
    }

    /** The synchronous ordinary journaled existing-map cut lends the same
     * physical before/stage witnesses as the periodic map owner. Force and
     * attest every changed private source before its single durable intent;
     * only then may any actual map name be replaced. */
    static void writeOrdinaryMapCut(List<StockMapCheckpointCut.Group.Row> cuts,Runnable begins,
            OrdinaryMapJournal journal,Witness published)throws IOException{
        if(cuts.isEmpty()||cuts.size()>32)throw new IOException("ordinary map cut outside bounded owner");
        try(var held=new OwnedMapStages()){
            long bytes=0;
            for(var captured:cuts){
                var cut=captured.cut;
                cut.verifySource();
                var image=cut.source();
                var stage=Stage.savedEncoded(image,captured.exact(),true);
                if(stage==null){cut.accepted(image);continue;}
                // Record the owned name immediately, even if its prepared
                // physical witness is rejected before the durable callback.
                final Image staged;
                try{staged=stage.image();}
                catch(IOException|RuntimeException|Error rejected){
                    try{stage.close();}catch(IOException cleanup){rejected.addSuppressed(cleanup);}
                    throw rejected;
                }
                var row=new OwnedMapStage(cut,stage,staged);
                held.rows.add(row);
                if((bytes+=image.bytes().length+(long)row.image.bytes().length)>(8L<<20))
                    throw new IOException("ordinary map cut exceeds held-byte budget");
                cut.prepared(row.witness());
            }
            if(held.rows.isEmpty())return;
            for(var row:held.rows)row.verify();
            begins.run();journal.durable(held.rows.stream().map(OwnedMapStage::image).toList());
            for(var row:held.rows){
                row.verify();row.stage.publish(ignored->{});row.cut.accepted(row.image);
                published.published(row.image.path());
            }
            // The whole captured cut owns the final receipts. A later rename
            // cannot accept an earlier substituted physical map name.
            for(var row:cuts)row.cut.accepted(row.cut.saved);
        }
    }

    /** Exactly the three preexisting typed ordinary saved-data files.
     * No arbitrary saved-data destination or provider is admitted here. */
    enum RetrySavedKind {
        RANDOM_SEQUENCES("data/minecraft/random_sequences.dat"),
        SCHEDULE("data/minecraft/scheduled_events.dat"),
        STOPWATCHES("data/minecraft/stopwatches.dat");
        private final String key;
        RetrySavedKind(String key){this.key=key;}
        String key(){return key;}
    }
    @FunctionalInterface interface RandomSequenceJournal {void durable(Staged stage,byte[] raw)throws IOException;}
    @FunctionalInterface interface RandomSequenceLease {void verify()throws IOException;}
    @FunctionalInterface interface RandomSequenceReissueWitness {
        void beforeMove(int attempt,Path temporary,Path target,byte[] exactRaw)throws IOException;
        default void beforeDirectorySync(int attempt,Path formerTemporary,Path target,byte[] exactRaw)throws IOException{}
    }
    private static final class RandomSequenceMove { boolean moved, syncing; }
    static final class PendingRandomSequence {
        private final RetrySavedKind kind;
        private final Image before;
        private final ExactRandomSequenceFile identity;
        private final RandomSequenceParents parents;
        private final byte[] intended;
        private final CompoundTag state;
        private final IOException refusal;
        private PendingRandomSequence(RetrySavedKind kind,Image before,ExactRandomSequenceFile identity,RandomSequenceParents parents,
                byte[] intended,CompoundTag state,IOException refusal){
            this.kind=kind;this.before=before;this.identity=identity;this.parents=parents;this.intended=intended;this.state=state;this.refusal=refusal;
        }
        byte[] intended(){return intended.clone();}
        boolean captured(CompoundTag value){return state.equals(value);}
        IOException refusal(){return refusal;}
    }
    record RandomSequenceSaveResult(Image saved,PendingRandomSequence pending){
        static RandomSequenceSaveResult saved(Image image){return new RandomSequenceSaveResult(image,null);}
        static RandomSequenceSaveResult deferred(PendingRandomSequence pending){return new RandomSequenceSaveResult(null,pending);}
    }

    /** D2576 existing canonical RandomSequences only. Reissue one complete
     * saved file after its exact journal is durable and a refused move is
     * proven not to have changed either the old target or staged bytes. */
    static Image writeStockRandomSequenceData(Path world,Image source,CompoundTag data,StagedWitness ordinary,
            RandomSequenceJournal journal,RandomSequenceLease lease,RandomSequenceReissueWitness witness)throws IOException{
        return writeStockRandomSequenceData(world,source,data,ordinary,journal,lease,witness,false).saved();
    }
    static RandomSequenceSaveResult writeStockRandomSequenceData(Path world,Image source,CompoundTag data,StagedWitness ordinary,
            RandomSequenceJournal journal,RandomSequenceLease lease,RandomSequenceReissueWitness witness,boolean defer)throws IOException{
        return writeStockRetriableSavedData(RetrySavedKind.RANDOM_SEQUENCES,world,source,data,ordinary,journal,lease,witness,defer);
    }
    static RandomSequenceSaveResult writeStockRetriableSavedData(RetrySavedKind kind,Path world,Image source,CompoundTag data,
            StagedWitness ordinary,RandomSequenceJournal journal,RandomSequenceLease lease,RandomSequenceReissueWitness witness,boolean defer)throws IOException{
        Path target=world.resolve(kind.key());
        if(kind!=RetrySavedKind.RANDOM_SEQUENCES&&!source.path().equals(target))
            throw new IOException("ordinary saved-data retry target differs");
        byte[] encoded=AnvilCompression.GZIP.compress(savedDataBytes(source,data));
        if(!source.path().equals(target)||source.bytes()==null||!canonicalRetrySavedData(kind,source.bytes())||!canonicalRetrySavedData(kind,encoded))
            return RandomSequenceSaveResult.saved(writeSingleSavedData(source,data,()->{},ordinary));
        source.verifyWritable();
        if(Arrays.equals(source.bytes(),encoded))return RandomSequenceSaveResult.saved(source);
        var parent=RandomSequenceParents.capture(world);
        var prior=ExactRandomSequenceFile.capture(target,source.bytes());
        if(parent==null||prior==null)return RandomSequenceSaveResult.saved(writeSingleSavedData(source,data,()->{},ordinary));
        try(var firstOwner=OwnedRandomSequenceStage.create(target,encoded,parent)){
            var first=firstOwner.stage();var staged=firstOwner.identity();
            if(staged==null){
                // No retry proof on a filesystem without file identity.
                // Keep the existing ordinary saved-data publication.
                var expected=first.image();if(!Arrays.equals(encoded,expected.bytes()))throw new IOException("staged random sequences changed");
                source.verifyWritable();notifyStaged(ordinary,List.of(first));source.verifyWritable();first.publish(ignored->{});return RandomSequenceSaveResult.saved(expected);
            }
            lease.verify();parent.verify();prior.verify(target,source.bytes());source.verifyWritable();
            journal.durable(new Staged(target,first.temporary()),encoded);
            lease.verify();parent.verify();prior.verify(target,source.bytes());staged.verify(first.temporary(),encoded);
            return publishRetriablePrepared(kind,source,data,encoded,parent,prior,firstOwner,lease,witness,defer);
        }
    }

    /** Same already-journaled exact scalar physical/reissue owner. The
     * healthy ready cut may supply its first already-forced stage; no new
     * retry classification, pending type or target publication path. */
    private static RandomSequenceSaveResult publishRetriablePrepared(RetrySavedKind kind,Image source,CompoundTag data,
            byte[] encoded,RandomSequenceParents parent,ExactRandomSequenceFile prior,
            OwnedRandomSequenceStage firstOwner,RandomSequenceLease lease,RandomSequenceReissueWitness witness,
            boolean defer)throws IOException {
        Path target=source.path();
        var first=firstOwner.stage();var staged=firstOwner.identity();
        var firstMove=firstOwner.move();
        try{
            publishRandomSequence(first,staged,prior,source,encoded,parent,lease,witness,firstMove,1);
        }catch(IOException refused){
            if(!RescueJournalFile.transientRefusal(refused))throw refused;
            // A refused move must retain the exact previous target and
            // first temporary. A refused directory sync may instead have
            // a known completed move of the exact staged inode. Never
            // classify an uncertain move or a later read failure as sync.
            if(firstMove.moved&&!firstMove.syncing)throw refused;
            var beforeRetry=firstMove.moved?new Image(target,encoded,SavedWorldWritePlan.digest(encoded)):source;
            var beforeIdentity=firstMove.moved?staged:prior;
            try{
                verifyRandomSequenceRetry(first,staged,beforeIdentity,beforeRetry,encoded,parent,lease,firstMove.moved);
            }catch(IOException changed){refused.addSuppressed(changed);throw refused;}
            try(var retryOwner=OwnedRandomSequenceStage.create(target,encoded,parent)){
                var retry=retryOwner.stage();var replacement=retryOwner.identity();
                if(replacement==null)throw new IOException("restaged random sequences lack exact file identity");
                verifyRandomSequenceRetry(first,staged,beforeIdentity,beforeRetry,encoded,parent,lease,firstMove.moved);
                try{publishRandomSequence(retry,replacement,beforeIdentity,beforeRetry,encoded,parent,lease,witness,retryOwner.move(),2);}
                catch(IOException again){
                    if(!defer)throw again;
                    // Both actual owned temporary resources must close
                    // cleanly before a pending file is admitted.
                    return RandomSequenceSaveResult.deferred(pendingRandomSequence(kind,retryOwner,beforeRetry,beforeIdentity,parent,encoded,data,lease,again));
                }
            }catch(IOException again){again.addSuppressed(refused);throw again;}
        }
        return RandomSequenceSaveResult.saved(new Image(target,encoded,SavedWorldWritePlan.digest(encoded)));
    }

    /** A single existing fixed typed ready row, with its actual physical
     * before-image and private forced source held. Unsupported/no-op rows
     * retain the complete prior scalar checkpoint path. */
    static final class OrdinaryReadySavedData implements AutoCloseable {
        private final RetrySavedKind kind;
        private final Image source;
        private final CompoundTag captured;
        private final byte[] encoded;
        private final RandomSequenceParents parents;
        private final ExactRandomSequenceFile prior;
        private final OwnedRandomSequenceStage stage;
        private final RandomSequenceLease lease;
        private final RandomSequenceReissueWitness witness;
        private final Candidate candidate;
        private boolean published;
        private OrdinaryReadySavedData(Candidate candidate,OwnedRandomSequenceStage stage){
            this.candidate=candidate;this.stage=stage;kind=candidate.kind;source=candidate.source;
            captured=candidate.captured;encoded=candidate.raw;parents=candidate.parents;prior=candidate.prior;
            lease=candidate.lease;witness=candidate.witness;
        }
        /** A published or precisely deferred physical outcome belongs to
         * one specific immutable cut and may be acknowledged exactly once. */
        static final class Receipt {
            private Candidate candidate;
            private final RandomSequenceSaveResult result;
            private Receipt(Candidate candidate,RandomSequenceSaveResult result){this.candidate=candidate;this.result=result;}
            RandomSequenceSaveResult accept(Candidate expected)throws IOException{
                if(candidate==null||candidate!=expected)throw new IOException("foreign or repeated ordinary ancillary receipt");
                candidate=null;return result;
            }
        }
        // Complete the no-op/shape/identity selection for all selected rows
        // before any one of them creates or forces a temporary file.
        record Candidate(RetrySavedKind kind,Image source,CompoundTag captured,byte[] raw,
                RandomSequenceParents parents,ExactRandomSequenceFile prior,RandomSequenceLease lease,
                RandomSequenceReissueWitness witness){
            Candidate{raw=raw.clone();}
            @Override public byte[] raw(){return raw.clone();}
        }
        static Candidate capture(RetrySavedKind kind,Path world,Image source,CompoundTag captured,
                RandomSequenceLease lease,RandomSequenceReissueWitness witness)throws IOException {
            lease.verify();
            try{
                if(!source.path().equals(world.resolve(kind.key()))||source.bytes()==null||source.bytes().length>256*1024
                        ||!canonicalRetrySavedData(kind,source.bytes()))return null;
                var raw=AnvilCompression.GZIP.compress(savedDataBytes(source,captured));
                if(raw.length>256*1024||!canonicalRetrySavedData(kind,raw)||Arrays.equals(source.bytes(),raw))return null;
                source.verifyWritable();
                var parents=RandomSequenceParents.capture(world);var prior=ExactRandomSequenceFile.capture(source.path(),source.bytes());
                if(parents==null||prior==null)return null;
                // No new parent or shared/aliased filesystem target is admitted
                // to the grouped owner, even if otherwise readable by scalar save.
                if(!singleLink(source.path()))return null;
                parents.verify();
                return new Candidate(kind,source,captured,raw,parents,prior,lease,witness);
            }catch(IOException|IllegalArgumentException unavailable){
                // No temporary or target has been touched. The original
                // independent scalar order diagnoses an unsupported source.
                return null;
            }
        }
        static OrdinaryReadySavedData prepare(Candidate candidate)throws IOException{
            var source=candidate.source();var raw=candidate.raw;var parents=candidate.parents();var prior=candidate.prior();
            candidate.lease().verify();parents.verify();prior.verify(source.path(),source.bytes());source.verifyWritable();
            if(!singleLink(source.path()))return null;
            var staged=Stage.copyExisting(source.path(),raw);
            final OwnedRandomSequenceStage held;
            try{
                var exact=ExactRandomSequenceFile.capture(staged.temporary(),raw);
                if(exact==null||!singleLink(staged.temporary())){staged.close();return null;}
                held=new OwnedRandomSequenceStage(staged,exact,parents,new RandomSequenceMove());
            }catch(IOException|RuntimeException failure){
                try{staged.close();}catch(IOException close){failure.addSuppressed(close);}
                throw failure;
            }
            var ready=new OrdinaryReadySavedData(candidate,held);
            try{ready.verify();return ready;}
            catch(IOException|RuntimeException failure){
                try{ready.close();}catch(IOException close){failure.addSuppressed(close);}
                throw failure;
            }
        }
        private static boolean singleLink(Path path)throws IOException{
            try{return Integer.valueOf(1).equals(Files.getAttribute(path,"unix:nlink",NOFOLLOW_LINKS));}
            catch(UnsupportedOperationException|IllegalArgumentException unavailable){return false;}
        }
        void verify()throws IOException{
            if(published)throw new IOException("ordinary ready saved-data already published");
            lease.verify();parents.verify();prior.verify(source.path(),source.bytes());source.verifyWritable();
            stage.identity().verify(stage.stage().temporary(),encoded);
            if(!singleLink(source.path())||!singleLink(stage.stage().temporary()))
                throw new IOException("ordinary ready saved-data aliased physical source");
        }
        RetrySavedKind kind(){return kind;}
        CompoundTag captured(){return captured;}
        Staged intent(){return new Staged(source.path(),stage.stage().temporary());}
        byte[] intended(){return encoded.clone();}
        Receipt publish()throws IOException{
            verify();
            published=true;
            try(stage){
                return new Receipt(candidate,publishRetriablePrepared(kind,source,captured,encoded,parents,prior,stage,lease,witness,true));
            }
        }
        @Override public void close()throws IOException{if(!published)stage.close();}
    }

    /** Local paired chest RNG stage. The existing canonical bank and a
     * previously witnessed genuinely fresh absent bank have separate
     * physical source rules, no wider ordinary saved-data admission. */
    interface PendingChestSequenceStage extends AutoCloseable {
        Image source();
        Staged intent();
        byte[] intended();
        void verify()throws IOException;
        Image publish()throws IOException;
        @Override void close()throws IOException;
    }
    static PendingChestSequenceStage preparePendingChestSequence(Path world,Image source,CompoundTag data,
            FreshChestSequenceSource fresh,RandomSequenceLease lease,RandomSequenceReissueWitness witness)throws IOException{
        if(source.bytes()==null)
            return fresh==null?null:fresh.prepare(source,data,lease,witness);
        var candidate=OrdinaryReadySavedData.capture(RetrySavedKind.RANDOM_SEQUENCES,world,source,data,lease,witness);
        if(candidate==null)return null;
        var held=OrdinaryReadySavedData.prepare(candidate);
        if(held==null)return null;
        return new PendingChestSequenceStage(){
            public Image source(){return candidate.source();}
            public Staged intent(){return held.intent();}
            public byte[] intended(){return held.intended();}
            public void verify()throws IOException{held.verify();}
            public Image publish()throws IOException{
                var saved=held.publish().accept(candidate);
                if(saved.pending()!=null)throw saved.pending().refusal(); // pair cannot become an independent retry
                return saved.saved();
            }
            public void close()throws IOException{held.close();}
        };
    }

    /** Minted only from the actual pristine initial spawn owner's exact
     * persisted generator and missing bank before terrain/player work.
     * Parent and generator identities persist until first publication;
     * no cold initialized world's missing name can manufacture this cut. */
    static final class FreshChestSequenceSource {
        private final Image absent,generator;
        private final RandomSequenceParents parents;
        private final ExactRandomSequenceFile generatorIdentity;
        private boolean consumed;
        private FreshChestSequenceSource(Image absent,Image generator,RandomSequenceParents parents,
                ExactRandomSequenceFile generatorIdentity){
            this.absent=absent;this.generator=generator;this.parents=parents;this.generatorIdentity=generatorIdentity;
        }
        static FreshChestSequenceSource capture(Path world,Image generator)throws IOException{
            if(!generator.path().equals(world.resolve("data/minecraft/world_gen_settings.dat"))||generator.bytes()==null)return null;
            var parents=RandomSequenceParents.capture(world);
            var identity=ExactRandomSequenceFile.capture(generator.path(),generator.bytes());
            if(parents==null||identity==null||StockMapCheckpointCut.Identity.file(generator.path())==null)return null;
            var absent=Image.capture(world.resolve(RetrySavedKind.RANDOM_SEQUENCES.key()));
            if(absent.bytes()!=null)return null;
            var proof=new FreshChestSequenceSource(absent,generator,parents,identity);
            proof.verify(absent);return proof;
        }
        boolean ready(Image held){
            try{verify(held);return true;}catch(IOException changed){return false;}
        }
        private void verify(Image held)throws IOException{
            if(consumed||held.bytes()!=null||!held.path().equals(absent.path())||
                    !Files.notExists(absent.path(),NOFOLLOW_LINKS))
                throw new IOException("fresh stock sequence name is no longer absent");
            parents.verify();generatorIdentity.verify(generator.path(),generator.bytes());
            if(StockMapCheckpointCut.Identity.file(generator.path())==null)throw new IOException("fresh sequence generator alias");
            absent.verify();parents.verify();
        }
        PendingChestSequenceStage prepare(Image held,CompoundTag data,RandomSequenceLease lease,
                RandomSequenceReissueWitness witness)throws IOException{
            lease.verify();if(!ready(held))return null;
            var raw=AnvilCompression.GZIP.compress(savedDataBytes(absent,data));
            if(raw.length>256*1024||!canonicalRetrySavedData(RetrySavedKind.RANDOM_SEQUENCES,raw))return null;
            var stage=Stage.copyExisting(absent.path(),raw);
            try{
                var identity=ExactRandomSequenceFile.capture(stage.temporary(),raw);
                if(identity==null||!identity.key().equals(stage.heldKey())||
                        StockMapCheckpointCut.Identity.file(stage.temporary())==null){stage.close();return null;}
                var prepared=new PendingChestSequenceStage(){
                    private boolean moved;
                    public Image source(){return held;}
                    public Staged intent(){return new Staged(absent.path(),stage.temporary());}
                    public byte[] intended(){return raw.clone();}
                    public void verify()throws IOException{
                        if(moved)throw new IOException("fresh stock sequence stage already moved");
                        lease.verify();FreshChestSequenceSource.this.verify(held);identity.verify(stage.temporary(),raw);
                        if(StockMapCheckpointCut.Identity.file(stage.temporary())==null)
                            throw new IOException("fresh stock sequence stage aliased");
                    }
                    public Image publish()throws IOException{
                        verify();
                        if(witness!=null)witness.beforeMove(1,stage.temporary(),stage.target(),raw.clone());
                        verify();
                        // The exact absent name is held by the original
                        // exclusive owner. No REPLACE_EXISTING or retry of
                        // a possibly now-visible new file.
                        Files.move(stage.temporary(),stage.target(),StandardCopyOption.ATOMIC_MOVE);
                        moved=true;verifyMovedRandomSequence(stage,identity,raw,parents,lease);
                        generatorIdentity.verify(generator.path(),generator.bytes());
                        if(witness!=null)witness.beforeDirectorySync(1,stage.temporary(),stage.target(),raw.clone());
                        RescueFilesystem.syncDirectory(stage.target().getParent());
                        verifyMovedRandomSequence(stage,identity,raw,parents,lease);
                        generatorIdentity.verify(generator.path(),generator.bytes());
                        if(StockMapCheckpointCut.Identity.file(stage.target())==null)
                            throw new IOException("fresh stock sequence published identity aliased");
                        consumed=true;
                        return new Image(stage.target(),raw,SavedWorldWritePlan.digest(raw));
                    }
                    public void close()throws IOException{stage.close();}
                };
                prepared.verify();return prepared;
            }catch(IOException|RuntimeException failure){
                try{stage.close();}catch(IOException close){failure.addSuppressed(close);}throw failure;
            }
        }
    }

    /** A later ordinary tick may retry only the previously proven single
     * file. Journal verification is performed by the journal owner before
     * calling this method; a newer state gets a fresh record before move. */
    static RandomSequenceSaveResult retryPendingRandomSequence(PendingRandomSequence pending,CompoundTag latest,
            RandomSequenceJournal journal,RandomSequenceLease lease,RandomSequenceReissueWitness witness)throws IOException{
        lease.verify();pending.parents.verify();pending.identity.verify(pending.before.path(),pending.before.bytes());pending.before.verifyWritable();
        var intended=latest.equals(pending.state)?pending.intended:AnvilCompression.GZIP.compress(savedDataBytes(pending.before,latest));
        if(!canonicalRetrySavedData(pending.kind,intended))throw new IOException("newer pending saved state is not canonical");
        // A partially created new temporary has no exact moved/staged
        // proof. Preserve the existing owner fence for that failure.
        try(var staged=OwnedRandomSequenceStage.create(pending.before.path(),intended,pending.parents)){
            if(staged.identity()==null)throw new IOException("pending RNG reissue lost temporary identity");
            lease.verify();pending.parents.verify();pending.identity.verify(pending.before.path(),pending.before.bytes());
            if(!Arrays.equals(intended,pending.intended))journal.durable(new Staged(pending.before.path(),staged.stage().temporary()),intended);
            try{publishRandomSequence(staged.stage(),staged.identity(),pending.identity,pending.before,intended,pending.parents,lease,witness,staged.move(),1);}
            catch(IOException refused){return RandomSequenceSaveResult.deferred(pendingRandomSequence(pending.kind,staged,pending.before,pending.identity,pending.parents,intended,latest,lease,refused));}
            return RandomSequenceSaveResult.saved(new Image(pending.before.path(),intended,SavedWorldWritePlan.digest(intended)));
        }
    }

    /** A new actual save of a fixed file that is still in backoff must
     * reach the journal now, even while its physical move waits. Never
     * modify the exact pending target or reset its physical retry clock. */
    static PendingRandomSequence refreshPendingSavedData(PendingRandomSequence pending,CompoundTag latest,
            RandomSequenceJournal journal,RandomSequenceLease lease)throws IOException{
        if(pending.kind==RetrySavedKind.RANDOM_SEQUENCES)throw new IOException("ordinary ancillary refresh does not change RNG owner");
        return refreshPendingKnownFile(pending,latest,journal,lease);
    }

    static PendingRandomSequence refreshPendingStockRandomSequence(PendingRandomSequence pending,CompoundTag latest,
            RandomSequenceJournal journal,RandomSequenceLease lease)throws IOException{
        if(pending.kind!=RetrySavedKind.RANDOM_SEQUENCES)throw new IOException("wrong ordinary random-sequence retry owner");
        return refreshPendingKnownFile(pending,latest,journal,lease);
    }

    private static PendingRandomSequence refreshPendingKnownFile(PendingRandomSequence pending,CompoundTag latest,
            RandomSequenceJournal journal,RandomSequenceLease lease)throws IOException{
        lease.verify();pending.parents.verify();pending.identity.verify(pending.before.path(),pending.before.bytes());pending.before.verifyWritable();
        if(pending.captured(latest))return pending;
        var raw=AnvilCompression.GZIP.compress(savedDataBytes(pending.before,latest));
        if(!canonicalRetrySavedData(pending.kind,raw))throw new IOException("newer pending saved state is not canonical");
        if(!Arrays.equals(raw,pending.intended)){
            try(var staged=OwnedRandomSequenceStage.create(pending.before.path(),raw,pending.parents)){
                if(staged.identity()==null)throw new IOException("pending saved-data journal refresh lacks temporary identity");
                lease.verify();pending.parents.verify();pending.identity.verify(pending.before.path(),pending.before.bytes());
                staged.identity().verify(staged.stage().temporary(),raw);
                journal.durable(new Staged(pending.before.path(),staged.stage().temporary()),raw);
                lease.verify();pending.parents.verify();pending.identity.verify(pending.before.path(),pending.before.bytes());
                pending.before.verifyWritable();staged.identity().verify(staged.stage().temporary(),raw);
            }
        }
        return new PendingRandomSequence(pending.kind,pending.before,pending.identity,pending.parents,raw,latest,pending.refusal);
    }

    private static PendingRandomSequence pendingRandomSequence(RetrySavedKind kind,OwnedRandomSequenceStage failed,Image before,
            ExactRandomSequenceFile beforeIdentity,RandomSequenceParents parents,byte[] raw,CompoundTag state,
            RandomSequenceLease lease,IOException refusal)throws IOException{
        var move=failed.move();
        if(!RescueJournalFile.transientRefusal(refusal)||move.moved&&!move.syncing)throw refusal;
        var current=move.moved?new Image(before.path(),raw,SavedWorldWritePlan.digest(raw)):before;
        var currentIdentity=move.moved?failed.identity():beforeIdentity;
        try{verifyRandomSequenceRetry(failed.stage(),failed.identity(),currentIdentity,current,raw,parents,lease,move.moved);}
        catch(IOException changed){refusal.addSuppressed(changed);throw refusal;}
        return new PendingRandomSequence(kind,current,currentIdentity,parents,raw,state,refusal);
    }

    /** The exact retry's temporary must never remove an unrelated file
     * substituted at its generated name. Existing ordinary path unchanged. */
    private record OwnedRandomSequenceStage(Stage stage,ExactRandomSequenceFile identity,RandomSequenceParents parents,
            RandomSequenceMove move) implements AutoCloseable {
        static OwnedRandomSequenceStage create(Path target,byte[] raw,RandomSequenceParents parents)throws IOException{
            var staged=Stage.copy(target,raw);
            var identity=ExactRandomSequenceFile.capture(staged.temporary(),raw);
            return new OwnedRandomSequenceStage(staged,identity,parents,new RandomSequenceMove());
        }
        @Override public void close()throws IOException{
            if(Files.notExists(stage.temporary(),NOFOLLOW_LINKS))return;
            if(move.moved)throw new IOException("random sequences already moved temporary name reappeared");
            if(identity!=null){
                parents.verify();var attrs=Files.readAttributes(stage.temporary(),BasicFileAttributes.class,NOFOLLOW_LINKS);
                if(!attrs.isRegularFile()||!identity.key().equals(attrs.fileKey()))
                    throw new IOException("random sequences staged temporary no longer owned");
            }
            stage.close();
        }
    }

    private static boolean canonicalRetrySavedData(RetrySavedKind kind,byte[] bytes){
        try{RescueJournalPlan.validateTimedFile(kind.key(),bytes);return true;}
        catch(IOException|RuntimeException invalid){return false;}
    }

    private record ExactRandomSequenceFile(Object key,long extent,java.nio.file.attribute.FileTime modified) {
        static ExactRandomSequenceFile capture(Path path,byte[] raw)throws IOException{
            var attrs=Files.readAttributes(path,BasicFileAttributes.class,NOFOLLOW_LINKS);
            if(!attrs.isRegularFile()||attrs.size()!=raw.length)throw new IOException("random sequences physical extent differs");
            var found=Image.capture(path);
            var after=Files.readAttributes(path,BasicFileAttributes.class,NOFOLLOW_LINKS);
            if(!after.isRegularFile()||after.size()!=attrs.size()||!Objects.equals(after.fileKey(),attrs.fileKey())
                    ||!after.lastModifiedTime().equals(attrs.lastModifiedTime())||!Arrays.equals(found.bytes(),raw))
                throw new IOException("random sequences exact physical image differs");
            return attrs.fileKey()==null?null:new ExactRandomSequenceFile(attrs.fileKey(),attrs.size(),attrs.lastModifiedTime());
        }
        void verify(Path path,byte[] raw)throws IOException{
            if(!equals(capture(path,raw)))throw new IOException("random sequences physical identity changed");
        }
    }

    private record RandomSequenceParents(List<Path> paths,List<Object> identities){
        static RandomSequenceParents capture(Path world)throws IOException{
            var paths=List.of(world,world.resolve("data"),world.resolve("data/minecraft"));var keys=new ArrayList<Object>(3);
            for(Path path:paths){
                var attrs=Files.readAttributes(path,BasicFileAttributes.class,NOFOLLOW_LINKS);
                if(!attrs.isDirectory())throw new IOException("random sequences save parent changed");
                if(attrs.fileKey()==null)return null;keys.add(attrs.fileKey());
            }
            return new RandomSequenceParents(paths,List.copyOf(keys));
        }
        void verify()throws IOException{
            for(int i=0;i<paths.size();i++){
                var attrs=Files.readAttributes(paths.get(i),BasicFileAttributes.class,NOFOLLOW_LINKS);
                if(!attrs.isDirectory()||!identities.get(i).equals(attrs.fileKey()))throw new IOException("random sequences save parent identity changed");
            }
        }
    }

    private static void verifyRandomSequenceRetry(Stage first,ExactRandomSequenceFile staged,ExactRandomSequenceFile beforeIdentity,
            Image before,byte[] encoded,RandomSequenceParents parents,RandomSequenceLease lease,boolean moved)throws IOException{
        lease.verify();parents.verify();beforeIdentity.verify(first.target(),before.bytes());before.verifyWritable();
        if(moved){
            if(!Files.notExists(first.temporary(),NOFOLLOW_LINKS))throw new IOException("random sequences moved temporary name reappeared");
        }else staged.verify(first.temporary(),encoded);
    }

    private static void publishRandomSequence(Stage stage,ExactRandomSequenceFile intended,ExactRandomSequenceFile prior,
            Image source,byte[] encoded,RandomSequenceParents parents,RandomSequenceLease lease,
            RandomSequenceReissueWitness witness,RandomSequenceMove move,int attempt)throws IOException{
        lease.verify();parents.verify();prior.verify(stage.target(),source.bytes());source.verifyWritable();intended.verify(stage.temporary(),encoded);
        if(witness!=null)witness.beforeMove(attempt,stage.temporary(),stage.target(),encoded.clone());
        lease.verify();parents.verify();prior.verify(stage.target(),source.bytes());intended.verify(stage.temporary(),encoded);
        Files.move(stage.temporary(),stage.target(),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
        move.moved=true;
        verifyMovedRandomSequence(stage,intended,encoded,parents,lease);
        // Only a refusal at this known completed-move directory-fence
        // boundary can select the native full-file post-move reissue.
        move.syncing=true;
        if(witness!=null)witness.beforeDirectorySync(attempt,stage.temporary(),stage.target(),encoded.clone());
        RescueFilesystem.syncDirectory(stage.target().getParent());
        move.syncing=false;
        verifyMovedRandomSequence(stage,intended,encoded,parents,lease);
    }

    private static void verifyMovedRandomSequence(Stage stage,ExactRandomSequenceFile intended,byte[] encoded,
            RandomSequenceParents parents,RandomSequenceLease lease)throws IOException{
        lease.verify();parents.verify();intended.verify(stage.target(),encoded);
        if(!Files.notExists(stage.temporary(),NOFOLLOW_LINKS))throw new IOException("random sequences staged name retained after publication");
    }

    /** Native map index + new map are a single recoverable saved-data family (CAL-1039). */
    static Image writeMapFamily(Image index,CompoundTag indexData,Image map,CompoundTag mapData,
            Runnable begins,StagedWitness observer)throws IOException{
        if(map.bytes()!=null||index.path().equals(map.path()))throw new IOException("map ID already exists");
        try(var id=Stage.saved(index,savedDataBytes(index,indexData));
            var entry=Stage.saved(map,savedDataBytes(map,mapData))){
            if(id==null||entry==null)throw new IOException("map allocation did not advance the saved index");
            var expected=id.image();entry.image();
            var stages=List.of(id,entry);
            verifySavedTargets(stages);
            notifyStaged(observer,stages);
            begins.run();
            verifySavedTargets(stages);
            id.publish(ignored->{});
            entry.publish(ignored->{});
            return expected;
        }
    }

    @FunctionalInterface interface InitialStockWitness {
        void beforeMove(int attempt,Staged stage,byte[] exact)throws IOException;
    }
    @FunctionalInterface interface InitialStockCheck { void verify()throws IOException; }

    /** CAL-3119: the actual currently selected immutable new-world spec and
     * initial metadata are the only prospective images. Retry one known
     * transient prepublication refusal under the original exclusive owner;
     * never continue with a missing/different physical generator. */
    static boolean publishStockInitialMetadata(Path root,Image prior,CompoundTag settings,LevelData level,long lastPlayed,
            InitialStockCheck lease,InitialStockWitness witness)throws IOException{
        var lockPath=root.resolve("session.lock");
        if(!Files.getFileStore(root).supportsFileAttributeView("unix"))return false;
        var lock=StockMapCheckpointCut.Identity.file(lockPath);
        if(lock==null)return false;
        if(!StockWorldInitializer.stockInitialData(settings)||level.initialized())
            throw new IOException("stock initial metadata has no exact selected generator");
        try{Stage.ensureParent(prior.path().getParent(),false);}
        catch(IOException failure){throw new IOException("Could not save data to world_gen_settings.dat",failure);}
        var parents=StockMapCheckpointCut.Parents.capture(root.getParent(),prior.path().getParent());
        if(parents==null)return false;
        var settingsBefore=InitialStockFile.capture(prior);
        if(settingsBefore==null)return false;
        InitialStockCheck verifyLease=()->{
            lease.verify();parents.verify();
            if(!lock.equals(StockMapCheckpointCut.Identity.file(lockPath)))throw new IOException("first stock metadata lock identity changed");
        };
        // Capture both byte images before writing either target; a retry
        // cannot re-read properties, select new entropy, or advance LastPlayed.
        var settingsBytes=AnvilCompression.GZIP.compress(savedDataBytes(prior,settings));
        var levelBytes=AnvilCompression.GZIP.compress(encode(new CompoundTag(Map.of("Data",level.write(lastPlayed)))));
        InitialStockCheck verifyBeforeSettings=()->{
            verifyLease.verify();settingsBefore.verify();
            if(!Objects.equals(StockWorldInitializer.interruptedSettings(root).digest(),prior.digest()))
                throw new IOException("first stock settings-only cut changed");
        };
        InitialStockCheck noLevel=()->{
            if(!Files.notExists(root.resolve("level.dat"),NOFOLLOW_LINKS)||!Files.notExists(root.resolve("level.dat_old"),NOFOLLOW_LINKS))
                throw new IOException("first stock level name changed before settings publication");
        };
        final InitialStockFile durable;
        try{
            verifyBeforeSettings.verify();
            durable=Arrays.equals(prior.bytes(),settingsBytes)?settingsBefore:
                    publishInitialStockFile(settingsBefore,settingsBytes,verifyLease,verifyBeforeSettings,noLevel,witness,false);
            // An unchanged settings image still has to reach disk, and all
            // existing ancestor names must be synced before the first level.
            durable.verifyWritable();
            if(durable==settingsBefore)try(var file=FileChannel.open(prior.path(),StandardOpenOption.WRITE,NOFOLLOW_LINKS)){
                file.force(true);
            }
            for(Path p=prior.path().getParent();p!=null;p=p.getParent()){
                verifyLease.verify();durable.verify();RescueFilesystem.syncDirectory(p);
                if(p.equals(root.getParent()))break;
            }
        }catch(IOException failure){throw new IOException("Could not save data to world_gen_settings.dat",failure);}
        var levelBefore=InitialStockFile.capture(Image.capture(root.resolve("level.dat")));
        if(levelBefore==null||levelBefore.image().bytes()!=null)throw new IOException("first stock level already exists");
        InitialStockCheck verifyBeforeLevel=()->{
            verifyLease.verify();durable.verify();levelBefore.verify();
            if(!Objects.equals(StockWorldInitializer.interruptedSettings(root).digest(),durable.image().digest()))
                throw new IOException("first stock metadata-only settings receipt changed");
        };
        // Never rotate a new primary, or rewrite settings on a level-only
        // failure. A visibly moved target with a lost fence is not retried.
        publishInitialStockFile(levelBefore,levelBytes,verifyLease,verifyBeforeLevel,()->{
            durable.verify();
            if(!Files.notExists(root.resolve("level.dat_old"),NOFOLLOW_LINKS))throw new IOException("first stock level backup appeared");
        },witness,true);
        return true;
    }

    private record InitialStockFile(Image image,StockMapCheckpointCut.Identity identity){
        static InitialStockFile capture(Image image)throws IOException{
            image.verify();
            if(image.bytes()==null)return new InitialStockFile(image,null);
            var id=StockMapCheckpointCut.Identity.file(image.path());
            if(id==null)return null;
            image.verify();return new InitialStockFile(image,id);
        }
        void verify()throws IOException{
            image.verify();
            if(identity!=null&&!identity.equals(StockMapCheckpointCut.Identity.file(image.path())))
                throw new IOException("first stock metadata physical source changed: "+image.path());
        }
        void verifyWritable()throws IOException{verify();image.verifyWritable();verify();}
    }

    private static InitialStockFile publishInitialStockFile(InitialStockFile source,byte[] exact,
            InitialStockCheck lease,InitialStockCheck cleanCut,InitialStockCheck earlier,
            InitialStockWitness witness,boolean level)throws IOException{
        for(int attempt=1;;attempt++){
            cleanCut.verify();source.verifyWritable();
            try(var stage=Stage.copyExisting(source.image().path(),exact)){
                var id=StockMapCheckpointCut.Identity.file(stage.temporary());
                if(id==null||!Arrays.equals(stage.image().bytes(),exact))
                    throw new IOException("first stock private stage identity changed");
                lease.verify();earlier.verify();source.verifyWritable();
                witness.beforeMove(attempt,new Staged(stage.target(),stage.temporary()),exact.clone());
                lease.verify();earlier.verify();source.verifyWritable();
                if(!id.equals(StockMapCheckpointCut.Identity.file(stage.temporary()))||!Arrays.equals(stage.image().bytes(),exact))
                    throw new IOException("first stock private stage changed before publication");
                if(level)stage.publishMetadata(ignored->{});else stage.publish(ignored->{});
                var accepted=new InitialStockFile(new Image(stage.target(),exact,SavedWorldWritePlan.digest(exact)),
                        new StockMapCheckpointCut.Identity(stage.target(),id.key()));
                lease.verify();earlier.verify();accepted.verify();
                return accepted;
            }catch(IOException refusal){
                if(attempt!=1||!RescueJournalFile.transientRefusal(refusal)||refusal.getSuppressed().length!=0)throw refusal;
                // No raw/hash-only adoption. This exact original inode or
                // absent name, unchanged settings, directory and lock must
                // remain after cleanup. No replay of a completed/uncertain move.
                try{cleanCut.verify();source.verify();}
                catch(IOException changed){refusal.addSuppressed(changed);throw refusal;}
                System.getLogger(WorldTimeFiles.class.getName()).log(System.Logger.Level.WARNING,
                        "Initial stock metadata write refused; retrying the same selected image: "+source.image().path().getFileName(),refusal);
            }
        }
    }

    private static byte[] savedDataBytes(Image source,CompoundTag data)throws IOException{
        String name="";
        CompoundTag root;
        if(source.bytes()!=null){
            var doc=document(source);name=doc.name();root=(CompoundTag)doc.tag();
        }else{
            var fields=new java.util.HashMap<String,Tag>();
            fields.put("data",data);fields.put("DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION));
            root=new CompoundTag(fields);
        }
        root=replace(replace(root,"DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION)),"data",data);
        return encode(name,root);
    }

    static byte[] encodeOwnedMap(Image source,CompoundTag data)throws IOException{
        return AnvilCompression.GZIP.compress(savedDataBytes(source,data));
    }

    /** D188 stock saved-data replacement, not the level.dat safe_replace/backup path. */
    private static Image writeSingleSavedData(Image source,CompoundTag data,Runnable begins,
            StagedWitness observer)throws IOException{
        return writeSingleSavedData(source,data,begins,observer,null);
    }
    private static Image writeSingleSavedData(Image source,CompoundTag data,Runnable begins,
            StagedWitness observer,StagedWitness beforeMove)throws IOException{
        byte[] encoded=AnvilCompression.GZIP.compress(savedDataBytes(source,data));
        source.verifyWritable();
        // Match replace_file: an identical compressed image is already the save.
        // No temp file, journal witness, rename or fsync for this unchanged data.
        if(Arrays.equals(source.bytes(),encoded))return source;
        try(var stage=beforeMove==null?Stage.copy(source.path(),encoded):Stage.copyExisting(source.path(),encoded)){
            var expected=stage.image();
            if(!Arrays.equals(encoded,expected.bytes()))throw new IOException("staged saved data changed before publication");
            source.verifyWritable();
            notifyStaged(observer,List.of(stage));
            begins.run();
            source.verifyWritable();
            if(beforeMove!=null)notifyStaged(beforeMove,List.of(stage));
            stage.publish(ignored->{});
            return expected;
        }
    }

    private static byte[] encode(CompoundTag root) throws IOException {
        return encode("",root);
    }

    private static byte[] encode(String name,CompoundTag root)throws IOException {
        var bytes = NbtCodec.writeNamed(new NbtCodec.Named(name, root));
        if (bytes.length > NbtCodec.DEFAULT_LIMITS.bytes()) throw new IOException("time save exceeds NBT byte budget");
        NbtCodec.readNamed(bytes,NbtCodec.DEFAULT_LIMITS);
        return bytes;
    }

    // All changed saved-data targets must be admitted before the first staged
    // level/backup replacement. The staged journal may already exist.
    private static void verifySavedTargets(List<Stage> stages)throws IOException{
        for(var stage:stages)stage.verifySavedSource();
    }

    private record Stage(Path temporary,Path target,Image savedSource,byte[] planned,Object heldKey) implements AutoCloseable {
        static Stage copy(Path target,byte[] bytes)throws IOException{return stage(target,bytes,false,null,null);}
        static Stage copyExisting(Path target,byte[] bytes)throws IOException{return stage(target,bytes,false,null,bytes,true);}
        static Stage gzip(Path target,byte[] bytes)throws IOException{return stage(target,bytes,true,null,null);}

        /** D188 SavedFiles, excluding level.dat and level.dat_old safe_replace. */
        static Stage saved(Image source,byte[] raw)throws IOException{return saved(source,raw,false);}
        static Stage saved(Image source,byte[] raw,boolean exact)throws IOException{
            return savedEncoded(source,AnvilCompression.GZIP.compress(raw),exact);
        }
        static Stage savedEncoded(Image source,byte[] bytes,boolean exact)throws IOException{
            source.verifyWritable();
            if(Arrays.equals(source.bytes(),bytes))return null;
            boolean owned=exact&&source.bytes()!=null&&Files.readAttributes(source.path(),BasicFileAttributes.class,NOFOLLOW_LINKS).fileKey()!=null;
            return stage(source.path(),bytes,false,source,bytes,owned);
        }

        Image image()throws IOException {
            var staged=Image.capture(temporary);
            if(staged.bytes()==null)throw new IOException("staged time save is missing");
            if(planned!=null&&!Arrays.equals(planned,staged.bytes()))throw new IOException("staged saved data changed before publication");
            return new Image(target,staged.bytes(),staged.digest());
        }

        void verifySavedSource()throws IOException{
            if(savedSource!=null)savedSource.verifyWritable();
        }

        private static void ensureParent(Path parent,boolean existing)throws IOException {
            // A newly created realm may not have a saved-data directory yet. Validate
            // every existing component without following links before creating children.
            Path absolute=parent.toAbsolutePath().normalize();
            Path current=absolute.getRoot();
            for(Path part:absolute) {
                current=current.resolve(part);
                try {
                    if(!Files.readAttributes(current,BasicFileAttributes.class,NOFOLLOW_LINKS).isDirectory())
                        throw new IOException("expected a real save directory: "+current);
                }catch(NoSuchFileException missing) {
                    if(existing)throw missing;
                    Files.createDirectory(current);
                    RescueFilesystem.syncDirectory(current.getParent());
                }
            }
        }

        private static Stage stage(Path target,byte[] bytes,boolean gzip,Image savedSource,byte[] planned)throws IOException {
            return stage(target,bytes,gzip,savedSource,planned,false);
        }
        private static Stage stage(Path target,byte[] bytes,boolean gzip,Image savedSource,byte[] planned,boolean existing)throws IOException {
            ensureParent(target.getParent(),existing);
            var tmp = Files.createTempFile(target.getParent(), ".calcite-time-", ".pending");
            Object key=null;
            try {
                if(existing){
                    key=Files.readAttributes(tmp,BasicFileAttributes.class,NOFOLLOW_LINKS).fileKey();
                    if(key==null)throw new IOException("map stage has no held physical identity");
                    try(var file=FileChannel.open(tmp,StandardOpenOption.WRITE,NOFOLLOW_LINKS)){
                        var a=Files.readAttributes(tmp,BasicFileAttributes.class,NOFOLLOW_LINKS);
                        if(!a.isRegularFile()||!key.equals(a.fileKey())||file.size()!=0)
                            throw new IOException("map stage changed before writing");
                        var data=ByteBuffer.wrap(bytes);
                        while(data.hasRemaining())if(file.write(data)<=0)throw new IOException("map stage write stalled");
                        file.force(true);
                    }
                    if(!key.equals(Files.readAttributes(tmp,BasicFileAttributes.class,NOFOLLOW_LINKS).fileKey()))
                        throw new IOException("map stage changed after forcing");
                }else{
                    if (gzip) try (var output = new GZIPOutputStream(Files.newOutputStream(tmp))) { output.write(bytes); }
                    else Files.write(tmp, bytes);
                    try (var file = FileChannel.open(tmp, StandardOpenOption.WRITE, NOFOLLOW_LINKS)) { file.force(true); }
                }
                return new Stage(tmp,target,savedSource,planned,key);
            } catch (IOException | RuntimeException failure) {
                try { removeStage(tmp,key,existing); } catch (IOException cleanup) { failure.addSuppressed(cleanup); }
                throw failure;
            }
        }

        void publish(Witness witness) throws IOException {
            publish(witness,false);
        }

        void publishMetadata(Witness witness)throws IOException{
            publish(witness,true);
        }

        private void publish(Witness witness,boolean metadata)throws IOException{
            verifySavedSource();
            if(heldKey!=null){
                var a=Files.readAttributes(temporary,BasicFileAttributes.class,NOFOLLOW_LINKS);
                if(!a.isRegularFile()||!heldKey.equals(a.fileKey()))throw new IOException("map stage moved before publication");
            }
            if(metadata){
                MetadataPublication.moveWithRetry(temporary,target);
                MetadataPublication.syncMoved(target);
            }else{
                Files.move(temporary,target,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
                RescueFilesystem.syncDirectory(target.getParent());
            }
            witness.published(target);
        }

        private static void removeStage(Path temporary,Object key,boolean owned)throws IOException{
            if(!owned){Files.deleteIfExists(temporary);return;}
            try{
                var a=Files.readAttributes(temporary,BasicFileAttributes.class,NOFOLLOW_LINKS);
                if(key==null||!a.isRegularFile()||!key.equals(a.fileKey()))
                    throw new IOException("map stage cleanup source changed");
                Files.delete(temporary);
            }catch(NoSuchFileException absent){/* definitive move or no current stage */}
        }
        @Override public void close() throws IOException { removeStage(temporary,heldKey,heldKey!=null); }
    }
}
