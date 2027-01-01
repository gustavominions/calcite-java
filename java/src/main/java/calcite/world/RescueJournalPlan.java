package calcite.world;

import calcite.data.JsonReader;
import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

import static calcite.wire.NbtCodec.*;

/** Detached stock format-2 replay plan for world files and Anvil terrain, entity and dimension POI records. */
final class RescueJournalPlan {
    private static final int VERSION = MinecraftProtocol.DATA_VERSION;
    static final String CLOCK_LEVEL="level.dat", CLOCK_BACKUP="level.dat_old", CLOCK_BANK="data/minecraft/world_clocks.dat";
    static final String TIMED_OVERSIZED_COMMAND="data/minecraft/command_storage.dat";
    static final String WEATHER_BANK="data/minecraft/weather.dat", RULES_BANK="data/minecraft/game_rules.dat";
    private static final Set<String> CLOCK_PAIR=Set.of(CLOCK_LEVEL,CLOCK_BANK),WEATHER_PAIR=Set.of(CLOCK_LEVEL,WEATHER_BANK),RULES_PAIR=Set.of(CLOCK_LEVEL,RULES_BANK);
    private static final Set<String> CLOCK_RULES=Set.of(CLOCK_LEVEL,CLOCK_BANK,RULES_BANK);
    /** Only actual existing ordinary clock/rule and independent typed
     * owners, never new file targets or mixed terrain/provider authority. */
    private static boolean exactCohortKey(String key){
        return CLOCK_RULES.contains(key)||PLAYER.matcher(key).matches()||key.equals(TIMED_OVERSIZED_COMMAND)
                ||timedScheduleKey(key)||timedRandomSequencesKey(key)||timedStopwatchesKey(key);
    }
    private static boolean pairedMetadata(Set<String> keys){return keys.equals(CLOCK_PAIR)||keys.equals(WEATHER_PAIR)||keys.equals(RULES_PAIR)
            ||keys.size()==2&&keys.contains(CLOCK_LEVEL)&&keys.stream().anyMatch(key->timedBorderDimension(key)!=null);}
    private static boolean pairedMetadataKey(String key){return CLOCK_PAIR.contains(key)||key.equals(WEATHER_BANK)||key.equals(RULES_BANK)||timedBorderDimension(key)!=null;}
    private static final Set<String> TIMED_VEGETATION_RULES=Set.of("minecraft:random_tick_speed","minecraft:spread_vines","minecraft:max_snow_accumulation_height");
    private static final Set<String> STOCK_CLOCK_NAMES=Set.of("minecraft:overworld","minecraft:the_end");
    private static final int FILE_RECORD = 1;
    private static final int MAX_PROGRESS_BYTES = 8 << 20;
    private static final Pattern LOG = Pattern.compile("(journal|entities-[a-z0-9_.:-]+)-([0-9]+)\\.bin");
    private static final Pattern COMPONENT = Pattern.compile("[a-z0-9_.-]+");
    private static final Pattern PLAYER = Pattern.compile("players/data/([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})\\.dat");
    private static final Pattern TIMED_COMMAND_STORAGE=Pattern.compile("data/([a-z0-9_.-]+)/command_storage\\.dat");
    private static final Pattern TIMED_TICKETS=Pattern.compile("(dimensions/minecraft/(?:overworld|the_nether|the_end))/data/minecraft/chunk_tickets\\.dat");
    private static final Pattern TIMED_BORDER=Pattern.compile("(dimensions/minecraft/(?:overworld|the_nether|the_end))/data/minecraft/world_border\\.dat");
    private static final Pattern TIMED_MAP=Pattern.compile("data/minecraft/maps/(0|[1-9][0-9]{0,9})\\.dat");
    private static final Set<String> MAP_BANNER_COLORS=Set.of("orange","magenta","light_blue","yellow","lime","pink","gray",
            "light_gray","cyan","purple","blue","brown","green","red","black"); // white is omitted by native pack
    private static final Set<String> MAP_DIMENSIONS=Set.of("minecraft:overworld","minecraft:the_nether","minecraft:the_end");
    private static final Pattern SCALAR_OBJECTIVE=Pattern.compile("[A-Za-z0-9_.-]{1,128}");
    private static final Pattern SCALAR_HOLDER=Pattern.compile("[A-Za-z0-9_#.-]{1,128}");
    private static final Set<String> SCOREBOARD_FIELDS=Set.of("Objectives","PlayerScores","DisplaySlots","Teams");
    private static final Set<String> OBJECTIVE_FIELDS=Set.of("Name","CriteriaName","DisplayName","RenderType","display_auto_update");
    private static final Set<String> SCORE_FIELDS=Set.of("Name","Objective","Score","Locked");
    private static final Set<String> DISPLAY_SLOTS=Set.of("list","sidebar","below_name");
    private static final Set<String> TEAM_COLORS=Set.of("black","dark_blue","dark_green","dark_aqua","dark_red",
            "dark_purple","gold","gray","dark_gray","blue","green","aqua","red","light_purple","yellow","white");
    private static final Set<String> TEAM_FIELDS=Set.of("Name","DisplayName","TeamColor","AllowFriendlyFire",
            "SeeFriendlyInvisibles","MemberNamePrefix","MemberNameSuffix","NameTagVisibility",
            "DeathMessageVisibility","CollisionRule","Players");
    private static final Pattern COLUMN = Pattern.compile("c\\.(-?[0-9]+)\\.(-?[0-9]+)\\.chunk");

    private RescueJournalPlan() {}

    record FileWrite(String key, byte[] payload) {
        FileWrite { payload = payload.clone(); }
        @Override public byte[] payload() { return payload.clone(); }
    }

    record RegionEdit(ChunkPos position, byte[] payload, boolean newestOversized) {
        RegionEdit { payload = payload.clone(); }
        @Override public byte[] payload() { return payload.clone(); }
        boolean delete() { return payload.length == 0; }
    }

    record RegionWrites(String folder, boolean entities, List<RegionEdit> edits) {
        RegionWrites { edits = List.copyOf(edits); }
    }

    record Plan(long tick, long batches, long tornBytes, List<FileWrite> files, List<RegionWrites> regions,
                String fingerprint,List<String> oversizedTerrain,String allPastMark,String timedPastMark,
                RescuePastMarks.Timed timedWitness,List<String> markedKeys,List<String> older,Map<String,String> timedFiles,String timedClockBackupDigest,Set<String> timedOversizedNewer,Set<String> timedOmittedKeys,Set<String> oversizedEntityKeys,Map<String,String> oversizedEntityOriginals,Set<String> omittedEntityKeys,Map<String,String> timedFilePriors,String timedPlayerBaseLevel,String timedPlayerLevelPrior,boolean timedBackupPlayers) {
        Plan { files = List.copyOf(files); regions = List.copyOf(regions); oversizedTerrain=List.copyOf(oversizedTerrain);
            markedKeys=List.copyOf(markedKeys); older=List.copyOf(older); timedFiles=Map.copyOf(timedFiles); timedOversizedNewer=Set.copyOf(timedOversizedNewer); timedOmittedKeys=Set.copyOf(timedOmittedKeys); oversizedEntityKeys=Set.copyOf(oversizedEntityKeys); oversizedEntityOriginals=Map.copyOf(oversizedEntityOriginals); omittedEntityKeys=Set.copyOf(omittedEntityKeys); timedFilePriors=Map.copyOf(timedFilePriors); }
        boolean markedPast(){return allPastMark!=null||timedPastMark!=null;}
        boolean mixedTimed(){return timedWitness!=null&&!files.isEmpty()&&!regions.isEmpty();}
        boolean timedOversized(){return timedWitness!=null&&!oversizedTerrain.isEmpty();}
        boolean timedOversizedOnly(){return timedOversized()&&files.isEmpty()&&regions.isEmpty();}
        boolean timedHasOmitted(){return timedOversized()&&!timedOmittedKeys.isEmpty();}
        boolean timedRetainedCommand(){return timedHasOmitted()&&files.size()==1&&files.getFirst().key().equals(TIMED_OVERSIZED_COMMAND);}
        boolean timedRetainedPlayers(){return timedHasOmitted()&&!files.isEmpty()
                &&files.stream().allMatch(row->PLAYER.matcher(row.key()).matches());}
        boolean timedRetainedObservation(){return timedRetainedCommand()||timedRetainedPlayers();}
        /** Same complete timed owner across its one canonical saver and
         * one ordinary entity-thread log. No provider or unrelated mark. */
        boolean timedNamedSpatialLevel(){return timedWitness!=null&&!oversizedTerrain.isEmpty()
                &&files.size()==1&&files.getFirst().key().equals(CLOCK_LEVEL)
                &&regions.stream().anyMatch(RegionWrites::entities)&&timedPlayerBaseLevel!=null;}
        boolean timedTerrainWitness(){return mixedTimed()||timedOversized();}
        boolean unmarkedOversizedEntity(){return !oversizedEntityKeys.isEmpty();}
        Set<String> oversizedEntityWitnessKeys(){
            var keys=new HashSet<String>(omittedEntityKeys);
            if(unmarkedOversizedEntity())for(var region:regions)for(var edit:region.edits())keys.add(terrainKey(region.folder(),edit.position()));
            return Set.copyOf(keys);
        }
        Plan withOversizedEntityOriginals(Map<String,String> originals){
            return new Plan(tick,batches,tornBytes,files,regions,fingerprint,oversizedTerrain,
                    allPastMark,timedPastMark,timedWitness,markedKeys,older,timedFiles,timedClockBackupDigest,timedOversizedNewer,timedOmittedKeys,oversizedEntityKeys,originals,omittedEntityKeys,timedFilePriors,timedPlayerBaseLevel,timedPlayerLevelPrior,timedBackupPlayers);
        }
        boolean timedExactFileCohort(){
            return timedWitness!=null&&timedClockBackupDigest!=null&&timedPlayerBaseLevel!=null&&regions.isEmpty()
                    &&oversizedTerrain.isEmpty()&&files.size()<=71
                    &&files.stream().filter(row->PLAYER.matcher(row.key()).matches()).count()<=64
                    &&files.stream().map(FileWrite::key).collect(java.util.stream.Collectors.toSet()).containsAll(CLOCK_RULES)
                    &&files.stream().allMatch(row->exactCohortKey(row.key())&&(row.key().equals(CLOCK_LEVEL)||timedFilePriors.containsKey(row.key())));
        }
        boolean timedBackupLevel(){return timedPlayerLevelPrior!=null;}
        boolean timedBackupPlayerEligible(){return timedWitness!=null&&!files.isEmpty()&&regions.isEmpty()&&oversizedTerrain.isEmpty()
                &&timedPlayerBaseLevel!=null&&files.size()<=(timedBackupLevel()?65:64)
                &&files.stream().anyMatch(row->PLAYER.matcher(row.key()).matches())
                &&files.stream().allMatch(row->timedBackupLevel()&&row.key().equals(CLOCK_LEVEL)
                        ||PLAYER.matcher(row.key()).matches()&&timedFilePriors.containsKey(row.key()));}
        Plan withTimedBackupPlayers(){
            return new Plan(tick,batches,tornBytes,files,regions,fingerprint,oversizedTerrain,
                    allPastMark,timedPastMark,timedWitness,markedKeys,older,timedFiles,timedClockBackupDigest,timedOversizedNewer,timedOmittedKeys,oversizedEntityKeys,oversizedEntityOriginals,omittedEntityKeys,timedFilePriors,timedPlayerBaseLevel,timedPlayerLevelPrior,true);
        }
        // Homogeneous historical sidecars retain their exact format. The
        // mixed cut binds every admitted original file AND every targeted
        // ordinary terrain slot's original encoded record.
        Set<String> timedWitnessKeys(){
            var keys=new HashSet<String>();
            for(var row:files)keys.add(row.key());
            if(timedClockBackupDigest!=null)keys.add(CLOCK_BACKUP);
            if(timedHasOmitted())keys.addAll(timedOmittedKeys);
            if(timedTerrainWitness())for(var region:regions)for(var edit:region.edits())
                keys.add(terrainKey(region.folder(),edit.position()));
            return Set.copyOf(keys);
        }
        Plan withTimed(RescuePastMarks.Timed witness){
            return new Plan(tick,batches,tornBytes,files,regions,fingerprint,oversizedTerrain,
                    allPastMark,timedPastMark,witness,markedKeys,older,timedFiles,timedClockBackupDigest,timedOversizedNewer,timedOmittedKeys,oversizedEntityKeys,oversizedEntityOriginals,omittedEntityKeys,timedFilePriors,timedPlayerBaseLevel,timedPlayerLevelPrior,timedBackupPlayers);
        }
        Plan withOlder(List<String> selection){
            return new Plan(tick,batches,tornBytes,files,regions,fingerprint,oversizedTerrain,
                    allPastMark,timedPastMark,timedWitness,markedKeys,selection,timedFiles,timedClockBackupDigest,timedOversizedNewer,timedOmittedKeys,oversizedEntityKeys,oversizedEntityOriginals,omittedEntityKeys,timedFilePriors,timedPlayerBaseLevel,timedPlayerLevelPrior,timedBackupPlayers);
        }
        Plan withTimedOversizedNewer(Set<String> newer){
            return new Plan(tick,batches,tornBytes,files,regions,fingerprint,oversizedTerrain,
                    allPastMark,timedPastMark,timedWitness,markedKeys,older,timedFiles,timedClockBackupDigest,newer,timedOmittedKeys,oversizedEntityKeys,oversizedEntityOriginals,omittedEntityKeys,timedFilePriors,timedPlayerBaseLevel,timedPlayerLevelPrior,timedBackupPlayers);
        }
        Plan withTimedFiles(Map<String,String> witnesses){
            return new Plan(tick,batches,tornBytes,files,regions,fingerprint,oversizedTerrain,
                    allPastMark,timedPastMark,timedWitness,markedKeys,older,witnesses,timedClockBackupDigest,timedOversizedNewer,timedOmittedKeys,oversizedEntityKeys,oversizedEntityOriginals,omittedEntityKeys,timedFilePriors,timedPlayerBaseLevel,timedPlayerLevelPrior,timedBackupPlayers);
        }
    }

