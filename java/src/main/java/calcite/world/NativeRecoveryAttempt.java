package calcite.world;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** CAL-2980: resume a native format-2 changing attempt through stock Anvil only. */
final class NativeRecoveryAttempt {
    private static final int BUDGET=768<<20, MARKER_LIMIT=1<<20;
    private static final DateTimeFormatter STAMP=DateTimeFormatter.ofPattern("uuuu-MM-dd_HH-mm-ss").withZone(ZoneOffset.UTC);
    private record Journal(long size,String sha) {}
    private record Marker(String id,String plan,Set<String> stores,Map<String,Journal> journals,Set<String> older,String digest) {}
    private static final String TIMED_PAST="timed-past.bin", OVERSIZED_ENTITY="oversized-entities.bin";

    private NativeRecoveryAttempt() {}

    static void resume(Path world,Path rescue,String level,FileLock lease)throws IOException {
        clearCutMarkers(rescue);
        Path attempt=null;
        try(var names=Files.newDirectoryStream(rescue)) {
            for(var path:names)if(path.getFileName().toString().matches("recovering-[0-9a-fA-F]{32}")) {
                if(attempt!=null)throw new IOException("two recoveries were begun");
                requireDirectory(path);
                attempt=path;
            }
        }
        if(attempt==null)return;
        String name=attempt.getFileName().toString();
        var marker=marker(attempt,level);
        var rootLogs=OfflineWorldRecovery.journals(rescue,BUDGET,name);
        int left=BUDGET;
        for(var bytes:rootLogs.values())left-=bytes.length;
        var inside=OfflineWorldRecovery.journals(attempt,left);
        var journals=new LinkedHashMap<>(rootLogs);
        for(var entry:inside.entrySet())if(journals.putIfAbsent(entry.getKey(),entry.getValue())!=null)
            throw new IOException("attempt journal exists in both folders: "+entry.getKey());
        finish(world,rescue,level,lease,attempt,marker,rootLogs,journals);
    }

    static boolean begin(Path world,Path rescue,String level,FileLock lease,Map<String,byte[]> journals)throws IOException {
        Path attempt=mark(world,rescue,level,lease,journals);
        if(attempt==null)return false;
        finish(world,rescue,level,lease,attempt,marker(attempt,level),journals,journals);
        return true;
    }

    private static String markedEntityFolder(String name){
        for(String dimension:java.util.List.of("overworld","the_nether","the_end"))
            if(name.matches("entities-minecraft_"+dimension+"-[0-9]+\\.bin"))
                return "dimensions/minecraft/"+dimension+"/entities";
        return null;
    }

    private static boolean markedJournalName(String name){
        return name.matches("journal-[0-9]+\\.bin")||markedEntityFolder(name)!=null;
    }

    /** Native CAL-3267 separately named ordinary entity-thread records
     * travel with the changing attempt before it is archived. This
     * narrower marked owner binds each complete named source to its
     * own ordinary dimension, not arbitrary provider/terrain records. */
    private static void requireNamedEntityJournals(Map<String,byte[]> journals)throws IOException{
        for(var entry:journals.entrySet()){
            String name=entry.getKey();
            if(!markedJournalName(name))throw new IOException("attempt has unsupported journal: "+name);
            String folder=markedEntityFolder(name);
            if(folder==null)continue;
            var parsed=RescueJournalFrames.read(entry.getValue());
            if(parsed.problem()!=null||parsed.torn()!=0||parsed.header()==null||parsed.batches().isEmpty())
                throw new IOException("attempt has incomplete ordinary entity journal: "+name);
            for(var batch:parsed.batches())for(var record:batch.records())
                if(record.kind()!=1||!record.key().startsWith(folder+"/c.")||!RescueJournalPlan.entityRecord(record.key()))
                    throw new IOException("attempt entity journal has a foreign store record: "+name);
        }
    }

    /** First change may follow only after publication of this marker. A no-op makes none. */
    static Path mark(Path world,Path rescue,String level,FileLock lease,Map<String,byte[]> journals)throws IOException {
        requireNamedEntityJournals(journals);
        var plan=StockRescueReplay.attemptPlan(world,lease,level,journals);
        if(journals.keySet().stream().anyMatch(name->markedEntityFolder(name)!=null)
                &&(plan==null||plan.oversizedTerrain().isEmpty()))
            throw new IOException("this world owner cannot retire a separate rescue writer without an oversized marked recovery");
        if(plan==null)return null;
        String id=java.util.UUID.randomUUID().toString().replace("-","");
        String hex=HexFormat.of().formatHex(level.getBytes(StandardCharsets.UTF_8));
        var text=new StringBuilder("calcite-rescue-attempt\nformat=2\nlevel=").append(hex)
                .append("\nworld=").append(hex).append("\nid=").append(id)
                .append("\nplan-sha256=").append(plan.fingerprint()).append("\nphase=changing\n");
        for(var region:plan.regions())text.append("store=anvil ").append(region.folder()).append('\n');
        for(var entry:journals.entrySet())text.append("journal=").append(entry.getValue().length).append(' ')
                .append(SavedWorldWritePlan.digest(entry.getValue())).append(' ').append(entry.getKey()).append('\n');
        for(String key:plan.older())text.append("older=").append(key).append('\n');
        byte[] marker=text.toString().getBytes(StandardCharsets.UTF_8);
        if(marker.length>MARKER_LIMIT)throw new IOException("attempt marker exceeds bound");
        var timed=plan.timedWitness();
        if(timed!=null&&!timed.equals(RescuePastMarks.requireTimed(world,timed.name())))
            throw new IOException("native timed written-past mark changed during initial selection");
        byte[] timedBytes=timed==null?null:timedWitness(SavedWorldWritePlan.digest(marker),timed,plan.timedFiles(),plan.timedOversized(),plan.timedOmittedKeys(),plan.timedRetainedCommand(),plan.timedRetainedPlayers(),plan.timedOversizedNewer(),plan.timedBackupPlayers(),plan.timedExactFileCohort());
        if(timedBytes!=null&&timedBytes.length>MARKER_LIMIT)throw new IOException("timed written-past witness exceeds bound");
        byte[] entityBytes=plan.unmarkedOversizedEntity()?entityWitness(SavedWorldWritePlan.digest(marker),plan.oversizedEntityOriginals(),plan.omittedEntityKeys()):null;
        if(entityBytes!=null&&entityBytes.length>MARKER_LIMIT)throw new IOException("oversized entity witness exceeds bound");
        Path attempt=rescue.resolve("recovering-"+id),part=rescue.resolve("recovering-"+id+".part");
        Files.createDirectory(part);
        Files.write(part.resolve("attempt.bin"),marker,StandardOpenOption.CREATE_NEW);
        try(var output=FileChannel.open(part.resolve("attempt.bin"),StandardOpenOption.WRITE,NOFOLLOW_LINKS)){
            output.force(true);
        }
        // Keep attempt.bin's native format. The sidecar binds this Java owner's
        // initial timed-marker observation to its exact persisted older lines,
        // also when no record is older. Publish both files in the same directory move.
        if(timed!=null){
            Path witness=part.resolve(TIMED_PAST);
            Files.write(witness,timedBytes,StandardOpenOption.CREATE_NEW);
            try(var output=FileChannel.open(witness,StandardOpenOption.WRITE,NOFOLLOW_LINKS)){output.force(true);}
        }
        if(entityBytes!=null){
            Path witness=part.resolve(OVERSIZED_ENTITY);
            Files.write(witness,entityBytes,StandardOpenOption.CREATE_NEW);
            try(var out=FileChannel.open(witness,StandardOpenOption.WRITE,NOFOLLOW_LINKS)){out.force(true);}
        }
        RescueFilesystem.syncDirectory(part);
        Files.move(part,attempt,StandardCopyOption.ATOMIC_MOVE);
        RescueFilesystem.syncDirectory(rescue);
        return attempt;
    }