    static String terrainKey(String folder,ChunkPos at){
        return folder+"/c."+at.x()+"."+at.z()+".chunk";
    }

    private record Log(String name, String prefix, long number, byte[] bytes) {
        boolean saver() { return prefix.equals("journal"); }
    }

    private enum Kind { LEVEL, PLAYER, SAVED, PROGRESS, TERRAIN, ENTITIES, POI }
    private record Target(Kind kind, UUID player, String folder, ChunkPos position) {}
    private record Seen(Target target, long tick, byte[] payload) {}

    static boolean ordinaryJournal(String name) {
        return LOG.matcher(name).matches() && !specialJournal(name);
    }

    private static boolean specialJournal(String name) {
        return name.startsWith("entities-poi-") || name.startsWith("entities-provider-")
                || name.startsWith("entities-sections-");
    }

    static boolean entityRecord(String key) {
        try { return target(key).kind() == Kind.ENTITIES; }
        catch (IOException invalid) { return false; }
    }

    /** Accepts canonical stock records only; no filesystem reads or replay. */
    static Plan plan(String level, byte[] currentLevel, Map<String, byte[]> journals) throws IOException {
        return plan(level,currentLevel,journals,false);
    }

    static Plan plan(String level,byte[] currentLevel,Map<String,byte[]> journals,boolean fingerprint)throws IOException {
        return plan(level,currentLevel,journals,fingerprint,Map.of());
    }