    private enum TimedFamily {
        PLAYER("players","player"), COMMAND("command-storage","command"),
        STOPWATCH("stopwatches","stopwatch"), SCOREBOARD("scoreboard","scoreboard"),
        MAP("maps","map"), SCHEDULE("scheduled-events","schedule"), RANDOM_SEQUENCES("random-sequences","sequence"), TICKETS("chunk-tickets","ticket"), CLOCK_METADATA("clock-metadata","clock"), WEATHER("weather","weather"), RULES("game-rules","rule"), BORDER("world-borders","border"), TERRAIN("terrain","terrain");
        final String family,rowKind;
        TimedFamily(String family,String rowKind){this.family=family;this.rowKind=rowKind;}
        static TimedFamily of(String key){
            if(key.startsWith("players/data/"))return PLAYER;
            if(RescueJournalPlan.timedCommandStorageKey(key))return COMMAND;
            if(RescueJournalPlan.timedStopwatchesKey(key))return STOPWATCH;
            if(RescueJournalPlan.timedScoreboardKey(key))return SCOREBOARD;
            if(RescueJournalPlan.timedMapKey(key))return MAP;
            if(RescueJournalPlan.timedScheduleKey(key))return SCHEDULE;
            if(RescueJournalPlan.timedRandomSequencesKey(key))return RANDOM_SEQUENCES;
            if(RescueJournalPlan.timedTicketDimension(key)!=null)return TICKETS;
            if(key.equals(RescueJournalPlan.CLOCK_LEVEL)||key.equals(RescueJournalPlan.CLOCK_BACKUP)
                    ||key.equals(RescueJournalPlan.CLOCK_BANK))return CLOCK_METADATA;
            if(key.equals(RescueJournalPlan.WEATHER_BANK))return WEATHER;
            if(key.equals(RescueJournalPlan.RULES_BANK))return RULES;
            return RescueJournalPlan.timedBorderDimension(key)!=null?BORDER:TERRAIN;
        }
    }
    private static Map<String,String> timedFamily(Map<String,String> witnesses,TimedFamily family){
        var rows=new java.util.TreeMap<String,String>();
        for(var row:witnesses.entrySet())if(TimedFamily.of(row.getKey())==family)rows.put(row.getKey(),row.getValue());
        return rows;
    }