    static Plan plan(String level,byte[] currentLevel,Map<String,byte[]> journals,boolean fingerprint,
                     Map<String,String> nativePastMarks)throws IOException {
        var logs = new ArrayList<Log>();
        for (var entry : journals.entrySet()) {
            var name = entry.getKey();
            var id = LOG.matcher(name);
            if (!id.matches() || specialJournal(name))
                throw new IOException("not an ordinary format-2 journal: " + name);
            try { logs.add(new Log(name, id.group(1), Long.parseUnsignedLong(id.group(2)), entry.getValue())); }
            catch (NumberFormatException bad) { throw new IOException("bad journal number: " + name, bad); }
        }
        logs.sort((a,b) -> {
            int group = Boolean.compare(a.saver(),b.saver());
            if (group != 0) return group;
            int prefix = a.prefix.compareTo(b.prefix);
            return prefix == 0 ? Long.compareUnsigned(a.number,b.number) : prefix;
        });
        // Native CAL-3267 written_past uses one saver and the dimension's
        // ordinary entity thread with the SAME ID/base/mark. Keep wholly
        // independent marks and unrelated writer histories outside this cut.
        String namedEntityFolder=null;
        if(logs.size()==2&&!logs.getFirst().saver()&&logs.getLast().saver()){
            var first=logs.getFirst();var last=logs.getLast();
            var a=RescueJournalFrames.read(first.bytes);var b=RescueJournalFrames.read(last.bytes);
            if(a.problem()==null&&b.problem()==null&&a.torn()==0&&b.torn()==0
                    &&a.header()!=null&&b.header()!=null&&!a.batches().isEmpty()&&!b.batches().isEmpty()
                    &&a.header().id().equals(b.header().id())&&a.header().levelHash().matches("[0-9a-f]{64}")
                    &&a.header().levelHash().equals(b.header().levelHash())
                    &&a.header().levelTime().isEmpty()&&b.header().levelTime().isEmpty()){
                String mark=nativePastMarks.get(a.header().id());
                if(mark!=null&&!mark.endsWith("-all"))for(String dim:List.of("overworld","the_nether","the_end"))
                    if(first.prefix.equals("entities-minecraft_"+dim))namedEntityFolder="dimensions/minecraft/"+dim+"/entities";
            }
        }
        final String namedFolder=namedEntityFolder;
        boolean namedTimed=namedFolder!=null;
        var known = new HashSet<String>();
        var saverKnown = new HashSet<String>();
        var latest = new LinkedHashMap<String,Seen>();
        var oversized=new LinkedHashMap<String,Long>();
        var timedOversizedSeen=new HashSet<String>();
        var timedOversizedOnlySeen=new HashSet<String>();
        var entityOversizedSeen=new HashSet<String>();
        var entityOmittedSeen=new HashSet<String>();
        var timedFilePriors=new HashMap<String,String>();
        var timedFileAmbiguous=new HashSet<String>();
        String timedPlayerBaseLevel=null;
        boolean timedSoloLevel=false,ambiguousSoloLevel=false,timedClockRules=false,timedOtherPair=false;
        Log previous = null;
        String allPastMark=null,timedPastMark=null,timedClockBackupDigest=null;
        long tick = 0, batches = 0, torn = 0;
        for (var log : logs) {
            if (previous != null && previous.prefix.equals(log.prefix) && previous.number == log.number)
                throw new IOException("duplicate journal ordinal: " + log.name);
            previous = log;
            var read = RescueJournalFrames.read(log.bytes);
            if (read.problem() != null) throw new IOException(log.name + ": " + read.problem());
            torn += read.torn();
            var header = read.header();
            if (header == null) continue;
            if (!header.level().equals(level) || header.dataVersion() != VERSION)
                throw new IOException(log.name + ": different level or data version");
            String mark=nativePastMarks.get(header.id());
            if(mark!=null){
                // Bounded native marks: one complete ordinary saver, known ID.
                // Mixed histories and unsupported records cannot enter this slice.
                if((!namedTimed&&(logs.size()!=1||!log.saver()))||!header.id().matches("[0-9a-f]{1,64}")||
                        !mark.startsWith("rescue-past-"+header.id()+"-")||read.torn()!=0||read.batches().isEmpty())
                    throw unsupportedMark(log.name,mark);
                if(mark.equals("rescue-past-"+header.id()+"-all"))allPastMark=mark;
                else {timedPastMark=mark;timedPlayerBaseLevel=header.levelHash();}
            }
            if(header.named()&&log.saver()){
                // D2654/CAL-3121: a later time/size-named saver is not an
                // unnamed merge. As native recover_with does, forget the
                // earlier saver names, retaining the exact preceding pending
                // level write. Time/size itself is NOT content authorization.
                saverKnown.clear();
                var prior=latest.get("level.dat");
                if(prior!=null)saverKnown.add(digest(prior.payload()));
                if(!header.levelHash().isEmpty())saverKnown.add(header.levelHash());
            }else if(!header.levelHash().isEmpty())known.add(header.levelHash());
            for (var batch : read.batches()) {
                if(timedPastMark!=null&&batch.records().stream().anyMatch(row->pairedMetadataKey(row.key()))){
                    // Preserve the exact existing pair/solo families. The
                    // complete clock+rule owner is a distinct real three-key
                    // metadata batch, with level first and both bank rows.
                    var keys=batch.records().stream().map(RescueJournalFrames.Record::key)
                            .collect(java.util.stream.Collectors.toSet());
                    if(namedTimed&&log.saver()&&batch.records().stream().filter(row->row.key().equals(CLOCK_LEVEL)).count()==1
                            &&batch.records().stream().allMatch(row->row.tick()==batch.tick()
                                &&(row.key().equals(CLOCK_LEVEL)||row.key().startsWith(namedFolder.substring(0,namedFolder.length()-8)+"region/c."))))timedSoloLevel=true;
                    else if(batch.records().size()==1&&keys.equals(Set.of(CLOCK_LEVEL)))timedSoloLevel=true;
                    else if(batch.records().size()==3&&batch.records().getFirst().key().equals(CLOCK_LEVEL)
                            &&keys.equals(CLOCK_RULES)&&batch.records().stream().allMatch(row->row.tick()==batch.tick()))timedClockRules=true;
                    else if(batch.records().size()==2&&batch.records().getFirst().key().equals(CLOCK_LEVEL)
                            &&pairedMetadata(keys))timedOtherPair=true;
                    else throw unsupportedMark(log.name,mark);
                }
                batches++;
                if (Long.compareUnsigned(batch.tick(),tick) > 0) tick = batch.tick();
                for (var record : batch.records()) {
                    String key = record.key();
                    try {
                        if (record.kind() != FILE_RECORD) throw new IOException("non-file record past the header");
                        Target target = target(key);
                        byte[] payload = record.payload();
                        if(namedTimed&&(!log.saver()?(target.kind!=Kind.ENTITIES||!namedFolder.equals(target.folder)):
                                !(target.kind==Kind.LEVEL||target.kind==Kind.TERRAIN&&target.folder.equals(namedFolder.substring(0,namedFolder.length()-8)+"region"))))
                            throw new IOException("native timed named source contains a foreign record");
                        if(mark!=null){
                            // Timed stock families have distinct exact
                            // validators: inline terrain, UUID primaries and
                            // explicitly bound canonical saved-data owners.
                            // Other file classes, all-past metadata and external
                            // records stay unadmitted. A narrow timed newest
                            // oversized replacement needs an existing readable prior;
                            // a separate wholly omitted-only history is read-only.
                            boolean terrain=target.kind==Kind.TERRAIN&&payload.length<=255L*AnvilRegionFile.SECTOR_BYTES;
                            boolean player=timedPastMark!=null&&target.kind==Kind.PLAYER;
                            boolean saved=timedPastMark!=null&&target.kind==Kind.SAVED&&timedSavedKind(key)!=null;
                            boolean clockLevel=timedPastMark!=null&&target.kind==Kind.LEVEL&&key.equals(CLOCK_LEVEL);
                            boolean ordinaryEntity=namedTimed&&!log.saver()&&target.kind==Kind.ENTITIES&&payload.length<=255L*AnvilRegionFile.SECTOR_BYTES;
                            if(payload.length==0||(!terrain&&!player&&!saved&&!clockLevel&&!ordinaryEntity))throw unsupportedMark(log.name,mark);
                            if(ordinaryEntity)oversizedEntityIdentity(target.position,payload);
                        }
                        try { validate(target,payload,mark!=null&&timedPastMark!=null?timedSavedKind(key):null); }
                        catch(AnvilCompression.SizeLimit quota){
                            if(mark!=null){
                                if(timedPastMark==null||target.kind!=Kind.TERRAIN||!ordinaryTimedOversizedFolder(target.folder)
                                        ||latest.get(key)!=null&&Long.compareUnsigned(latest.get(key).tick,record.tick())>=0)
                                    throw unsupportedMark(log.name,mark);
                                timedOversizedSeen.add(key);
                                if(latest.get(key)==null)timedOversizedOnlySeen.add(key);
                            }
                            // CAL-3208: only the explicit gzip/deflate inflated stream limit of terrain.
                            // Framing/CRC, target, journal kind and compressed-size cap passed.
                            // Other validation, including independent NBT limits and pre-limit stream errors, is unchanged.
                            if(target.kind==Kind.ENTITIES&&mark==null){
                                // CAL-3208 entity fallback is a different
                                // source branch: no LastUpdate preference.
                                // Admit only a complete ordinary inline
                                // saver with a strictly earlier readable slot
                                // or no prior at all (native goes_back=false).
                                var prior=latest.get(key);
                                if(logs.size()!=1||!log.saver()||read.torn()!=0||!ordinaryOversizedEntityFolder(target.folder)
                                        ||payload.length>255L*AnvilRegionFile.SECTOR_BYTES
                                        ||prior!=null&&Long.compareUnsigned(prior.tick,record.tick())>=0)throw quota;
                                entityOversizedSeen.add(key);
                                if(prior==null)entityOmittedSeen.add(key);
                            }else if(target.kind!=Kind.TERRAIN)throw quota;
                            Seen prior=latest.get(key);
                            Long large=oversized.get(key);
                            if((prior==null||Long.compareUnsigned(prior.tick,record.tick())<=0)&&
                                    (large==null||Long.compareUnsigned(large,record.tick())<=0))
                                oversized.put(key,record.tick());
                            continue;
                        }
                        if (target.kind == Kind.LEVEL) saverKnown.add(digest(payload));
                        if (target.position == null && !log.saver())
                            throw new IOException("an entity thread's log holds a file");
                        Seen old = latest.get(key);
                        if(timedPastMark!=null&&(target.kind==Kind.PLAYER||target.kind==Kind.SAVED)&&old!=null){
                            if(Long.compareUnsigned(old.tick,record.tick())>=0)timedFileAmbiguous.add(key);
                            if(timedFileAmbiguous.contains(key))timedFilePriors.remove(key);
                            else timedFilePriors.put(key,digest(old.payload()));
                        }
                        if(timedPastMark!=null&&key.equals(CLOCK_LEVEL)){
                            if(old!=null&&Long.compareUnsigned(old.tick,record.tick())>=0)ambiguousSoloLevel=true;
                            if(batch.records().stream().anyMatch(row->row.key().equals(RULES_BANK))){
                                var identity=timedClockLevelIdentity(payload);
                                var metadata=(CompoundTag)((CompoundTag)identity.tag()).children().get("Data");
                                if(metadata.children().containsKey("enabled_features")||LevelData.parse(metadata).features()!=LevelData.VANILLA_FEATURES)
                                    throw new IOException("native timed rules require the ordinary vanilla feature set");
                            }
                            if(old!=null&&!timedClockLevelIdentity(old.payload()).equals(timedClockLevelIdentity(payload)))
                                throw new IOException("native timed clock-level cuts change immutable world metadata");
                            timedClockBackupDigest=old==null?header.levelHash():digest(old.payload());
                            if(!timedClockBackupDigest.matches("[0-9a-f]{64}"))
                                throw new IOException("native timed clock-level cut lacks exact prior level identity");
                        }
                        if(old!=null&&timedPastMark!=null&&key.equals(RULES_BANK)
                                &&!timedPreservedRuleFields(old.payload()).equals(timedPreservedRuleFields(payload)))
                            throw new IOException("native timed game rule checkpoints change unsupported or authority rules");
                        if(old!=null&&timedPastMark!=null&&timedBorderDimension(key)!=null
                                &&!timedPreservedBorderFields(old.payload()).equals(timedPreservedBorderFields(payload)))
                            throw new IOException("native timed border checkpoints change read-only damage/safe zone");
                        if(old!=null&&timedPastMark!=null&&timedTicketDimension(key)!=null
                                &&!timedForcedTicketRows(old.payload()).equals(timedForcedTicketRows(payload)))
                            throw new IOException("native timed portal checkpoints change read-only forced ticket anchors");
                        if (old != null && target.position != null &&
                                Long.compareUnsigned(old.tick,record.tick()) > 0) continue;
                        Long large=oversized.get(key);
                        if(large!=null&&Long.compareUnsigned(large,record.tick())<=0)oversized.remove(key);
                        latest.put(key,new Seen(target,record.tick(),payload));
                    } catch (IOException problem) {
                        throw new IOException(log.name + ": " + key + ": " + problem.getMessage(),problem);
                    }
                }
            }
        }
        if(!entityOversizedSeen.isEmpty()){
            var fallback=new HashSet<>(entityOversizedSeen);fallback.removeAll(entityOmittedSeen);
            var terrainFallback=new HashSet<>(oversized.keySet());terrainFallback.removeAll(entityOversizedSeen);
            boolean mixed=!terrainFallback.isEmpty();
            if(latest.size()+entityOmittedSeen.size()>64||!oversized.keySet().containsAll(entityOversizedSeen)
                    ||!latest.keySet().containsAll(fallback)||!latest.keySet().containsAll(terrainFallback)
                    ||!java.util.Collections.disjoint(latest.keySet(),entityOmittedSeen)
                    ||latest.values().stream().anyMatch(row->row.payload.length==0||row.payload.length>255L*AnvilRegionFile.SECTOR_BYTES
                            ||(!(row.target.kind==Kind.ENTITIES&&ordinaryOversizedEntityFolder(row.target.folder))
                            &&!(mixed&&row.target.kind==Kind.TERRAIN&&ordinaryTimedOversizedFolder(row.target.folder)))))
                throw new IOException("native oversized entity fallback requires one ordinary complete existing inline spatial saver");
            var entityIds=new HashSet<Tag>();
            var entityRegions=new HashSet<String>();
            for(var row:latest.values()){
                var at=row.target.position;
                entityRegions.add(row.target.folder+"/r."+at.regionX()+"."+at.regionZ()+".mca");
                if(row.target.kind==Kind.ENTITIES&&!entityIds.add(oversizedEntityIdentity(at,row.payload()).children().get("UUID")))
                    throw new IOException("native oversized entity fallback contains duplicate stock entity UUID");
            }
            for(String key:entityOmittedSeen){
                var at=target(key);
                entityRegions.add(at.folder+"/r."+at.position.regionX()+"."+at.position.regionZ()+".mca");
            }
            if(entityRegions.size()>16)throw new IOException("native oversized entity fallback exceeds bounded existing region scope");
        }
        if(namedTimed){
            var ids=new HashSet<Tag>();
            var physicalRegions=new HashSet<String>();
            for(var row:latest.values())if(row.target.position!=null){
                var at=row.target.position;physicalRegions.add(row.target.folder+"/"+at.regionFilename());
            }
            for(String key:timedOversizedOnlySeen){var slot=target(key);physicalRegions.add(slot.folder+"/"+slot.position.regionFilename());}
            long count=latest.values().stream().filter(row->row.target.kind==Kind.ENTITIES).count();
            if(!timedSoloLevel||timedOtherPair||timedClockRules||ambiguousSoloLevel
                    ||timedClockBackupDigest==null||!timedClockBackupDigest.equals(timedPlayerBaseLevel)
                    ||!latest.containsKey(CLOCK_LEVEL)||count==0||count>64||latest.size()+timedOversizedOnlySeen.size()>128||physicalRegions.size()>16
                    ||timedOversizedSeen.isEmpty()||timedOversizedOnlySeen.isEmpty()
                    ||!latest.keySet().containsAll(oversized.keySet().stream().filter(key->!timedOversizedOnlySeen.contains(key)).toList()))
                throw unsupportedMark(previous.name,timedPastMark);
            for(var row:latest.values())if(row.target.kind==Kind.ENTITIES&&
                    !ids.add(oversizedEntityIdentity(row.target.position,row.payload()).children().get("UUID")))
                throw new IOException("native timed named source duplicates stock item UUID");
            // The existing physical level is the exact saver header or its
            // same-world selected replacement. No backup inference.
            timedClockBackupDigest=null;
        }
        boolean omittedOnly=timedPastMark!=null&&!timedOversizedOnlySeen.isEmpty()&&latest.isEmpty()
                &&timedOversizedOnlySeen.equals(oversized.keySet());
        if(timedPastMark!=null&&!timedOversizedSeen.isEmpty()){
            var fallback=new HashSet<>(oversized.keySet());fallback.removeAll(timedOversizedOnlySeen);
            boolean omittedMixed=!timedOversizedOnlySeen.isEmpty()&&!fallback.isEmpty()
                    &&java.util.Collections.disjoint(timedOversizedOnlySeen,latest.keySet())
                    &&latest.keySet().containsAll(fallback)
                    &&(namedTimed||ordinaryTimedOversizedMix(latest));
            boolean previousMixed=timedOversizedOnlySeen.isEmpty()&&latest.keySet().containsAll(oversized.keySet())
                    &&(namedTimed||ordinaryTimedOversizedMix(latest));
            if(!timedOversizedSeen.equals(oversized.keySet())||!omittedOnly&&!omittedMixed&&!previousMixed)
                throw unsupportedMark(previous.name,timedPastMark);
        }
        String timedPlayerLevelPrior=null;
        if(namedTimed){
            // The complete distinct source family was checked above.
        }else if(timedClockRules){
            // Reuse only existing typed current primary owners with real
            // prior/latest records. Never reinterpret a loose pair,
            // metadata-only level, terrain or additional saver as this cut.
            if(timedSoloLevel||timedOtherPair||ambiguousSoloLevel||timedClockBackupDigest==null
                    ||timedPlayerBaseLevel==null||!timedPlayerBaseLevel.matches("[0-9a-f]{64}")||latest.size()>71
                    ||latest.keySet().stream().filter(key->PLAYER.matcher(key).matches()).count()>64||!latest.keySet().containsAll(CLOCK_RULES)||!oversized.isEmpty()
                    ||latest.keySet().stream().anyMatch(key->!exactCohortKey(key)
                        ||!key.equals(CLOCK_LEVEL)&&!timedFilePriors.containsKey(key)))
                throw unsupportedMark(previous.name,timedPastMark);
        }else if(timedSoloLevel){
            if(ambiguousSoloLevel||timedClockBackupDigest==null||latest.size()<2||latest.size()>65
                    ||!latest.containsKey(CLOCK_LEVEL)||latest.keySet().stream().anyMatch(key->!key.equals(CLOCK_LEVEL)
                            &&(!PLAYER.matcher(key).matches()||!timedFilePriors.containsKey(key)))
                    ||!oversized.isEmpty())
                throw unsupportedMark(previous.name,timedPastMark);
            timedPlayerLevelPrior=timedClockBackupDigest;
            timedClockBackupDigest=null;
        }else if(timedPastMark!=null&&latest.keySet().stream().anyMatch(RescueJournalPlan::pairedMetadataKey)
                &&(!pairedMetadata(latest.keySet())||timedClockBackupDigest==null))
            throw unsupportedMark(previous.name,timedPastMark);
        if((allPastMark!=null||timedPastMark!=null)&&latest.isEmpty()&&!omittedOnly)throw unsupportedMark(previous.name,allPastMark!=null?allPastMark:timedPastMark);
        if (batches != 0) {
            String current = currentLevel == null ? "" : digest(currentLevel);
            if (!known.contains(current) && !saverKnown.contains(current))
                throw new IOException("the current level.dat is not one the journal saw");
        }
        var files = new ArrayList<FileWrite>();
        var grouped = new LinkedHashMap<String,List<RegionEdit>>();
        for (var entry : latest.entrySet()) {
            var value = entry.getValue();
            var target = value.target;
            if (target.position == null) files.add(new FileWrite(entry.getKey(),value.payload));
            else if (target.kind == Kind.POI && value.payload.length == 0)
                throw new IOException("cannot delete Anvil POI record: " + entry.getKey());
            else if (target.kind == Kind.ENTITIES || value.payload.length != 0)
                grouped.computeIfAbsent(target.folder, ignored -> new ArrayList<>())
                        .add(new RegionEdit(target.position,value.payload,oversized.containsKey(entry.getKey())));
        }
        var regions = grouped.entrySet().stream().map(row -> new RegionWrites(row.getKey(),
                row.getKey().equals("entities") || row.getKey().endsWith("/entities"),row.getValue())).toList();
        return new Plan(tick,batches,torn,files,regions,fingerprint ? fingerprint(latest) : null,
                oversized.keySet().stream().sorted().toList(),allPastMark,timedPastMark,null,
                allPastMark==null&&timedPastMark==null?List.of():List.copyOf(latest.keySet()),
                allPastMark==null?List.of():List.copyOf(latest.keySet()),Map.of(),timedClockBackupDigest,Set.of(),Set.copyOf(timedOversizedOnlySeen),Set.copyOf(entityOversizedSeen),Map.of(),Set.copyOf(entityOmittedSeen),timedFilePriors,
                timedPlayerBaseLevel!=null&&timedPlayerBaseLevel.matches("[0-9a-f]{64}")?timedPlayerBaseLevel:null,timedPlayerLevelPrior,false);
    }