    private static byte[] timedWitness(String markerDigest,RescuePastMarks.Timed mark,Map<String,String> witnesses,
                                       boolean oversized,Set<String> readOnlyKeys,boolean retainedCommand,boolean retainedPlayers,Set<String> newer,boolean backupPlayers,boolean exactCohort){
        var text=new StringBuilder("calcite-rescue-timed-past\nformat=1\nmark=").append(mark.name())
                .append("\nsecond=").append(mark.second()).append("\nmodified-ms=").append(mark.modifiedMillis())
                .append("\nattempt-sha256=").append(markerDigest).append('\n');
        if(exactCohort){
            appendTimedFamily(text,new java.util.TreeMap<>(witnesses),"complete-files","complete-file");
            return text.toString().getBytes(StandardCharsets.UTF_8);
        }
        // Preserve each earlier admitted sidecar byte-for-byte when its
        // newer families are absent. Each stock file family has a sorted
        // checksum, and mixed terrain has its exact initial slot digest.
        boolean mixedBackup=backupPlayers&&witnesses.containsKey(RescueJournalPlan.CLOCK_LEVEL);
        for(var family:TimedFamily.values()){
            var rows=timedFamily(witnesses,family);
            if(mixedBackup&&family==TimedFamily.PLAYER)rows.put(RescueJournalPlan.CLOCK_LEVEL,witnesses.get(RescueJournalPlan.CLOCK_LEVEL));
            if(mixedBackup&&family==TimedFamily.CLOCK_METADATA)rows.remove(RescueJournalPlan.CLOCK_LEVEL);
            if(family==TimedFamily.TERRAIN&&!readOnlyKeys.isEmpty()){
                var readOnly=new java.util.TreeMap<String,String>();
                for(String key:readOnlyKeys)if(rows.containsKey(key))readOnly.put(key,rows.remove(key));
                appendTimedFamily(text,rows,family.family,family.rowKind);
                appendTimedFamily(text,readOnly,"readonly-terrain","readonly");
            }else if(family==TimedFamily.COMMAND&&retainedCommand)
                appendTimedFamily(text,rows,"readonly-command-storage","readonly-command");
            else if(family==TimedFamily.PLAYER&&retainedPlayers)
                appendTimedFamily(text,rows,"readonly-players","readonly-player");
            else if(family==TimedFamily.PLAYER&&backupPlayers)
                appendTimedFamily(text,rows,mixedBackup?"backup-level-players":"backup-players",mixedBackup?"backup-level-player":"backup-player");
            else appendTimedFamily(text,rows,family.family,family.rowKind);
        }
        if(oversized){
            // Native's untouched newest-oversized choice is distinct
            // from retaining a newer readable LastUpdate. Keep the
            // initial distinction, including the empty subset.
            var rows=new StringBuilder();
            for(String key:new java.util.TreeSet<>(newer))rows.append("newer=").append(key).append('\n');
            text.append("oversized-newer-sha256=").append(SavedWorldWritePlan.digest(rows.toString().getBytes(StandardCharsets.UTF_8)))
                    .append('\n').append(rows);
        }
        return text.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static void appendTimedFamily(StringBuilder text,Map<String,String> witnesses,String family,String rowKind){
        if(witnesses.isEmpty())return;
        var rows=new StringBuilder();
        for(var row:witnesses.entrySet())rows.append(rowKind).append('=').append(row.getValue())
                .append(' ').append(row.getKey()).append('\n');
        text.append(family).append("-sha256=").append(SavedWorldWritePlan.digest(rows.toString().getBytes(StandardCharsets.UTF_8)))
                .append('\n').append(rows);
    }

    private record TimedRows(Map<String,String> rows,String remaining){}
    private static TimedRows verifyTimedFamily(String rest,Set<String> keys,String family,String rowKind)throws IOException{
        if(keys.isEmpty())return new TimedRows(Map.of(),rest);
        int end=rest.indexOf('\n');
        String prefix=family+"-sha256=";
        if(end<0||!rest.substring(0,end).matches(prefix+"[0-9a-f]{64}"))
            throw new IOException("missing native timed written-past "+family+" witness checksum");
        String checksum=rest.substring(prefix.length(),end);
        String data=rest.substring(end+1);
        var rows=new LinkedHashMap<String,String>();
        String rowPrefix=rowKind+"=";
        int consumed=0;
        while(data.startsWith(rowPrefix,consumed)){
            end=data.indexOf('\n',consumed);
            if(end<0)throw new IOException("invalid native timed written-past "+family+" witness");
            String[] fields=data.substring(consumed+rowPrefix.length(),end).split(" ",-1);
            String digestPattern=family.equals("mixed-terrain-slots")?"(?:damaged:)?[0-9a-f]{64}":
                    (family.equals("backup-level-players")||family.equals("complete-files"))?"(?:primary:-?[0-9]{1,19}:[0-9]{1,9}:)?[0-9a-f]{64}":"[0-9a-f]{64}";
            if(fields.length!=2||!fields[0].matches(digestPattern)||!keys.contains(fields[1])||
                    rows.putIfAbsent(fields[1],fields[0])!=null)
                throw new IOException("invalid native timed written-past "+family+" witness");
            consumed=end+1;
        }
        if(!rows.keySet().equals(keys)||!checksum.equals(SavedWorldWritePlan.digest(
                data.substring(0,consumed).getBytes(StandardCharsets.UTF_8))))
            throw new IOException("native timed written-past "+family+" witness checksum or set differs");
        return new TimedRows(Map.copyOf(rows),data.substring(consumed));
    }

    private record TimedWitnessData(Map<String,String> digests,Set<String> newer,boolean backupPlayers){}
    private static TimedWitnessData verifyTimedWitness(byte[] raw,String markerDigest,RescuePastMarks.Timed mark,
                                                         RescueJournalPlan.Plan plan)throws IOException{
        var witnessKeys=plan.timedWitnessKeys();
        String prefix=new String(timedWitness(markerDigest,mark,Map.of(),false,Set.of(),false,false,Set.of(),false,false),StandardCharsets.UTF_8);
        String text=StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(raw)).toString();
        if(!text.startsWith(prefix)||!text.endsWith("\n"))
            throw new IOException("native timed written-past mark differs from attempt's persisted selection");
        var witnesses=new LinkedHashMap<String,String>();
        String remaining=text.substring(prefix.length());
        if(plan.timedExactFileCohort()){
            var complete=verifyTimedFamily(remaining,witnessKeys,"complete-files","complete-file");
            if(!complete.remaining().isEmpty()||!Arrays.equals(raw,timedWitness(markerDigest,mark,complete.rows(),false,Set.of(),false,false,Set.of(),false,true)))
                throw new IOException("native timed complete-file witness set differs");
            return new TimedWitnessData(complete.rows(),Set.of(),false);
        }
        boolean mixedBackup=remaining.startsWith("backup-level-players-sha256=");
        boolean backupPlayers=mixedBackup||remaining.startsWith("backup-players-sha256=");
        if(backupPlayers&&(!plan.timedBackupPlayerEligible()||mixedBackup!=plan.timedBackupLevel()))
            throw new IOException("native timed level/UUID backup witness on unsupported source");
        for(var family:TimedFamily.values()){
            var keys=new HashSet<String>();
            for(String key:witnessKeys)if(TimedFamily.of(key)==family)keys.add(key);
            if(mixedBackup&&family==TimedFamily.PLAYER)keys.add(RescueJournalPlan.CLOCK_LEVEL);
            if(mixedBackup&&family==TimedFamily.CLOCK_METADATA)keys.remove(RescueJournalPlan.CLOCK_LEVEL);
            if(family==TimedFamily.TERRAIN&&!plan.timedOmittedKeys().isEmpty()){
                var omitted=new HashSet<>(keys);omitted.retainAll(plan.timedOmittedKeys());keys.removeAll(omitted);
                var replaced=verifyTimedFamily(remaining,keys,family.family,family.rowKind);
                witnesses.putAll(replaced.rows());
                var observed=verifyTimedFamily(replaced.remaining(),omitted,"readonly-terrain","readonly");
                witnesses.putAll(observed.rows());remaining=observed.remaining();
            }else{
                boolean retainedCommand=family==TimedFamily.COMMAND&&plan.timedRetainedCommand();
                boolean retainedPlayers=family==TimedFamily.PLAYER&&plan.timedRetainedPlayers();
                var parsed=verifyTimedFamily(remaining,keys,retainedCommand?"readonly-command-storage":retainedPlayers?"readonly-players":backupPlayers&&family==TimedFamily.PLAYER?mixedBackup?"backup-level-players":"backup-players":family.family,
                        retainedCommand?"readonly-command":retainedPlayers?"readonly-player":backupPlayers&&family==TimedFamily.PLAYER?mixedBackup?"backup-level-player":"backup-player":family.rowKind);
                witnesses.putAll(parsed.rows());remaining=parsed.remaining();
            }
        }
        var newer=new HashSet<String>();
        if(plan.timedOversized()){
            int end=remaining.indexOf('\n');
            if(end<0||!remaining.substring(0,end).matches("oversized-newer-sha256=[0-9a-f]{64}"))
                throw new IOException("missing native timed oversized witness checksum");
            var rows=remaining.substring(end+1);
            // Canonical reserialization below validates checksum, exact
            // sorted order, full consumption and absence of extra rows.
            for(String row:rows.split("\n")){
                if(row.isEmpty())continue;
                if(!row.startsWith("newer=")||!plan.oversizedTerrain().contains(row.substring(6))
                        ||!newer.add(row.substring(6)))
                    throw new IOException("native timed oversized newer witness differs");
            }
            remaining="";
        }
        if(!remaining.isEmpty()||!witnesses.keySet().equals(witnessKeys)||
                !Arrays.equals(raw,timedWitness(markerDigest,mark,witnesses,plan.timedOversized(),plan.timedOmittedKeys(),plan.timedRetainedCommand(),plan.timedRetainedPlayers(),newer,backupPlayers,false)))
            throw new IOException("native timed written-past witness set differs");
        return new TimedWitnessData(Map.copyOf(witnesses),Set.copyOf(newer),backupPlayers);
    }

    /** The native attempt marker itself is unchanged. This narrow
     * Java sidecar binds initial current entity slot bytes to its exact
     * journal/plan marker, even for ordinary unmarked history. */
    private static byte[] entityWitness(String marker,Map<String,String> originals,Set<String> omitted){
        var text=new StringBuilder("calcite-rescue-oversized-entities\nformat=1\nattempt-sha256=").append(marker).append('\n');
        var edited=new java.util.TreeMap<>(originals);var observed=new java.util.TreeMap<String,String>();
        for(String key:omitted)if(edited.containsKey(key))observed.put(key,edited.remove(key));
        var terrain=new java.util.TreeMap<String,String>();
        for(String key:new java.util.ArrayList<>(edited.keySet()))
            if(RescueJournalPlan.mixedOversizedTerrainKey(key))terrain.put(key,edited.remove(key));
        appendTimedFamily(text,edited,"entity-slots","entity");
        appendTimedFamily(text,observed,"readonly-entity-slots","readonly-entity");
        appendTimedFamily(text,terrain,"mixed-terrain-slots","mixed-terrain");
        return text.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static Map<String,String> verifyEntityWitness(byte[] raw,String marker,Set<String> keys,Set<String> omitted)throws IOException{
        String prefix=new String(entityWitness(marker,Map.of(),Set.of()),StandardCharsets.UTF_8);
        String text=StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(raw)).toString();
        if(!text.startsWith(prefix)||!text.endsWith("\n"))throw new IOException("native oversized entity witness does not bind its attempt");
        var edited=new HashSet<>(keys);edited.removeAll(omitted);
        var terrain=new HashSet<String>();for(String key:edited)if(RescueJournalPlan.mixedOversizedTerrainKey(key))terrain.add(key);
        edited.removeAll(terrain);
        var prior=verifyTimedFamily(text.substring(prefix.length()),edited,"entity-slots","entity");
        var observed=verifyTimedFamily(prior.remaining(),omitted,"readonly-entity-slots","readonly-entity");
        var mixed=verifyTimedFamily(observed.remaining(),terrain,"mixed-terrain-slots","mixed-terrain");
        var rows=new LinkedHashMap<>(prior.rows());rows.putAll(observed.rows());rows.putAll(mixed.rows());
        if(!mixed.remaining().isEmpty()||!rows.keySet().equals(keys)||!Arrays.equals(raw,entityWitness(marker,rows,omitted)))
            throw new IOException("native oversized entity witness set differs");
        return Map.copyOf(rows);
    }

    /** Only the inert marker files can exist before a directory becomes a changing attempt. */
    private static void clearCutMarkers(Path rescue)throws IOException {
        try(var names=Files.newDirectoryStream(rescue)){
            for(var part:names)if(part.getFileName().toString().matches("recovering-[0-9a-fA-F]{32}\\.part")){
                requireDirectory(part);
                try(var files=Files.newDirectoryStream(part)){
                    for(var file:files)if(!Set.of("attempt.bin","attempt.bin.part",TIMED_PAST,OVERSIZED_ENTITY).contains(file.getFileName().toString())
                            ||!Files.isRegularFile(file,NOFOLLOW_LINKS))
                        throw new IOException("cut attempt holds data; refusing cleanup: "+part);
                }
                Files.deleteIfExists(part.resolve("attempt.bin"));
                Files.deleteIfExists(part.resolve("attempt.bin.part"));
                Files.deleteIfExists(part.resolve(TIMED_PAST));
                Files.deleteIfExists(part.resolve(OVERSIZED_ENTITY));
                Files.delete(part);
                RescueFilesystem.syncDirectory(rescue);
            }
        }
    }