    private static boolean ordinaryTimedOversizedMix(Map<String,Seen> latest){
        // One separately proven saved family may join ordinary terrain.
        // The existing stock command file is never mixed with UUID
        // primaries, progress JSON, other namespaces or metadata.
        boolean commands=latest.containsKey(TIMED_OVERSIZED_COMMAND);
        for(var row:latest.entrySet()){
            var target=row.getValue().target;
            if(target.kind==Kind.TERRAIN&&ordinaryTimedOversizedFolder(target.folder))continue;
            if(commands?row.getKey().equals(TIMED_OVERSIZED_COMMAND):target.kind==Kind.PLAYER)continue;
            return false;
        }
        return true;
    }

    /** Exact existing ordinary slot of the read-only omitted-only
     * family. It is never inserted into the replacement region plan. */
    record ReadOnlyTerrain(String folder,ChunkPos position){}
    static ReadOnlyTerrain oversizedOnlySlot(String key)throws IOException{
        var target=target(key);
        if(target.kind!=Kind.TERRAIN||!ordinaryTimedOversizedFolder(target.folder))
            throw new IOException("unsupported native timed omitted-only terrain slot");
        return new ReadOnlyTerrain(target.folder,target.position);
    }

    /** Bind the original signed header and raw inline stream as one
     * witness. Since an omitted-only cut never rewrites its slot, even
     * same-class timestamp drift must refuse rather than reinterpret it. */
    static String omittedOnlyTerrainDigest(int timestamp,byte[] raw){
        return SavedWorldWritePlan.digest(ByteBuffer.allocate(4+raw.length).putInt(timestamp).put(raw).array());
    }

    /** The separate retained command or UUID-primary cuts never
     * publish a file. Bind original modification instant/raw payload,
     * while the native retained predicate itself uses strict milliseconds. */
    static String retainedObservationDigest(java.nio.file.attribute.FileTime modified,byte[] raw){
        var instant=modified.toInstant();
        return SavedWorldWritePlan.digest(ByteBuffer.allocate(12+raw.length).putLong(instant.getEpochSecond())
                .putInt(instant.getNano()).put(raw).array());
    }

    static ReadOnlyTerrain omittedEntitySlot(String key)throws IOException{
        var at=target(key);
        if(at.kind!=Kind.ENTITIES||!ordinaryOversizedEntityFolder(at.folder))
            throw new IOException("unsupported unmarked omitted entity slot");
        return new ReadOnlyTerrain(at.folder,at.position);
    }
    /** Separate observed entity family: raw signed header time is a
     * physical witness, not a native LastUpdate/time selection. */
    static String omittedEntityDigest(int timestamp,byte[] raw){
        return omittedOnlyTerrainDigest(timestamp,raw);
    }

    static boolean mixedOversizedTerrainKey(String key){
        int last=key.lastIndexOf('/');
        return last>0&&ordinaryTimedOversizedFolder(key.substring(0,last));
    }

    static String mixedOversizedTerrainDigest(int timestamp,byte[] raw){
        if(raw!=null)return omittedOnlyTerrainDigest(timestamp,raw);
        // A genuinely unallocated slot still has a physical raw time field;
        // absence must not be confused with a present zero-length payload.
        return SavedWorldWritePlan.digest(java.nio.ByteBuffer.allocate(9)
                .putInt(0x4d495353).putInt(timestamp).put((byte)0).array());
    }

    static boolean ordinaryOversizedEntityFolder(String folder){
        return "dimensions/minecraft/overworld/entities".equals(folder)
                ||"dimensions/minecraft/the_nether/entities".equals(folder)
                ||"dimensions/minecraft/the_end/entities".equals(folder);
    }