    private static void finish(Path world,Path rescue,String level,FileLock lease,Path attempt,Marker marker,
                               Map<String,byte[]> rootLogs,Map<String,byte[]> journals)throws IOException {
        if(journals.size()>1024||!journals.keySet().equals(marker.journals.keySet()))
            throw new IOException("attempt journal set differs from its marker");
        for(var entry:journals.entrySet()){
            var expected=marker.journals.get(entry.getKey());
            if(expected.size!=entry.getValue().length||!expected.sha.equals(SavedWorldWritePlan.digest(entry.getValue())))
                throw new IOException("attempt journal changed: "+entry.getKey());
        }

        requireNamedEntityJournals(journals);
        StorageProviderPin.requireAnvil(world);
        var plan=RescueLevelIdentity.plan(world,level,journals,true);
        if(journals.keySet().stream().anyMatch(name->markedEntityFolder(name)!=null)&&plan.oversizedTerrain().isEmpty())
            throw new IOException("named entity recovery no longer has its retained oversized source");
        if(plan.batches()==0||!marker.plan.equals(plan.fingerprint()))
            throw new IOException("attempt plan differs from its marker");
        var timed=plan.timedWitness();
        Path timedFile=attempt.resolve(TIMED_PAST);
        StockRescueReplay.TimedSelection selection=null;
        if(timed!=null){
            if(attributes(timedFile)==null||!plan.markedKeys().containsAll(marker.older))
                throw new IOException("native timed written-past mark differs from attempt's persisted selection");
            var witness=verifyTimedWitness(read(timedFile,MARKER_LIMIT),marker.digest,timed,plan);
            selection=new StockRescueReplay.TimedSelection(timed,marker.older,witness.digests(),witness.newer(),witness.backupPlayers());
        }else{
            // Fully-past admission is deterministic. With no timed witness or
            // a changed native mark, never reinterpret a previous attempt.
            if(attributes(timedFile)!=null||!marker.older.equals(Set.copyOf(plan.older())))
                throw new IOException("native written-past mark differs from attempt's persisted older selection");
        }
        Path entityFile=attempt.resolve(OVERSIZED_ENTITY);
        Map<String,String> entityOriginals=null;
        if(plan.unmarkedOversizedEntity()){
            if(attributes(entityFile)==null)throw new IOException("native oversized entity initial witness absent");
            entityOriginals=verifyEntityWitness(read(entityFile,MARKER_LIMIT),marker.digest,plan.oversizedEntityWitnessKeys(),plan.omittedEntityKeys());
        }else if(attributes(entityFile)!=null)throw new IOException("unexpected native oversized entity witness");
        var stores=new HashSet<String>();
        for(var region:plan.regions())stores.add(region.folder());
        if(!stores.equals(marker.stores))throw new IOException("attempt Anvil store set differs from its marker");

        // Keep every existing before-image, including the copies made by native before the cut.
        Path replaced=attempt.resolve("replaced");
        if(entityOriginals!=null)verifyOversizedEntityBeforeImages(world,replaced,plan,entityOriginals,false);
        if(selection!=null&&plan.timedExactFileCohort())TimedPlayerBackupRecovery.verifyArchive(world,replaced,plan,selection,false);
        else if(selection!=null){
            if(plan.timedRetainedObservation())verifyRetainedObservationBeforeImages(world,replaced,plan,selection,false);
            if(selection.backupPlayers())TimedPlayerBackupRecovery.verifyArchive(world,replaced,plan,selection,false);
            else if(!plan.timedRetainedPlayers())verifyTimedFileBeforeImages(world,replaced,timedFamily(selection.fileDigests(),TimedFamily.PLAYER));
            if(!plan.timedRetainedCommand())verifyTimedFileBeforeImages(world,replaced,timedFamily(selection.fileDigests(),TimedFamily.COMMAND));
            verifyTimedFileBeforeImages(world,replaced,timedFamily(selection.fileDigests(),TimedFamily.STOPWATCH));
            verifyTimedFileBeforeImages(world,replaced,timedFamily(selection.fileDigests(),TimedFamily.SCOREBOARD));
            verifyTimedFileBeforeImages(world,replaced,timedFamily(selection.fileDigests(),TimedFamily.MAP));
            verifyTimedFileBeforeImages(world,replaced,timedFamily(selection.fileDigests(),TimedFamily.SCHEDULE));
            verifyTimedFileBeforeImages(world,replaced,timedFamily(selection.fileDigests(),TimedFamily.RANDOM_SEQUENCES));
            verifyTimedFileBeforeImages(world,replaced,timedFamily(selection.fileDigests(),TimedFamily.TICKETS));
            if(!selection.backupPlayers()||!plan.timedBackupLevel())
                verifyTimedFileBeforeImages(world,replaced,timedFamily(selection.fileDigests(),TimedFamily.CLOCK_METADATA));
            verifyTimedFileBeforeImages(world,replaced,timedFamily(selection.fileDigests(),TimedFamily.WEATHER));
            verifyTimedFileBeforeImages(world,replaced,timedFamily(selection.fileDigests(),TimedFamily.RULES));
            verifyTimedFileBeforeImages(world,replaced,timedFamily(selection.fileDigests(),TimedFamily.BORDER));
            if(plan.timedClockBackupDigest()!=null&&timedImage(replaced,RescueJournalPlan.CLOCK_BACKUP,true)!=null)
                throw new IOException("retained clock-level backup is not a replacement target");
            if(plan.timedTerrainWitness())verifyTimedTerrainBeforeImages(world,replaced,plan,timedFamily(selection.fileDigests(),TimedFamily.TERRAIN),selection,false);
        }
        var destination=rescue.resolve("applied-"+STAMP.format(Instant.now())+"-"+marker.id);
        if(attributes(destination)!=null)throw new IOException("attempt archive already exists: "+destination);
        Path active=attempt;
        var initialSelection=selection;
        StockRescueReplay.BeforeWrite timedBefore=target->{
            keep(world,replaced,target);
            if(initialSelection!=null&&(initialSelection.backupPlayers()||plan.timedExactFileCohort()))
                TimedPlayerBackupRecovery.verifyArchive(world,replaced,plan,initialSelection,false);
        };
        var originalEntityImages=entityOriginals;
        var recovered=entityOriginals!=null?
                StockRescueReplay.applyOwnedOversizedEntityReport(world,lease,level,journals,(int)Instant.now().getEpochSecond(),
                        target->{keep(world,replaced,target);verifyDamagedArchiveTarget(world,replaced,plan,originalEntityImages,target);},entityOriginals):selection==null?
                StockRescueReplay.applyOwnedReport(world,lease,level,journals,(int)Instant.now().getEpochSecond(),
                        target->keep(world,replaced,target)):
                StockRescueReplay.applyOwnedTimedReport(world,lease,level,journals,(int)Instant.now().getEpochSecond(),
                        timedBefore,selection);
        // Each read-only omitted slot remains exact even beside a
        // physical replacement. Its observed MCA and current
        // witnessed slot/header must agree before the logs move.
        if(selection!=null&&plan.timedHasOmitted())
            verifyTimedTerrainBeforeImages(world,replaced,plan,timedFamily(selection.fileDigests(),TimedFamily.TERRAIN),selection,true);
        if(selection!=null&&plan.timedRetainedObservation())verifyRetainedObservationBeforeImages(world,replaced,plan,selection,true);
        if(selection!=null&&plan.timedNamedSpatialLevel())verifyTimedFileBeforeImages(world,replaced,Map.of(
                RescueJournalPlan.CLOCK_LEVEL,selection.fileDigests().get(RescueJournalPlan.CLOCK_LEVEL)));
        if(entityOriginals!=null)verifyOversizedEntityBeforeImages(world,replaced,plan,entityOriginals,true);
        if(selection!=null&&(selection.backupPlayers()||plan.timedExactFileCohort()))TimedPlayerBackupRecovery.verifyArchive(world,replaced,plan,selection,true);
        // Move the exact logs into the attempt before archiving it. A cut during these
        // renames is recoverable from the union of the two folders.
        for(var entry:rootLogs.entrySet()){
            Path from=rescue.resolve(entry.getKey()),to=active.resolve(entry.getKey());
            if(attributes(to)!=null||!Arrays.equals(read(from,entry.getValue().length),entry.getValue()))
                throw new IOException("attempt journal changed before retirement: "+from);
            moveRecovery(from,to,4);
            RescueFilesystem.syncDirectory(active);
            RescueFilesystem.syncDirectory(rescue);
        }
        moveRecovery(active,destination,20);
        RescueFilesystem.syncDirectory(rescue);
        if(!recovered.older().isEmpty())System.err.println("Retained "+recovered.older().size()+
                " written-past records as saved; journal kept at "+destination);
        for(var row:recovered.oversized())System.err.println(row.notice()+"; journal kept at "+destination);
    }

    /** An observed damaged MCA is archived before healthy writes. Verify
     * that exact kept whole image immediately after its actual copy, not
     * only at journal retirement. Other paths use the former keeper. */
    private static void verifyDamagedArchiveTarget(Path world,Path replaced,RescueJournalPlan.Plan plan,
            Map<String,String> originals,Path target)throws IOException{
        if(originals.values().stream().noneMatch(DamagedOversizedTerrainObservation::marked))return;
        for(var batch:plan.regions()){
            if(batch.entities())continue;
            var edits=batch.edits().stream().filter(edit->world.resolve(batch.folder())
                    .resolve(edit.position().regionFilename()).equals(target)).toList();
            if(edits.isEmpty()||edits.stream().noneMatch(edit->DamagedOversizedTerrainObservation.marked(
                    originals.get(RescueJournalPlan.terrainKey(batch.folder(),edit.position())))))continue;
            String relative=world.relativize(target).toString().replace('\\','/');
            var kept=timedImage(replaced,relative,false);
            var observed=DamagedOversizedTerrainObservation.capture(kept,batch.folder(),edits);
            for(var row:observed.rows().entrySet())if(!row.getValue().equals(originals.get(row.getKey())))
                throw new IOException("native damaged observed terrain kept whole MCA differs after copy: "+row.getKey());
        }
    }

    private static void verifyOversizedEntityBeforeImages(Path world,Path replaced,RescueJournalPlan.Plan plan,
                                                          Map<String,String> originals,boolean completed)throws IOException{
        var grouped=new LinkedHashMap<TimedRegion,java.util.List<RescueJournalPlan.RegionEdit>>();
        for(var batch:plan.regions())for(var edit:batch.edits()){
            var at=edit.position();
            grouped.computeIfAbsent(new TimedRegion(batch.folder(),at.regionX(),at.regionZ()),unused->new java.util.ArrayList<>()).add(edit);
        }
        var checked=new HashSet<Path>();
        for(var entry:grouped.entrySet()){
            var key=entry.getKey();String path=key.folder()+"/r."+key.x()+"."+key.z()+".mca";
            Path current=timedImage(world,path,false),kept=timedImage(replaced,path,true);
            StockRescueReplay.requireAnvilFolder(world,key.folder(),current.getParent(),checked);
            if(completed&&kept==null)throw new IOException("native oversized entity original MCA absent");
            try(var region=AnvilRegionFile.openReadOnly(current.getParent(),key.x(),key.z());
                var prior=kept==null?null:AnvilRegionFile.openReadOnly(kept.getParent(),key.x(),key.z())){
                if(!region.diagnostics().isEmpty()||prior!=null&&!prior.diagnostics().isEmpty()){
                    // Existing mixed terrain witness family carries the
                    // domain-separated digest of the whole observed damaged
                    // MCA. Missing archive may be copied only from that exact
                    // unchanged current image, never from a written region.
                    var now=DamagedOversizedTerrainObservation.capture(current,key.folder(),entry.getValue());
                    var old=kept==null?null:DamagedOversizedTerrainObservation.capture(kept,key.folder(),entry.getValue());
                    for(var row:now.rows().entrySet())
                        if(!row.getValue().equals(originals.get(row.getKey()))||
                                old!=null&&!row.getValue().equals(old.rows().get(row.getKey())))
                            throw new IOException("native damaged observed terrain current/kept whole MCA differs: "+row.getKey());
                    continue;
                }
                for(var edit:entry.getValue()){
                    var at=edit.position();String slot=RescueJournalPlan.terrainKey(key.folder(),at),original=originals.get(slot);
                    if(RescueJournalPlan.mixedOversizedTerrainKey(slot)){
                        if(region.isExternal(at)||prior!=null&&prior.isExternal(at)||
                                timedImage(world,key.folder()+"/"+at.externalFilename(),true)!=null||
                                timedImage(replaced,key.folder()+"/"+at.externalFilename(),true)!=null)
                            throw new IOException("native mixed oversized terrain external slot: "+slot);
                        byte[] now=region.readJournalRecord(at).orElse(null);
                        String currentDigest=RescueJournalPlan.mixedOversizedTerrainDigest(region.timestamp(at),now);
                        byte[] initial=prior==null?now:prior.readJournalRecord(at).orElse(null);
                        int initialTime=prior==null?region.timestamp(at):prior.timestamp(at);
                        boolean retained=edit.newestOversized()&&StockRescueReplay.newerSavedTerrain(at,initial,edit.payload());
                        if(original==null||DamagedOversizedTerrainObservation.marked(original)||
                                !original.equals(RescueJournalPlan.mixedOversizedTerrainDigest(initialTime,initial))
                                ||retained&&!original.equals(currentDigest)
                                ||!retained&&!original.equals(currentDigest)&&(prior==null||!Arrays.equals(now,edit.payload()))
                                ||completed&&!retained&&!Arrays.equals(now,edit.payload()))
                            throw new IOException("native mixed oversized terrain current/kept body/header differs: "+slot);
                        continue;
                    }
                    byte[] now=oversizedEntityRaw(region,at);
                    if(original==null||prior!=null&&!original.equals(SavedWorldWritePlan.digest(oversizedEntityRaw(prior,at)))
                            ||!original.equals(SavedWorldWritePlan.digest(now))&&(prior==null||!Arrays.equals(now,edit.payload()))
                            ||completed&&!Arrays.equals(now,edit.payload()))
                        throw new IOException("native oversized entity current/kept body differs: "+slot);
                }
            }
        }
        // No-readable-prior newest record: never a replacement target.
        // A kept copy is an observed whole MCA, checked against both
        // the original signed header and exact current raw slot.
        for(String slot:plan.omittedEntityKeys()){
            var observed=RescueJournalPlan.omittedEntitySlot(slot);var at=observed.position();
            String path=observed.folder()+"/r."+at.regionX()+"."+at.regionZ()+".mca";
            Path current=timedImage(world,path,false),kept=timedImage(replaced,path,true);
            String sidecar=observed.folder()+"/"+at.externalFilename();
            if(timedImage(world,sidecar,true)!=null||timedImage(replaced,sidecar,true)!=null)
                throw new IOException("native omitted entity orphan/external archive or current sidecar: "+slot);
            StockRescueReplay.requireAnvilFolder(world,observed.folder(),current.getParent(),checked);
            if(completed&&kept==null)throw new IOException("native omitted entity observed MCA absent: "+slot);
            try(var now=AnvilRegionFile.openReadOnly(current.getParent(),at.regionX(),at.regionZ());
                var old=kept==null?null:AnvilRegionFile.openReadOnly(kept.getParent(),at.regionX(),at.regionZ())){
                if(!now.diagnostics().isEmpty()||old!=null&&!old.diagnostics().isEmpty())
                    throw new IOException("native omitted entity observed region header differs");
                var expected=originals.get(slot);
                if(expected==null||!expected.equals(RescueJournalPlan.omittedEntityDigest(now.timestamp(at),oversizedEntityRaw(now,at)))
                        ||old!=null&&!expected.equals(RescueJournalPlan.omittedEntityDigest(old.timestamp(at),oversizedEntityRaw(old,at))))
                    throw new IOException("native omitted entity current/kept raw/header differs: "+slot);
            }
        }
    }

    private static byte[] oversizedEntityRaw(AnvilRegionFile region,ChunkPos at)throws IOException{
        if(region.isExternal(at))throw new IOException("native oversized entity existing sidecar is external");
        var bytes=region.readJournalRecord(at).orElseThrow(()->new IOException("native oversized entity existing slot missing"));
        RescueJournalPlan.oversizedEntityIdentity(at,bytes);
        return bytes;
    }

    private static void verifyRetainedObservationBeforeImages(Path world,Path replaced,RescueJournalPlan.Plan plan,
                                                          StockRescueReplay.TimedSelection selection,boolean requireKept)throws IOException{
        // The plan admits only the one ordinary command file or canonical
        // existing UUID primaries. Previous player .dat_old files are
        // never replacement or archive targets.
        for(var row:plan.files()){
            String key=row.key();
            Path current=timedImage(world,key,false),kept=timedImage(replaced,key,true);
            if(plan.timedRetainedPlayers()&&timedImage(replaced,key+"_old",true)!=null)
                throw new IOException("native mixed omitted retained player backup is not an observed target: "+key);
            var time=Files.readAttributes(current,BasicFileAttributes.class,NOFOLLOW_LINKS).lastModifiedTime();
            byte[] raw=read(current,AnvilCompression.MAX_COMPRESSED_BYTES);
            String expected=selection.fileDigests().get(key);
            if(expected==null||!selection.older().contains(key)||time.toMillis()<=plan.timedWitness().modifiedMillis()
                    ||!Arrays.equals(raw,row.payload())
                    ||!expected.equals(RescueJournalPlan.retainedObservationDigest(time,raw))
                    ||!time.equals(Files.readAttributes(current,BasicFileAttributes.class,NOFOLLOW_LINKS).lastModifiedTime())
                    ||requireKept&&kept==null
                    ||kept!=null&&!expected.equals(RescueJournalPlan.retainedObservationDigest(time,read(kept,AnvilCompression.MAX_COMPRESSED_BYTES))))
                throw new IOException("native mixed omitted retained file current/observed time or body differs: "+key);
        }
    }