    /** Conservative physical stock entity fallback owner: one same
     * ordinary simple loose stone item, exact typed current sidecar.
     * No plugin/custom entity stacks, relocation, riders or new UUIDs. */
    static CompoundTag oversizedEntityIdentity(ChunkPos at,byte[] record)throws IOException{
        if(record==null||record.length==0||record.length>255L*AnvilRegionFile.SECTOR_BYTES)
            throw new IOException("native oversized entity requires an existing inline readable slot");
        validate(new Target(Kind.ENTITIES,null,null,at),record);
        var doc=NbtCodec.readNamed(AnvilCompression.fromId(Byte.toUnsignedInt(record[4]))
                .decompress(Arrays.copyOfRange(record,5,record.length)),DEFAULT_LIMITS);
        if(!(doc.tag() instanceof CompoundTag root)||!root.children().keySet().equals(Set.of("DataVersion","Position","Entities"))
                ||!(root.children().get("Entities") instanceof ListTag rows)||rows.elementType()!=10||rows.elements().size()!=1
                ||!(rows.elements().getFirst() instanceof CompoundTag item))
            throw new IOException("native oversized entity fallback requires a canonical single stock item sidecar");
        var fields=item.children();
        if(!fields.keySet().equals(Set.of("id","UUID","Pos","NoGravity","Item","Health","Age","PickupDelay"))
                ||!new StringTag("minecraft:item").equals(fields.get("id"))
                ||!(fields.get("UUID") instanceof IntArrayTag uuid)||uuid.value().length!=4
                ||Arrays.equals(uuid.value(),new int[4])
                ||!(fields.get("Pos") instanceof ListTag pos)||pos.elementType()!=6||pos.elements().size()!=3
                ||!(pos.elements().get(0) instanceof DoubleTag x)||!Double.isFinite(x.value())||(long)Math.floor(x.value()/16)!=at.x()
                ||!(pos.elements().get(1) instanceof DoubleTag y)||!Double.isFinite(y.value())||y.value()<-64||y.value()>320
                ||!(pos.elements().get(2) instanceof DoubleTag z)||!Double.isFinite(z.value())||(long)Math.floor(z.value()/16)!=at.z()
                ||!new ByteTag((byte)1).equals(fields.get("NoGravity"))
                ||!(fields.get("Item") instanceof CompoundTag stack)||!stack.children().keySet().equals(Set.of("id","count"))
                ||!new StringTag("minecraft:stone").equals(stack.children().get("id"))
                ||!(stack.children().get("count") instanceof IntTag count)||count.value()<1||count.value()>64
                ||!(fields.get("Health") instanceof ShortTag health)||health.value()<1||health.value()>5
                ||!(fields.get("Age") instanceof ShortTag age)||age.value()<0||age.value()>=6000
                ||!(fields.get("PickupDelay") instanceof ShortTag delay)||delay.value()<0)
            throw new IOException("native oversized entity fallback requires one ordinary stationary stock item");
        try{
            var decoded=EntityChunkData.readCurrent(at,root);
            if(decoded.placement()!=EntityChunkData.Placement.RIGHT||!decoded.diagnostics().isEmpty()||!decoded.entities().equals(List.of(item)))
                throw new IOException("native oversized entity fallback cannot read the stock entity body");
        }catch(IllegalArgumentException invalid){throw new IOException("native oversized entity fallback cannot read the stock entity body",invalid);}
        return new CompoundTag(Map.of("id",fields.get("id"),"UUID",uuid,"Pos",pos,"NoGravity",fields.get("NoGravity"),
                "Item",stack.children().get("id")));
    }

    private static boolean ordinaryTimedOversizedFolder(String folder){
        return "dimensions/minecraft/overworld/region".equals(folder)
                ||"dimensions/minecraft/the_nether/region".equals(folder)
                ||"dimensions/minecraft/the_end/region".equals(folder);
    }

    private static IOException unsupportedMark(String journal,String mark){
        return new IOException(journal+": native written-past mark "+mark+
                " requires supported recovery; journal and save retained");
    }

    static boolean timedCommandStorageKey(String key){
        var matched=TIMED_COMMAND_STORAGE.matcher(key);
        return matched.matches()&&!matched.group(1).equals(".")&&!matched.group(1).equals("..");
    }

    static boolean timedStopwatchesKey(String key){return key.equals("data/minecraft/stopwatches.dat");}
    static boolean timedScoreboardKey(String key){return key.equals("data/minecraft/scoreboard.dat");}
    static boolean timedMapKey(String key){
        var matched=TIMED_MAP.matcher(key);
        if(!matched.matches())return false;
        try{return Integer.parseInt(matched.group(1))>=0;}
        catch(NumberFormatException overflow){return false;}
    }
    static boolean timedScheduleKey(String key){return key.equals("data/minecraft/scheduled_events.dat");}
    static boolean timedRandomSequencesKey(String key){return key.equals("data/minecraft/random_sequences.dat");}
    static String timedTicketDimension(String key){
        var match=TIMED_TICKETS.matcher(key);
        return match.matches()?match.group(1):null;
    }
    static String timedBorderDimension(String key){
        var match=TIMED_BORDER.matcher(key);
        return match.matches()?match.group(1):null;
    }
    private enum TimedSavedKind {COMMAND_STORAGE,STOPWATCHES,SCOREBOARD,MAP,SCHEDULE,RANDOM_SEQUENCES,TICKETS,CLOCK_LEVEL,CLOCK_BANK,WEATHER_BANK,RULES_BANK,BORDER}
    private static TimedSavedKind timedSavedKind(String key){
        if(timedCommandStorageKey(key))return TimedSavedKind.COMMAND_STORAGE;
        if(timedStopwatchesKey(key))return TimedSavedKind.STOPWATCHES;
        if(timedScoreboardKey(key))return TimedSavedKind.SCOREBOARD;
        if(timedMapKey(key))return TimedSavedKind.MAP;
        if(timedScheduleKey(key))return TimedSavedKind.SCHEDULE;
        if(timedRandomSequencesKey(key))return TimedSavedKind.RANDOM_SEQUENCES;
        if(timedTicketDimension(key)!=null)return TimedSavedKind.TICKETS;
        if(key.equals(CLOCK_LEVEL))return TimedSavedKind.CLOCK_LEVEL;
        if(key.equals(CLOCK_BANK))return TimedSavedKind.CLOCK_BANK;
        if(key.equals(WEATHER_BANK))return TimedSavedKind.WEATHER_BANK;
        if(key.equals(RULES_BANK))return TimedSavedKind.RULES_BANK;
        if(timedBorderDimension(key)!=null)return TimedSavedKind.BORDER;
        return null;
    }

    static void validateTimedFile(String key,byte[] bytes)throws IOException{
        var target=target(key);
        var saved=target.kind==Kind.SAVED||target.kind==Kind.LEVEL?timedSavedKind(key):null;
        if((target.kind!=Kind.PLAYER&&saved==null)||bytes==null||bytes.length==0)
            throw new IOException("native timed written-past mark requires a readable current stock file: "+key);
        validate(target,bytes,saved);
    }

    static void validateRetainedTerrain(ChunkPos at,byte[] record)throws IOException{
        if(record==null||record.length==0)throw new IOException("native written-past terrain is missing at "+at);
        validate(new Target(Kind.TERRAIN,null,null,at),record);
    }

    private static Target target(String key) throws IOException {
        if (!key.isEmpty() && key.length() <= 1024) {
            var parts = key.split("/",-1);
            for (var part : parts) {
                if (!COMPONENT.matcher(part).matches() || part.equals(".") || part.equals(".."))
                    throw new IOException("invalid journal key");
            }
            if (key.equals("level.dat")) return new Target(Kind.LEVEL,null,null,null);
            var player = PLAYER.matcher(key);
            if (player.matches()) return new Target(Kind.PLAYER,UUID.fromString(player.group(1)),null,null);
            int n = parts.length;
            if (n == 3 && parts[0].equals("players") && (parts[1].equals("advancements") || parts[1].equals("stats"))
                    && parts[2].endsWith(".json")) return new Target(Kind.PROGRESS,null,null,null);
            if (parts[n - 1].endsWith(".dat")) {
                if (n >= 3 && parts[0].equals("data")) return new Target(Kind.SAVED,null,null,null);
                if (n >= 6 && parts[0].equals("dimensions")) {
                    for (int i = 3; i < n - 2; i++)
                        if (parts[i].equals("data")) return new Target(Kind.SAVED,null,null,null);
                }
            }
            if (parts.length == 2 || (parts.length >= 5 && parts[0].equals("dimensions"))) {
                String last = parts[parts.length - 1];
                var column = COLUMN.matcher(last);
                String dir = parts[parts.length - 2];
                Kind kind = switch (dir) {
                    case "region" -> Kind.TERRAIN;
                    case "entities" -> Kind.ENTITIES;
                    case "poi" -> parts[0].equals("dimensions") ? Kind.POI : null;
                    default -> null;
                };
                if (column.matches() && kind != null) {
                    try {
                        var pos = new ChunkPos(Integer.parseInt(column.group(1)),Integer.parseInt(column.group(2)));
                        // The stock writer emits one spelling for each destination.
                        if (last.equals("c." + pos.x() + "." + pos.z() + ".chunk"))
                            return new Target(kind,null,
                                    key.substring(0,key.length() - last.length() - 1),pos);
                    } catch (NumberFormatException bad) {
                        throw new IOException("chunk position out of range",bad);
                    }
                }
            }
        }
        throw new IOException("unsupported stock journal key");
    }

    static void validateCheckpointRecord(int kind,String key,byte[] bytes)throws IOException{
        if(kind!=FILE_RECORD)throw new IOException("non-file record at drained checkpoint");
        var target=target(key);
        if(target.kind==Kind.TERRAIN&&bytes.length==0)
            throw new IOException("ordinary drained checkpoint cannot attest deleted terrain");
        validate(target,bytes);
    }