    private static void verifyTimedFileBeforeImages(Path world,Path replaced,Map<String,String> originals)throws IOException{
        // A changed primary is only repeatable with the exact earlier image
        // that should have been synced before its first publication. Refuse
        // missing/damaged kept images rather than replacing them with new bytes.
        for(var row:originals.entrySet()){
            var current=timedImage(world,row.getKey(),false);
            var kept=timedImage(replaced,row.getKey(),true);
            String original=row.getValue();
            if(kept!=null&&!original.equals(SavedWorldWritePlan.digest(read(kept,AnvilCompression.MAX_COMPRESSED_BYTES))))
                throw new IOException("native timed written-past file before-image differs: "+row.getKey());
            if(!original.equals(SavedWorldWritePlan.digest(read(current,AnvilCompression.MAX_COMPRESSED_BYTES)))&&kept==null)
                throw new IOException("native timed written-past file before-image missing: "+row.getKey());
        }
    }

    private record TimedRegion(String folder,int x,int z){}
    private static void verifyTimedTerrainBeforeImages(Path world,Path replaced,RescueJournalPlan.Plan plan,
                                                        Map<String,String> originals,StockRescueReplay.TimedSelection selection,boolean requireOmittedKept)throws IOException{
        var grouped=new LinkedHashMap<TimedRegion,java.util.List<ChunkPos>>();
        for(var batch:plan.regions())for(var edit:batch.edits()){
            var at=edit.position();
            grouped.computeIfAbsent(new TimedRegion(batch.folder(),at.regionX(),at.regionZ()),unused->new java.util.ArrayList<>()).add(at);
        }
        if(plan.timedHasOmitted())for(String key:plan.timedOmittedKeys()){
            var slot=RescueJournalPlan.oversizedOnlySlot(key);var at=slot.position();
            grouped.computeIfAbsent(new TimedRegion(slot.folder(),at.regionX(),at.regionZ()),unused->new java.util.ArrayList<>()).add(at);
        }
        var checkedDimensions=new HashSet<Path>();
        for(var entry:grouped.entrySet()){
            var key=entry.getKey();
            String path=key.folder()+"/r."+key.x()+"."+key.z()+".mca";
            Path current=timedImage(world,path,false),kept=timedImage(replaced,path,true);
            StockRescueReplay.requireAnvilFolder(world,key.folder(),current.getParent(),checkedDimensions);
            try(var region=AnvilRegionFile.openReadOnly(current.getParent(),key.x(),key.z());
                var prior=kept==null?null:AnvilRegionFile.openReadOnly(kept.getParent(),key.x(),key.z())){
                if(!region.diagnostics().isEmpty()||prior!=null&&!prior.diagnostics().isEmpty())
                    throw new IOException("native timed written-past terrain header differs: "+path);
                for(var at:entry.getValue()){
                    String slot=RescueJournalPlan.terrainKey(key.folder(),at);
                    String original=originals.get(slot);
                    if(original==null)throw new IOException("native timed written-past terrain witness missing: "+slot);
                    if(plan.timedOmittedKeys().contains(slot)){
                        if(requireOmittedKept&&prior==null)throw new IOException("native timed omitted-only observed MCA copy missing: "+slot);
                        if(!original.equals(omittedOnlyDigest(region,at))||prior!=null&&!original.equals(omittedOnlyDigest(prior,at))
                                ||((long)region.timestamp(at)>=plan.timedWitness().second())!=selection.oversizedNewer().contains(slot))
                            throw new IOException("native timed omitted-only current/kept slot/header differs: "+slot);
                        continue;
                    }
                    boolean namedEntity=plan.timedNamedSpatialLevel()&&key.folder().endsWith("/entities");
                    if(prior!=null&&!original.equals(timedSpatialDigest(prior,at,namedEntity)))
                        throw new IOException("native timed written-past terrain before-image differs: "+slot);
                    if(!original.equals(timedSpatialDigest(region,at,namedEntity))&&prior==null)
                        throw new IOException("native timed written-past terrain before-image missing: "+slot);
                    if(plan.timedOversized()&&plan.oversizedTerrain().contains(slot)&&selection.older().contains(slot)){
                        var first=prior==null?region:prior;
                        boolean newer=(long)first.timestamp(at)>=plan.timedWitness().second();
                        if(newer!=selection.oversizedNewer().contains(slot))
                            throw new IOException("native timed oversized original retained header differs: "+slot);
                    }
                }
            }
        }
    }

    private static String omittedOnlyDigest(AnvilRegionFile region,ChunkPos at)throws IOException{
        if(region.isExternal(at))throw new IOException("native timed omitted-only terrain is external: "+at);
        var raw=region.readJournalRecord(at).orElseThrow(()->new IOException("native timed omitted-only terrain missing: "+at));
        RescueJournalPlan.validateRetainedTerrain(at,raw);
        return RescueJournalPlan.omittedOnlyTerrainDigest(region.timestamp(at),raw);
    }

    private static String timedSpatialDigest(AnvilRegionFile region,ChunkPos at,boolean namedEntity)throws IOException{
        if(!namedEntity)return timedTerrainDigest(region,at);
        if(region.isExternal(at))throw new IOException("native timed named entity is external: "+at);
        var raw=region.readJournalRecord(at).orElseThrow(()->new IOException("native timed named entity is missing: "+at));
        RescueJournalPlan.oversizedEntityIdentity(at,raw);
        return RescueJournalPlan.mixedOversizedTerrainDigest(region.timestamp(at),raw);
    }

    private static String timedTerrainDigest(AnvilRegionFile region,ChunkPos at)throws IOException{
        if(region.isExternal(at))throw new IOException("native timed written-past terrain is external: "+at);
        var bytes=region.readJournalRecord(at).orElseThrow(()->new IOException("native timed written-past terrain is missing: "+at));
        return SavedWorldWritePlan.digest(bytes);
    }

    private static Path timedImage(Path base,String key,boolean optional)throws IOException{
        // Keys passed here are already validated canonical player primary or
        // canonical stock saved-data files or ordinary region filenames
        // derived from the journal's stock plan.
        var parts=key.split("/");
        Path current=base;
        for(int i=0;i<parts.length;i++){
            var attrs=attributes(current);
            if(attrs==null&&optional)return null;
            if(attrs==null||!attrs.isDirectory())throw new IOException("unsafe timed image directory: "+current);
            current=current.resolve(parts[i]);
        }
        var attrs=attributes(current);
        if(attrs==null&&optional)return null;
        if(attrs==null||!attrs.isRegularFile())throw new IOException("unsafe timed image: "+current);
        return current;
    }

    @FunctionalInterface interface RecoveryMove { void run()throws IOException; }
    @FunctionalInterface interface RecoveryDelay { void pause()throws InterruptedException; }

    private static void moveRecovery(Path from,Path to,int retries)throws IOException{
        boolean windows=System.getProperty("os.name","").startsWith("Windows");
        retryRecoveryMove(windows,retries,()->{
            if(attributes(to)!=null)throw new java.nio.file.FileAlreadyExistsException(to.toString());
            Files.move(from,to,StandardCopyOption.ATOMIC_MOVE);
        },()->Thread.sleep(250));
    }