    private static void validate(Target target,byte[] bytes)throws IOException{
        validate(target,bytes,null);
    }
    private static void validate(Target target, byte[] bytes,TimedSavedKind timedSaved) throws IOException {
        if (target.position != null && bytes.length == 0) return;
        if (target.kind == Kind.PROGRESS) {
            if (bytes.length > MAX_PROGRESS_BYTES) throw new IOException("player progress exceeds the offline limit");
            String text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
            Object value;
            try { value = JsonReader.parseTreeFirstRootMembers(text); }
            catch (IllegalArgumentException malformed) { throw new IOException("invalid progress JSON", malformed); }
            if (!(value instanceof Map<?,?> root)) throw new IOException("progress is not a JSON object");
            if (!new JsonReader.NumberToken(Integer.toString(VERSION)).equals(root.get("DataVersion")))
                throw new IOException("progress DataVersion does not match");
            return;
        }
        byte[] nbt;
        if (target.position == null) {
            nbt = AnvilCompression.GZIP.decompress(bytes);
        } else {
            // Journal records carry the compressed stream even when Anvil stores it in a .mcc.
            if (bytes.length > AnvilCompression.MAX_COMPRESSED_BYTES + 5L)
                throw new IOException("journal chunk exceeds the compressed size limit");
            if (bytes.length < 5 || ByteBuffer.wrap(bytes).getInt() != bytes.length - 4)
                throw new IOException("invalid journal chunk buffer length");
            // The journal stores the stream itself, never an external Anvil pointer.
            nbt = AnvilCompression.fromId(Byte.toUnsignedInt(bytes[4]))
                    .decompress(Arrays.copyOfRange(bytes,5,bytes.length));
        }
        if (!(NbtCodec.readNamed(nbt,DEFAULT_LIMITS).tag() instanceof CompoundTag root))
            throw new IOException("journal NBT is not a compound");
        var fields = root.children();
        switch (target.kind) {
            case LEVEL -> {
                if (!(fields.get("Data") instanceof CompoundTag data) || !data.children().containsKey("LevelName"))
                    throw new IOException("level is missing Data.LevelName");
                if(timedSaved==TimedSavedKind.CLOCK_LEVEL)validateTimedClockLevel(root);
                fields = data.children();
            }
            case PLAYER -> {
                var uuid = target.player;
                long high = uuid.getMostSignificantBits(), low = uuid.getLeastSignificantBits();
                if (!(fields.get("UUID") instanceof IntArrayTag id) || !Arrays.equals(id.value(),
                        new int[] {(int)(high >>> 32),(int)high,(int)(low >>> 32),(int)low}))
                    throw new IOException("player UUID does not match");
            }
            case SAVED -> {
                if (!fields.containsKey("data")) throw new IOException("saved record is missing data");
                if(timedSaved!=null){
                    // Only exact current stock saved-data envelopes; no
                    // arbitrary saved NBT, partial read or foreign schema.
                    if(!fields.keySet().equals(Set.of("DataVersion","data"))
                            ||!(fields.get("data") instanceof CompoundTag data))
                        throw new IOException("native timed stock saved data has an unsupported envelope");
                    if(timedSaved==TimedSavedKind.COMMAND_STORAGE){
                        if(!data.children().keySet().equals(Set.of("contents"))
                                ||!(data.children().get("contents") instanceof CompoundTag contents))
                            throw new IOException("native timed command storage has an unsupported saved envelope");
                        for(var row:contents.children().entrySet())
                            if(!row.getKey().matches("[a-z0-9/_.-]+")||!(row.getValue() instanceof CompoundTag))
                                throw new IOException("native timed command storage has an unsupported contents entry");
                    }else if(timedSaved==TimedSavedKind.STOPWATCHES){
                        // Native world.stopwatches.pack writes canonical IDs
                        // and elapsed i64 values. A partial or alias-numeric
                        // load is not an exact saved owner cut for recovery.
                        if(!data.children().keySet().equals(Set.of("stopwatches"))
                                ||!(data.children().get("stopwatches") instanceof CompoundTag watches))
                            throw new IOException("native timed stopwatches has an unsupported saved envelope");
                        for(var row:watches.children().entrySet()){
                            try{
                                if(!(row.getValue() instanceof LongTag)||!SavedIdentifierCodec.decode(row.getKey()).equals(row.getKey()))
                                    throw new IOException("native timed stopwatches has an unsupported saved entry");
                            }catch(IllegalArgumentException malformed){
                                throw new IOException("native timed stopwatches has an unsupported saved ID",malformed);
                            }
                        }
                    }else if(timedSaved==TimedSavedKind.SCOREBOARD)validateTimedPlainScoreboard(data);
                    else if(timedSaved==TimedSavedKind.MAP)validateTimedStockMap(data);
                    else if(timedSaved==TimedSavedKind.SCHEDULE)validateTimedStockSchedule(data);
                    else if(timedSaved==TimedSavedKind.RANDOM_SEQUENCES)validateTimedStockRandomSequences(data);
                    else if(timedSaved==TimedSavedKind.TICKETS)validateTimedStockTickets(data);
                    else if(timedSaved==TimedSavedKind.CLOCK_BANK)validateTimedStockClockBank(data);
                    else if(timedSaved==TimedSavedKind.WEATHER_BANK)validateTimedStockWeatherBank(data);
                    else if(timedSaved==TimedSavedKind.RULES_BANK)validateTimedStockRulesBank(data);
                    else validateTimedStockBorder(data);
                }
            }
            case TERRAIN -> {
                terrainTime(target.position,fields);
            }
            case POI -> {
                if (!(fields.get("Sections") instanceof CompoundTag))
                    throw new IOException("POI Sections is not a compound");
            }
            case ENTITIES -> {
                if (!(fields.get("Position") instanceof IntArrayTag at) ||
                        !Arrays.equals(at.value(),new int[] {target.position.x(),target.position.z()}))
                    throw new IOException("entity position does not match");
            }
        }
        if (!new IntTag(VERSION).equals(fields.get("DataVersion")))
            throw new IOException("record data version does not match");
    }

    // This level is an exact, retained clock-pair witness only:
    // no differing level publication, migration, difficulty or
    // other authority change is admitted by timed recovery.
    private static void validateTimedClockLevel(CompoundTag root)throws IOException{
        if(!root.children().keySet().equals(Set.of("Data"))||!(root.children().get("Data") instanceof CompoundTag data))
            throw new IOException("native timed clock level has unsupported envelope");
        var fields=data.children();
        if(!new IntTag(VERSION).equals(fields.get("DataVersion"))
                ||!new IntTag(LevelData.FORMAT).equals(fields.get("version"))
                ||!(fields.get("LevelName") instanceof StringTag)
                ||!(fields.get("Time") instanceof LongTag time)||time.value()<0
                ||!(fields.get("LastPlayed") instanceof LongTag played)||played.value()<0)
            throw new IOException("native timed clock level has unsupported current metadata");
        try{
            LevelData.requireCurrent(data);LevelData.parse(data);
            if(!LevelData.currentVersionTag(fields.get("Version")).equals(fields.get("Version"))
                    ||!LevelData.currentHistoryTag(fields.get("version_history")).equals(fields.get("version_history"))
                    ||!LevelData.currentDifficultyTag(fields.get("difficulty_settings"),null).equals(fields.get("difficulty_settings")))
                throw new IOException("native timed clock level requires canonical current metadata");
        }catch(IllegalArgumentException invalid){
            throw new IOException("native timed clock level metadata is invalid",invalid);
        }
    }
    static NbtCodec.Named timedClockLevelIdentity(byte[] bytes)throws IOException{
        var doc=NbtCodec.readNamed(AnvilCompression.GZIP.decompress(bytes),DEFAULT_LIMITS);
        if(!(doc.tag() instanceof CompoundTag root))throw new IOException("native timed clock level is not a compound");
        validateTimedClockLevel(root);
        var fields=new LinkedHashMap<>(((CompoundTag)root.children().get("Data")).children());
        fields.remove("Time");fields.remove("LastPlayed");
        return new NbtCodec.Named(doc.name(),new CompoundTag(Map.of("Data",new CompoundTag(fields))));
    }

    /** The complete native ordinary-feature GameRuleMap, as
     * emitted by the current stock owner. No missing/defaulted,
     * alias, extra, feature-only or numerically coerced entries. */
    private static void validateTimedStockRulesBank(CompoundTag data)throws IOException{
        var rules=new StockGameRules(data,false);
        if(rules.needsInitialSave()||rules.snapshot().values().size()!=58||!rules.snapshot().pack().equals(data))
            throw new IOException("native timed game rules are not a canonical ordinary stock pack");
    }
    /** Only the three already-owned vegetation rule changes are
     * represented by this physical checkpoint slice. All other
     * game/command/safety rules must remain exact in every journal
     * record and the current physical file; no command or permission
     * is evaluated by this validator. */
    static CompoundTag timedPreservedRuleFields(byte[] bytes)throws IOException{
        var root=(CompoundTag)NbtCodec.readNamed(AnvilCompression.GZIP.decompress(bytes),DEFAULT_LIMITS).tag();
        var fields=new LinkedHashMap<>(((CompoundTag)root.children().get("data")).children());
        for(String name:TIMED_VEGETATION_RULES) fields.remove(name);
        return new CompoundTag(fields);
    }

    /** Native Border.pack: exactly nine ordinary settings and no
     * embedded calcite world settings (clock/weather/authority).
     * Bounded finite values match the current live stock owner; no
     * migration, alias or numeric coercion is done during recovery. */
    private static void validateTimedStockBorder(CompoundTag data)throws IOException{
        var fields=data.children();
        if(!fields.keySet().equals(Set.of("center_x","center_z","damage_per_block","safe_zone",
                "warning_blocks","warning_time","size","lerp_time","lerp_target"))
                ||!(fields.get("center_x") instanceof DoubleTag x)||!Double.isFinite(x.value())||Math.abs(x.value())>PreparedWorldBorder.MAX_CENTER
                ||!(fields.get("center_z") instanceof DoubleTag z)||!Double.isFinite(z.value())||Math.abs(z.value())>PreparedWorldBorder.MAX_CENTER
                ||!(fields.get("damage_per_block") instanceof DoubleTag damage)||!Double.isFinite(damage.value())||damage.value()<0
                ||!(fields.get("safe_zone") instanceof DoubleTag safe)||!Double.isFinite(safe.value())||safe.value()<0
                ||!(fields.get("warning_blocks") instanceof IntTag blocks)||blocks.value()<0
                ||!(fields.get("warning_time") instanceof IntTag warning)||warning.value()<0
                ||!(fields.get("size") instanceof DoubleTag size)||!Double.isFinite(size.value())||size.value()<1||size.value()>PreparedWorldBorder.MAX_SIZE
                ||!(fields.get("lerp_time") instanceof LongTag time)||time.value()<0
                ||!(fields.get("lerp_target") instanceof DoubleTag target)||!Double.isFinite(target.value())||target.value()<1||target.value()>PreparedWorldBorder.MAX_SIZE
                ||(time.value()==0)!=(size.value()==target.value())
                ||!PreparedWorldBorder.pack(new PreparedWorldBorder.Settings(x.value(),z.value(),damage.value(),safe.value(),
                        blocks.value(),warning.value(),size.value(),time.value(),target.value())).equals(data))
            throw new IOException("native timed border is not a canonical ordinary stock pack");
    }
    static CompoundTag timedPreservedBorderFields(byte[] bytes)throws IOException{
        var root=(CompoundTag)NbtCodec.readNamed(AnvilCompression.GZIP.decompress(bytes),DEFAULT_LIMITS).tag();
        var fields=((CompoundTag)root.children().get("data")).children();
        return new CompoundTag(Map.of("damage_per_block",fields.get("damage_per_block"),"safe_zone",fields.get("safe_zone")));
    }