    // D2620 retries only blocked Windows recovery renames, never unsupported moves
    // or a missing source. NIO exposes access denial and the sharing/lock reason,
    // not the underlying Win32 numeric status.
    static void retryRecoveryMove(boolean windows,int retries,RecoveryMove move,RecoveryDelay delay)throws IOException{
        for(int remaining=windows?retries:0;;){
            try{move.run();return;}
            catch(IOException failure){
                if(remaining==0||!blockedRecoveryMove(failure))throw failure;
                remaining--;
                try{delay.pause();}
                catch(InterruptedException interrupted){
                    Thread.currentThread().interrupt();
                    var stopped=new java.io.InterruptedIOException("recovery rename interrupted");
                    stopped.initCause(interrupted);stopped.addSuppressed(failure);throw stopped;
                }
            }
        }
    }

    private static boolean blockedRecoveryMove(IOException failure){
        if(failure instanceof java.nio.file.AccessDeniedException)return true;
        if(!(failure instanceof java.nio.file.FileSystemException file))return false;
        String reason=file.getReason();
        return reason!=null&&(reason.equalsIgnoreCase("The process cannot access the file because it is being used by another process")
                ||reason.equalsIgnoreCase("The process cannot access the file because another process has locked a portion of the file"));
    }

    private static Marker marker(Path attempt,String level)throws IOException {
        byte[] raw=read(attempt.resolve("attempt.bin"),MARKER_LIMIT);
        String text=StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(raw)).toString();
        if(!text.startsWith("calcite-rescue-attempt\n")||!text.endsWith("\n"))
            throw new IOException("invalid attempt marker");
        var fields=new LinkedHashMap<String,String>();
        var stores=new HashSet<String>();
        var journals=new LinkedHashMap<String,Journal>();
        var older=new HashSet<String>();
        long total=0;
        for(String line:text.substring("calcite-rescue-attempt\n".length()).split("\n")){
            int eq=line.indexOf('=');
            if(eq<1)throw new IOException("invalid attempt marker field");
            String key=line.substring(0,eq),value=line.substring(eq+1);
            switch(key){
                case "format","level","world","id","plan-sha256","phase" -> {
                    if(fields.putIfAbsent(key,value)!=null)throw new IOException("duplicate attempt "+key);
                }
                case "store" -> {
                    if(!value.startsWith("anvil ")||!stores.add(value.substring(6)))
                        throw new IOException("attempt requires unsupported or duplicate store");
                }
                case "older" -> {
                    if(value.isEmpty()||value.length()>1024||!older.add(value))
                        throw new IOException("invalid or duplicate attempt older selection");
                }
                case "journal" -> {
                    var parts=value.split(" ",-1);
                    try {
                        if(parts.length!=3||!parts[0].matches("[0-9]{1,10}")||
                                !parts[1].matches("[0-9a-f]{64}")||!markedJournalName(parts[2]))
                            throw new IOException("attempt has unsupported journal");
                        long size=Long.parseLong(parts[0]);
                        if(size<0||(total+=size)>BUDGET||journals.putIfAbsent(parts[2],new Journal(size,parts[1]))!=null)
                            throw new IOException("attempt journal set exceeds bounds or repeats");
                    }catch(NumberFormatException invalid){throw new IOException("invalid attempt journal",invalid);}
                }
                default -> throw new IOException("unknown attempt field: "+key);
            }
        }
        String id=fields.get("id"),plan=fields.get("plan-sha256"),phase=fields.get("phase");
        String hex=HexFormat.of().formatHex(level.getBytes(StandardCharsets.UTF_8));
        if(!"2".equals(fields.get("format"))||!hex.equals(fields.get("level"))||!hex.equals(fields.get("world"))||
                id==null||!id.matches("[0-9a-f]{32}")||!attempt.getFileName().toString().equals("recovering-"+id)||
                plan==null||!plan.matches("[0-9a-f]{64}")||journals.isEmpty())
            throw new IOException("invalid stock Anvil attempt marker or world");
        if(!"changing".equals(phase)&&!("begun".equals(phase)&&Files.isRegularFile(attempt.resolve("changing"),NOFOLLOW_LINKS)))
            throw new IOException("unsupported attempt phase");
        return new Marker(id,plan,Set.copyOf(stores),Map.copyOf(journals),Set.copyOf(older),SavedWorldWritePlan.digest(raw));
    }

    private static void keep(Path world,Path replaced,Path target)throws IOException {
        var old=attributes(target);
        if(old==null)return;
        if(!old.isRegularFile()||!target.startsWith(world))throw new IOException("unsafe attempt before-image: "+target);
        Path copy=replaced.resolve(world.relativize(target));
        Path parent=replaced;
        createDirectory(parent);
        for(Path component:replaced.relativize(copy.getParent())) {
            parent=parent.resolve(component);
            createDirectory(parent);
        }
        var prior=attributes(copy);
        if(prior!=null) {
            if(!prior.isRegularFile())throw new IOException("unsafe kept attempt file: "+copy);
            return;
        }
        Path part=copy.resolveSibling(copy.getFileName()+"#part");
        var partial=attributes(part);
        if(partial!=null) {
            if(!partial.isRegularFile())throw new IOException("unsafe partial attempt copy: "+part);
            Files.delete(part);
        }
        try{
            Files.copy(target,part,NOFOLLOW_LINKS);
            try(var output=FileChannel.open(part,StandardOpenOption.WRITE,NOFOLLOW_LINKS)){output.force(true);}
            Files.move(part,copy,StandardCopyOption.ATOMIC_MOVE);
            RescueFilesystem.syncDirectory(copy.getParent());
        }catch(IOException failed){
            try{Files.deleteIfExists(part);}catch(IOException cleanup){failed.addSuppressed(cleanup);}
            throw failed;
        }
    }

    private static void createDirectory(Path path)throws IOException {
        var attrs=attributes(path);
        if(attrs==null){
            Files.createDirectory(path);
            RescueFilesystem.syncDirectory(path.getParent());
        }else if(!attrs.isDirectory())throw new IOException("unsafe attempt directory: "+path);
    }

    private static void requireDirectory(Path path)throws IOException {
        var attrs=attributes(path);
        if(attrs==null||!attrs.isDirectory())throw new IOException("unsafe recovery attempt folder: "+path);
    }

    private static byte[] read(Path path,int limit)throws IOException {
        var attrs=attributes(path);
        if(attrs==null||!attrs.isRegularFile()||attrs.size()>limit)throw new IOException("unsafe or oversized attempt file: "+path);
        try(var in=Files.newInputStream(path,NOFOLLOW_LINKS)){
            return AnvilCompression.readBounded(in,limit);
        }
    }

    private static BasicFileAttributes attributes(Path path)throws IOException {
        try {return Files.readAttributes(path,BasicFileAttributes.class,NOFOLLOW_LINKS);}
        catch(NoSuchFileException absent){return null;}
    }

}