    /** Native WeatherData.pack of the existing global weather bank.
     * All counters are signed i32 in the source codec; boolean
     * values are written as exact byte 0/1. The saved scope is
     * the five fields only, never per-realm overrides, a command,
     * an advance tick or a new RNG draw. */
    private static void validateTimedStockWeatherBank(CompoundTag data)throws IOException{
        var fields=data.children();
        if(!fields.keySet().equals(Set.of("clear_weather_time","rain_time","thunder_time","raining","thundering"))
                ||!(fields.get("clear_weather_time") instanceof IntTag)
                ||!(fields.get("rain_time") instanceof IntTag)
                ||!(fields.get("thunder_time") instanceof IntTag)
                ||!(fields.get("raining") instanceof ByteTag rain)||(rain.value()!=0&&rain.value()!=1)
                ||!(fields.get("thundering") instanceof ByteTag thunder)||(thunder.value()!=0&&thunder.value()!=1)
                ||!SavedWorldWeather.pack(SavedWorldWeather.load(data)).equals(data))
            throw new IOException("native timed weather bank is not a canonical stock pack");
    }

    /** Native Clocks.pack for the current two ordinary stock clocks. */
    private static void validateTimedStockClockBank(CompoundTag data)throws IOException{
        if(!data.children().keySet().equals(STOCK_CLOCK_NAMES))
            throw new IOException("native timed clock bank has unsupported clock names");
        for(var raw:data.children().values()){
            if(!(raw instanceof CompoundTag state))throw new IOException("native timed clock state is not a compound");
            var row=state.children();
            if(!Set.of("total_ticks","partial_tick","rate","paused").containsAll(row.keySet())
                    ||!(row.get("total_ticks") instanceof LongTag)
                    ||row.get("partial_tick")!=null&&(!(row.get("partial_tick") instanceof FloatTag p)
                            ||!Float.isFinite(p.value())||p.value()<=0f||p.value()>=1f)
                    ||row.get("rate")!=null&&(!(row.get("rate") instanceof FloatTag rate)
                            ||!Float.isFinite(rate.value())||rate.value()<=0f||rate.value()==1f)
                    ||row.get("paused")!=null&&!new ByteTag((byte)1).equals(row.get("paused")))
                throw new IOException("native timed clock bank has unsupported state");
        }
        try{
            if(!SavedWorldClocks.load(Optional.of(data)).pack().equals(data))
                throw new IOException("native timed clock bank is not a canonical stock pack");
        }catch(IllegalArgumentException invalid){
            throw new IOException("native timed clock bank cannot be read exactly",invalid);
        }
    }

    /** Native TicketStorage.pack, restricted to the stock bounded
     * portal-timer owner and ordinary forced rows that it can
     * retain but never add/remove. A separate comparison at the
     * physical current-file cut fences all forced anchor changes. */
    private static void validateTimedStockTickets(CompoundTag data)throws IOException{
        var fields=data.children();
        if(fields.isEmpty())return; // native omits default empty tickets
        if(!fields.keySet().equals(Set.of("tickets"))||!(fields.get("tickets") instanceof ListTag rows)
                ||rows.elementType()!=10||rows.elements().isEmpty()||rows.elements().size()>512)
            throw new IOException("native timed tickets have unsupported saved envelope");
        var portals=new HashSet<ChunkPos>();var forced=new HashSet<ChunkPos>();var anchors=new HashSet<ChunkPos>();
        final int edge=29_999_984>>4;
        for(var raw:rows.elements()){
            if(!(raw instanceof CompoundTag row))throw new IOException("native timed tickets have invalid row");
            var ticket=row.children();
            if(!Set.of("type","level","chunk_pos","ticks_left").containsAll(ticket.keySet())
                    ||!(ticket.get("type") instanceof StringTag type)
                    ||!(ticket.get("level") instanceof IntTag level)
                    ||!(ticket.get("chunk_pos") instanceof IntArrayTag coordinates))
                throw new IOException("native timed tickets have unsupported row");
            int[] pos=coordinates.value();
            if(pos.length!=2||Math.abs((long)pos[0])>=edge||Math.abs((long)pos[1])>=edge)
                throw new IOException("native timed tickets have unsupported position");
            var at=new ChunkPos(pos[0],pos[1]);
            if(anchors.add(at)&&anchors.size()>256)throw new IOException("native timed tickets exceed stock anchor bound");
            var ticks=ticket.get("ticks_left");
            switch(type.value()){
                case "minecraft:forced" -> {
                    if(level.value()!=31||ticks!=null||!forced.add(at))
                        throw new IOException("native timed tickets have unsupported forced row");
                }
                case "minecraft:portal" -> {
                    if(level.value()!=30||!portals.add(at)||ticks!=null&&
                            (!(ticks instanceof LongTag time)||time.value()<=0||time.value()>300))
                        throw new IOException("native timed tickets have unsupported portal row");
                }
                default -> throw new IOException("native timed tickets have unsupported type");
            }
        }
    }
    /** Called only for already validated exact timed stock ticket
     * bodies. The portal writer must not introduce, remove or
     * modify forced anchors; also preserve their original order. */
    static List<Tag> timedForcedTicketRows(byte[] bytes)throws IOException{
        var root=(CompoundTag)NbtCodec.readNamed(AnvilCompression.GZIP.decompress(bytes),DEFAULT_LIMITS).tag();
        var data=(CompoundTag)root.children().get("data");
        if(!(data.children().get("tickets") instanceof ListTag rows))return List.of();
        return rows.elements().stream().filter(raw->new StringTag("minecraft:forced").equals(
                ((CompoundTag)raw).children().get("type"))).toList();
    }

    /** Native RandomSequences.pack writes its exact current state,
     * never approximated numeric/partial rows. Validate two nonzero-
     * pair words as data only: no generator construction, reseeding,
     * new sequence, draw or loan in timed recovery. */
    private static void validateTimedStockRandomSequences(CompoundTag data)throws IOException{
        var fields=data.children();
        if(!Set.of("salt","include_world_seed","include_sequence_id","sequences").containsAll(fields.keySet())
                ||!(fields.get("salt") instanceof IntTag)||!(fields.get("sequences") instanceof CompoundTag sequences)
                ||fields.get("include_world_seed")!=null&&!new ByteTag((byte)0).equals(fields.get("include_world_seed"))
                ||fields.get("include_sequence_id")!=null&&!new ByteTag((byte)0).equals(fields.get("include_sequence_id")))
            throw new IOException("native timed random sequences have unsupported saved envelope");
        for(var row:sequences.children().entrySet()){
            try{
                if(!SavedIdentifierCodec.decode(row.getKey()).equals(row.getKey()))
                    throw new IOException("native timed random sequences have noncanonical ID");
            }catch(IllegalArgumentException invalid){
                throw new IOException("native timed random sequences have invalid ID",invalid);
            }
            if(!(row.getValue() instanceof CompoundTag sequence)||!sequence.children().keySet().equals(Set.of("source"))
                    ||!(sequence.children().get("source") instanceof LongArrayTag source))
                throw new IOException("native timed random sequences have unsupported source");
            long[] words=source.value();
            // XoroshiroRandom.of would repair all-zero to GOLDEN/SILVER;
            // a current exact saver cannot have emitted that pair.
            if(words.length!=2||(words[0]|words[1])==0)
                throw new IOException("native timed random sequences have noncanonical state");
        }
    }

    /** Native TimerQueue.packed and the existing stock /schedule
     * owner's ordinary function/function-tag names. This validates
     * only saved references, never resolves, dispatches or executes
     * a callback, and never admits foreign callback types. */
    private static void validateTimedStockSchedule(CompoundTag data)throws IOException{
        if(!data.children().keySet().equals(Set.of("events"))
                ||!(data.children().get("events") instanceof ListTag rows)
                ||(rows.elements().isEmpty()?rows.elementType()!=0:rows.elementType()!=10))
            throw new IOException("native timed schedule has unsupported saved envelope");
        for(var raw:rows.elements()){
            if(!(raw instanceof CompoundTag event))throw new IOException("native timed schedule has invalid event");
            var row=event.children();
            if(!row.keySet().equals(Set.of("trigger_time","id","callback"))
                    ||!(row.get("trigger_time") instanceof LongTag)
                    ||!(row.get("id") instanceof StringTag name)
                    ||!(row.get("callback") instanceof CompoundTag callback))
                throw new IOException("native timed schedule has unsupported event");
            var call=callback.children();
            if(!call.keySet().equals(Set.of("type","id"))
                    ||!(call.get("type") instanceof StringTag kind)
                    ||!(call.get("id") instanceof StringTag id))
                throw new IOException("native timed schedule has unsupported callback");
            try{
                if(id.value().endsWith(":")||!SavedIdentifierCodec.parse(id.value()).equals(id.value()))
                    throw new IOException("native timed schedule has noncanonical callback ID");
            }catch(IllegalArgumentException invalid){
                throw new IOException("native timed schedule has invalid callback ID",invalid);
            }
            String expected=switch(kind.value()){
                case "minecraft:function" -> id.value();
                case "minecraft:function_tag" -> "#"+id.value();
                default -> throw new IOException("native timed schedule has unsupported callback type");
            };
            if(!name.value().equals(expected))
                throw new IOException("native timed schedule has unsupported event name");
        }
        try{
            // Native load re-enqueues in saved insertion order and
            // deduplicates a name/time. Require the exact current pack:
            // no dropped aliases/duplicates, sorted trigger times and
            // preserved same-time insertion order, no dirty rewrite.
            if(!SavedScheduledFunctions.loadStrict(Optional.of(data)).packed().equals(data))
                throw new IOException("native timed schedule is not a canonical timer queue");
        }catch(IllegalArgumentException invalid){
            throw new IOException("native timed schedule cannot be read exactly",invalid);
        }
    }

    /** Native MapData pack on a current ordinary physical map. This is
     * saved-data validation only, never a map ID allocation, live marker
     * receipt or drawing admission. The map index, custom dimensions,
     * guest marks and arbitrary saved frame/banner shapes remain out. */
    private static void validateTimedStockMap(CompoundTag data)throws IOException{
        calcite.runtime.StockMapScaling.MapData map;
        try{map=calcite.runtime.StockMapScaling.MapData.read(data);}
        catch(IllegalArgumentException invalid){throw new IOException("native timed map has unsupported saved data",invalid);}
        var fields=data.children();
        if(map==null||!MAP_DIMENSIONS.contains(map.dimension())||!map.packedData().equals(data)
                ||!(fields.get("colors") instanceof ByteArrayTag raster)||raster.value().length!=128*128
                ||map.contents().marks()!=null)
            throw new IOException("native timed map has unsupported or noncanonical saved data");
        var saved=map.contents().frames();
        var banners=map.contents().banners();
        if(banners!=null){
            // Native MapData.pack enumerates the position index in
            // its stored order, with canonical int[3], omitted white
            // and an optional component. Preserve that exact raw list
            // and admit only the bounded literal owner. A saved marker
            // is not evidence that its physical block still exists.
            if(!map.locked()||saved!=null||!(banners instanceof ListTag rows)||rows.elementType()!=10
                    ||rows.elements().isEmpty()||rows.elements().size()>12)
                throw new IOException("native timed map has unsupported saved banner index");
            var positions=new HashSet<IntArrayTag>();
            for(var raw:rows.elements()){
                if(!(raw instanceof CompoundTag banner))
                    throw new IOException("native timed map has invalid saved banner");
                var row=banner.children();
                if(!Set.of("pos","color","name").containsAll(row.keySet())
                        ||!(row.get("pos") instanceof IntArrayTag p)||p.value().length!=3||!positions.add(p)
                        ||row.get("color")!=null&&(!(row.get("color") instanceof StringTag color)||!MAP_BANNER_COLORS.contains(color.value()))
                        ||row.get("name")!=null&&(!(row.get("name") instanceof StringTag name)||name.value().length()>16384))
                    throw new IOException("native timed map has unsupported or duplicate saved banner");
            }
            return;
        }
        if(saved==null)return;
        // Existing locked Overworld tracking frame source only. Keep the
        // saved index as data and require its exact documented canonical
        // row shape, not a new physical entity or guest authority.
        if(!map.locked()||!map.tracking()||!map.dimension().equals("minecraft:overworld")
                ||!(saved instanceof ListTag frames)||frames.elementType()!=10
                ||frames.elements().isEmpty()||frames.elements().size()>7)
            throw new IOException("native timed map has unsupported saved frame index");
        var positions=new HashSet<IntArrayTag>();
        for(var raw:frames.elements()){
            if(!(raw instanceof CompoundTag frame))throw new IOException("native timed map has invalid saved frame");
            var row=frame.children();
            if(!row.keySet().equals(Set.of("pos","rotation","entity_id"))
                    ||!(row.get("pos") instanceof IntArrayTag position)||position.value().length!=3||!positions.add(position)
                    ||!(row.get("rotation") instanceof IntTag rotation)||rotation.value()<-90||rotation.value()>270||rotation.value()%90!=0
                    ||!(row.get("entity_id") instanceof IntTag entity)||entity.value()<0)
                throw new IOException("native timed map has unsupported or duplicate saved frame");
        }
    }

    private static List<Tag> scoreboardRows(Map<String,Tag> fields,String key)throws IOException{
        var tag=fields.get(key);
        if(tag==null)return List.of(); // Native pack omits empty lists.
        if(!(tag instanceof ListTag rows)||(rows.elementType()!=10&&
                !(rows.elementType()==0&&rows.elements().isEmpty())))
            throw new IOException("native timed scoreboard has invalid "+key);
        return rows.elements();
    }
    private record ScoreIdentity(String holder,String objective){}
    private static boolean ordinaryDisplaySlot(String slot){
        return DISPLAY_SLOTS.contains(slot)||slot.startsWith("sidebar.team.")
                &&TEAM_COLORS.contains(slot.substring("sidebar.team.".length()));
    }
    private static boolean plainOptionalText(Map<String,Tag> fields,String key){
        return !fields.containsKey(key)||fields.get(key) instanceof StringTag text&&text.value().length()<=32767;
    }
    /** Native team_tag's plain current shape and the existing stock
     * mutable team's default gameplay policy. Do not admit partial color,
     * ambiguous membership, rich text or gameplay policy we cannot own. */
    private static void validateTimedPlainTeams(List<Tag> rows)throws IOException{
        var teams=new HashSet<String>();var members=new HashSet<String>();
        for(var entry:rows){
            if(!(entry instanceof CompoundTag team))throw new IOException("native timed scoreboard has invalid team");
            var fields=team.children();var color=fields.get("TeamColor");
            if(!TEAM_FIELDS.containsAll(fields.keySet())
                    ||!(fields.get("Name") instanceof StringTag name)||!SCALAR_OBJECTIVE.matcher(name.value()).matches()
                    ||!teams.add(name.value())
                    ||!(fields.get("DisplayName") instanceof StringTag title)||title.value().length()>32767
                    ||!plainOptionalText(fields,"MemberNamePrefix")||!plainOptionalText(fields,"MemberNameSuffix")
                    ||color!=null&&(!(color instanceof StringTag value)||!TEAM_COLORS.contains(value.value())))
                throw new IOException("native timed scoreboard has unsupported or duplicate plain team");
            for(String flag:List.of("AllowFriendlyFire","SeeFriendlyInvisibles"))
                if(fields.containsKey(flag)&&!new ByteTag((byte)1).equals(fields.get(flag)))
                    throw new IOException("native timed scoreboard has unsupported team policy");
            for(String policy:List.of("NameTagVisibility","DeathMessageVisibility","CollisionRule"))
                if(fields.containsKey(policy)&&!new StringTag("always").equals(fields.get(policy)))
                    throw new IOException("native timed scoreboard has unsupported team policy");
            var listed=fields.get("Players");
            if(listed==null)continue;
            if(!(listed instanceof ListTag players)||(players.elementType()!=8&&
                    !(players.elementType()==0&&players.elements().isEmpty())))
                throw new IOException("native timed scoreboard has unsupported team members");
            for(var player:players.elements())
                if(!(player instanceof StringTag member)||!SCALAR_HOLDER.matcher(member.value()).matches()||!members.add(member.value()))
                    throw new IOException("native timed scoreboard has unsupported or duplicate team member");
        }
    }
    /** Bounded scalar scoreboard and plain teams, independent of command
     * execution. The native pack omits default/empty fields while the
     * current stock Java owner can explicitly retain dummy and empty lists.
     * Rich components/formats, non-default team policies, custom criteria
     * and partial records are not guessed into a saved owner cut. */
    private static void validateTimedPlainScoreboard(CompoundTag data)throws IOException{
        var fields=data.children();
        if(!SCOREBOARD_FIELDS.containsAll(fields.keySet()))
            throw new IOException("native timed scoreboard has unsupported fields");
        validateTimedPlainTeams(scoreboardRows(fields,"Teams"));
        var objectives=new HashSet<String>();
        for(var tag:scoreboardRows(fields,"Objectives")){
            if(!(tag instanceof CompoundTag row))throw new IOException("native timed scoreboard has invalid objective");
            var value=row.children();var criteria=value.get("CriteriaName");var render=value.get("RenderType");
            if(!OBJECTIVE_FIELDS.containsAll(value.keySet())
                    ||!(value.get("Name") instanceof StringTag name)||!SCALAR_OBJECTIVE.matcher(name.value()).matches()
                    ||!objectives.add(name.value())
                    ||!(value.get("DisplayName") instanceof StringTag display)||display.value().length()>32767
                    ||criteria!=null&&!new StringTag("dummy").equals(criteria)
                    ||render!=null&&!new StringTag("integer").equals(render)&&!new StringTag("hearts").equals(render)
                    ||value.containsKey("display_auto_update")&&!new ByteTag((byte)1).equals(value.get("display_auto_update")))
                throw new IOException("native timed scoreboard has unsupported or duplicate objective");
        }
        var scores=new HashSet<ScoreIdentity>();
        for(var tag:scoreboardRows(fields,"PlayerScores")){
            if(!(tag instanceof CompoundTag row))throw new IOException("native timed scoreboard has invalid score");
            var value=row.children();
            if(!SCORE_FIELDS.containsAll(value.keySet())
                    ||!(value.get("Name") instanceof StringTag holder)||!SCALAR_HOLDER.matcher(holder.value()).matches()
                    ||!(value.get("Objective") instanceof StringTag objective)||!objectives.contains(objective.value())
                    ||!scores.add(new ScoreIdentity(holder.value(),objective.value()))
                    ||value.containsKey("Score")&&(!(value.get("Score") instanceof IntTag points)||points.value()==0)
                    ||value.containsKey("Locked")&&!new ByteTag((byte)1).equals(value.get("Locked")))
                throw new IOException("native timed scoreboard has unsupported or duplicate scalar score");
        }
        var displays=fields.get("DisplaySlots");
        if(displays!=null){
            if(!(displays instanceof CompoundTag slots))throw new IOException("native timed scoreboard has invalid display slots");
            for(var row:slots.children().entrySet())
                if(!ordinaryDisplaySlot(row.getKey())
                        ||!(row.getValue() instanceof StringTag name)||!objectives.contains(name.value()))
                    throw new IOException("native timed scoreboard has unsupported display slot");
        }
    }

    /** Native rescue.record_problem's terrain fields, also checked before
     * an actual stock owner can append their recoverable after-image. */
    static long terrainTime(ChunkPos at,Map<String,Tag> fields)throws IOException {
        if(!new IntTag(at.x()).equals(fields.get("xPos"))||!new IntTag(at.z()).equals(fields.get("zPos"))
                ||!(fields.get("LastUpdate") instanceof LongTag time))
            throw new IOException("terrain position or LastUpdate does not match");
        if(!new IntTag(VERSION).equals(fields.get("DataVersion")))
            throw new IOException("record data version does not match");
        return time.value();
    }

    // Native plan_digest: insertion order across file/region records, before grouping.
    private static String fingerprint(Map<String,Seen> latest) {
        try {
            var all=MessageDigest.getInstance("SHA-256");
            var payload=MessageDigest.getInstance("SHA-256");
            var length=ByteBuffer.allocate(4).order(java.nio.ByteOrder.LITTLE_ENDIAN);
            for(var entry:latest.entrySet()) {
                byte[] key=entry.getKey().getBytes(StandardCharsets.UTF_8), bytes=entry.getValue().payload();
                length.putInt(0,key.length);all.update(length.array());all.update(key);
                length.putInt(0,bytes.length);all.update(length.array());all.update(payload.digest(bytes));
            }
            return HexFormat.of().formatHex(all.digest());
        } catch(NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }

    private static String digest(byte[] data) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data)); }
        catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }
}
