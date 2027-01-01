package calcite.world;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** Explicit recovery of a stopped stock world into a new directory. */
public final class OfflineWorldRecovery {
    private static final String INCOMPLETE = ".calcite-recovery-incomplete";
    private static final int MAX_JOURNAL_BYTES = 256 << 20;
    private static final int MAX_JOURNALS = 1024;
    private static final Pattern JOURNAL = Pattern.compile("(?:journal|journal-deferred-.*|entities-.*)-[0-9]+\\.bin");
    private static final Pattern ATTEMPT = Pattern.compile("recovering-[0-9a-fA-F]{32}(?:\\.part)?");
    private static final DateTimeFormatter ARCHIVE_DATE=DateTimeFormatter.ofPattern("uuuu-MM-dd_HH-mm-ss",java.util.Locale.ROOT);
    private static final String USAGE = """
            Usage: java -cp calcite-java.jar calcite.world.OfflineWorldRecovery SOURCE_WORLD JOURNAL_DIRECTORY NEW_WORLD [LEVEL]
                   java -cp calcite-java.jar calcite.world.OfflineWorldRecovery --preview SOURCE_WORLD JOURNAL_DIRECTORY [LEVEL]
                   java -cp calcite-java.jar calcite.world.OfflineWorldRecovery --restore-level SOURCE_WORLD NEW_WORLD
                   java -cp calcite-java.jar calcite.world.OfflineWorldRecovery --migrate-world SOURCE_WORLD NEW_WORLD
            Stop the source server first. NEW_WORLD must not exist. LEVEL defaults to SOURCE_WORLD's directory name.
            """;

    private OfflineWorldRecovery() {}

    public static void main(String[] args) {
        int code = run(args, System.out, System.err);
        if (code != 0) System.exit(code);
    }

    static int run(String[] args, PrintStream out, PrintStream err) {
        if (args.length == 1 && args[0].equals("--help")) { out.print(USAGE); return 0; }
        if (args.length < 3 || args.length > 4) { err.print(USAGE); return 2; }
        try {
            if (args[0].equals("--migrate-world")) {
                if (args.length!=3) { err.print(USAGE); return 2; }
                migrateWorld(Path.of(args[1]),Path.of(args[2]));
                out.println("Migrated world copy at "+Path.of(args[2]).toAbsolutePath().normalize()+".");
                return 0;
            }
            if (args[0].equals("--restore-level")) {
                if (args.length!=3) { err.print(USAGE); return 2; }
                Path source=Path.of(args[1]),copy=Path.of(args[2]);
                var archived=restoreLevel(source,copy,LocalDateTime.now());
                out.println("Restored level.dat from its previous save in "+copy.toAbsolutePath().normalize()+".");
                archived.ifPresent(path -> out.println("Kept the corrupt primary at "+path+"."));
                return 0;
            }
            if (args[0].equals("--preview")) {
                Path source = Path.of(args[1]).toAbsolutePath().normalize();
                Path journal = Path.of(args[2]).toAbsolutePath().normalize();
                String level = args.length == 4 ? args[3] : leaf(source);
                var report = preview(source, journal, level);
                out.printf("Preview only: %d batches, tick %s, %d torn tail bytes.%n",
                        report.batches(), Long.toUnsignedString(report.tick()), report.tornBytes());
                out.printf("Would write %d files and update %d chunk records, and create %d regions in a copy.%n",
                        report.files(), report.records(), report.newRegions());
                for(String key:report.older())out.println("Would retain written-past record as saved: "+key);
                for(var row:report.oversized())out.println("Would omit oversized newest "+(row.key().contains("/entities/")?"entity chunk":"terrain")+": "+row.key()+
                        (row.restoredOlder()?"; use the latest readable journal record":"; leave as saved"));
                return 0;
            }
            Path source = Path.of(args[0]).toAbsolutePath().normalize();
            Path journal = Path.of(args[1]).toAbsolutePath().normalize();
            Path copy = Path.of(args[2]).toAbsolutePath().normalize();
            String level = args.length == 4 ? args[3] : leaf(source);
            var report = recoverReport(source,journal,copy,level,(int)Instant.now().getEpochSecond());
            var applied=report.applied();
            out.printf("Recovered %s: %d files and %d changed chunk records.%n",
                    copy, applied.files(), applied.records());
            for(String key:report.older())out.println("Retained written-past record as saved: "+key);
            for(var row:report.oversized())err.println(row.notice()+"; original journal retained at "+journal);
            return 0;
        } catch (IOException | InvalidPathException | UnsupportedOperationException failed) {
            err.println("Offline recovery failed: " + failed.getMessage());
            return 1;
        }
    }

    /** Convert a legacy layout in a new copy. The source remains unchanged on every failure. */
    static void migrateWorld(Path source,Path copy)throws IOException {
        source=source.toAbsolutePath().normalize();
        copy=copy.toAbsolutePath().normalize();
        if(source.getParent()==null || copy.getParent()==null || overlap(source,copy))
            throw new IOException("choose separate non-root source and destination worlds");
        directories(source);
        directories(copy.getParent());
        if(attributes(copy)!=null)throw new IOException("destination already exists: "+copy);
        try(var channel=openSourceLock(source);var held=readLock(channel)){
            requireFinishedCopy(source);
            var document=WorldTimeFiles.document(WorldTimeFiles.Image.capture(source.resolve("level.dat")));
            if(!(document.tag() instanceof calcite.wire.NbtCodec.CompoundTag root)
                    || !(root.children().get("Data") instanceof calcite.wire.NbtCodec.CompoundTag data))
                throw new IOException("invalid level metadata");
            int version=LevelData.dataVersion(data);
            // Earlier worlds require the legacy structure-file conversion into chunks.
            if(version<1493 || version>=4772)
                throw new IOException("legacy layout conversion requires a version from 1493 through 4771");
            // Embedded single-player data requires a separate identity conversion.
            if(data.children().containsKey("Player"))
                throw new IOException("embedded player data requires a separate world conversion");
            createPrivateDirectory(copy);
            var incomplete=copy.resolve(INCOMPLETE);
            Files.createFile(incomplete);
            try{
                Files.createFile(copy.resolve("session.lock"));
                copyWorld(source,copy,source.resolve("session.lock"));
                LegacyWorldLayoutCopy.relocate(copy);
                WorldMetadataMigration.openRelocatedCopy(copy);
                Files.delete(incomplete);
            }catch(IOException failure){
                throw new IOException("copy left incomplete at "+copy+": "+failure.getMessage(),failure);
            }
        }
    }

    static StockRescueReplay.Preview preview(Path source, Path journal, String level) throws IOException {
        source = source.toAbsolutePath().normalize();
        journal = journal.toAbsolutePath().normalize();
        checkInputs(source, journal, level);
        try (var channel = openSourceLock(source); var held = readLock(channel)) {
            requireFinishedCopy(source);
            return StockRescueReplay.preview(source, level, journals(journal));
        }
    }

    static StockRescueReplay.Applied recover(Path source, Path journal, Path copy, String level, int timestamp)
            throws IOException {
        return recoverReport(source,journal,copy,level,timestamp).applied();
    }

    private static StockRescueReplay.Report recoverReport(Path source,Path journal,Path copy,String level,int timestamp)
            throws IOException {
        source = source.toAbsolutePath().normalize();
        journal = journal.toAbsolutePath().normalize();
        copy = copy.toAbsolutePath().normalize();
        checkInputs(source, journal, level);
        if (copy.getParent() == null) throw new IOException("choose a non-root destination");
        directories(copy.getParent());
        if (overlap(source, copy) || overlap(journal, copy))
            throw new IOException("source world, journal directory and new world must be separate");
        if (attributes(copy) != null) throw new IOException("destination already exists: " + copy);
        var destinationStore = Files.getFileStore(copy.getParent());

        var sourceLock = source.resolve("session.lock");
        try (var channel = openSourceLock(source); var held = readLock(channel)) {
            requireFinishedCopy(source);
            var logs = journals(journal);
            var plan=RescueLevelIdentity.plan(source,level,logs,false);
            if (plan.batches() == 0)throw new IOException("no complete stock journal batches to replay");
            var preview=plan.markedPast()||plan.unmarkedOversizedEntity()?StockRescueReplay.preview(source,level,logs):null;
            // A private copy is never resumed in place. Its incomplete marker
            // is retained on any failure. Use the source's first exact selection
            // and preserve the timed mark mtime in the new copy.
            var timed=preview==null?null:preview.timedWitness();
            var selection=timed==null?null:new StockRescueReplay.TimedSelection(timed,java.util.Set.copyOf(preview.older()),preview.timedFiles(),preview.timedOversizedNewer(),preview.timedBackupPlayers());
            var retainedObservationTimes=new LinkedHashMap<String,java.nio.file.attribute.FileTime>();
            if(selection!=null&&(selection.backupPlayers()||plan.timedExactFileCohort()))retainedObservationTimes.putAll(TimedPlayerBackupRecovery.copyTimes(source,plan,selection));
            if(plan.timedRetainedObservation()){
                // Only the explicitly admitted current retained command
                // file or canonical UUID primaries carry exact native
                // timestamps into the private destination, never source
                // timestamp operations or fallback backup authority.
                for(var row:plan.files()){
                    String key=row.key();var time=requireRegular(source.resolve(key)).lastModifiedTime();
                    if(!RescueJournalPlan.retainedObservationDigest(time,row.payload()).equals(preview.timedFiles().get(key)))
                        throw new IOException("retained file time changed before private copy: "+key);
                    retainedObservationTimes.put(key,time);
                }
            }

            createPrivateDirectory(copy);
            var incomplete = copy.resolve(INCOMPLETE);
            Files.createFile(incomplete);
            try {
                // Closing a second descriptor to the source lock can drop the process's POSIX lock.
                Files.createFile(copy.resolve("session.lock"));
                copyWorld(source, copy, sourceLock);
                if(timed!=null)Files.setLastModifiedTime(copy.resolve(timed.name()),
                        java.nio.file.attribute.FileTime.fromMillis(timed.modifiedMillis()));
                for(var row:retainedObservationTimes.entrySet()){
                    if(!row.getValue().equals(requireRegular(source.resolve(row.getKey())).lastModifiedTime()))
                        throw new IOException("retained file time changed during private copy: "+row.getKey());
                    Files.setLastModifiedTime(copy.resolve(row.getKey()),row.getValue());
                }
                StockRescueReplay.Report applied;
                try (var replay = StockRescueReplay.lockPrivateCopy(copy)) {
                    applied = plan.unmarkedOversizedEntity()?replay.applyOversizedEntityCopy(level,logs,timestamp,preview.oversizedEntityOriginals()):
                            selection==null?replay.applyReport(level,logs,timestamp):replay.applyTimedCopy(level,logs,timestamp,selection);
                }
                Files.delete(incomplete);
                return applied;
            } catch (IOException failure) {
                throw new IOException("copy left incomplete at " + copy + ": " + failure.getMessage(), failure);
            }
        }
    }

    /**
     * Run the vanilla previous-level fallback only in a new, private recovery copy.
     * A readable incompatible current file, an invalid previous file or a contested source fails closed.
     */
    static Optional<Path> restoreLevel(Path source,Path copy,LocalDateTime now)throws IOException{
        source=source.toAbsolutePath().normalize();
        copy=copy.toAbsolutePath().normalize();
        if(source.getParent()==null || copy.getParent()==null || overlap(source,copy))
            throw new IOException("choose separate non-root source and destination worlds");
        directories(source);
        directories(copy.getParent());
        if(attributes(copy)!=null)throw new IOException("destination already exists: "+copy);

        try(var channel=openSourceLock(source);var held=readLock(channel)){
            requireFinishedCopy(source);
            LevelDatFile.previousRecoveryArchivesPrimary(source);
            createPrivateDirectory(copy);
            var incomplete=copy.resolve(INCOMPLETE);
            Files.createFile(incomplete);
            try{
                Files.createFile(copy.resolve("session.lock"));
                copyWorld(source,copy,source.resolve("session.lock"));
                Path primary=copy.resolve("level.dat"),previous=copy.resolve("level.dat_old"),archive=null;
                if(LevelDatFile.previousRecoveryArchivesPrimary(copy)){
                    archive=copy.resolve("level.dat_corrupted_"+ARCHIVE_DATE.format(now));
                    Files.copy(primary,archive); // Exclusive archive name in the private copy.
                }
                Files.move(previous,primary,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
                Files.delete(incomplete);
                return Optional.ofNullable(archive);
            }catch(IOException failure){
                throw new IOException("copy left incomplete at "+copy+": "+failure.getMessage(),failure);
            }
        }
    }

    private static void createPrivateDirectory(Path path) throws IOException {
        if (Files.getFileStore(path.getParent()).supportsFileAttributeView("posix"))
            Files.createDirectory(path, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
        else
            Files.createDirectory(path); // Inherit the destination directory's Windows ACL.
    }

    private static void checkInputs(Path source, Path journal, String level) throws IOException {
        if (level.isEmpty() || source.getParent() == null || journal.getParent() == null)
            throw new IOException("choose a level and two non-root input paths");
        directories(source);
        directories(journal);
        if (overlap(source, journal)) throw new IOException("source world and journal directory must be separate");
    }

    private static FileChannel openSourceLock(Path source) throws IOException {
        var lock = source.resolve("session.lock");
        requireRegular(lock);
        // This handle is read-only. A linked lock still protects the same file.
        return FileChannel.open(lock, StandardOpenOption.READ, NOFOLLOW_LINKS);
    }

    static void requireFinishedCopy(Path world) throws IOException {
        if (attributes(world.resolve(INCOMPLETE)) != null)
            throw new IOException("this save is an unfinished Java recovery copy");
    }

    static Map<String, byte[]> journals(Path folder) throws IOException {
        return journals(folder,MAX_JOURNAL_BYTES);
    }

    static Map<String, byte[]> journals(Path folder,int byteLimit) throws IOException {
        return journals(folder,byteLimit,null);
    }

    static Map<String,byte[]> journals(Path folder,int byteLimit,String verifiedAttempt)throws IOException {
        var result = new LinkedHashMap<String, byte[]>();
        int remaining = byteLimit;
        try (var names = Files.newDirectoryStream(folder)) {
            for (Path item : names) {
                String name = leaf(item);
                if (!pending(name) || name.equals(verifiedAttempt)) continue;
                if (!journalName(name)) throw new IOException("recovery marker needs native Calcite: " + name);
                if (!RescueJournalPlan.ordinaryJournal(name))
                    throw new IOException("journal requires native Calcite recovery: " + name);
                if (result.size() >= MAX_JOURNALS || requireRegular(item).size() > remaining)
                    throw new IOException("journal input exceeds the offline recovery limit");
                try (var in = Files.newInputStream(item, NOFOLLOW_LINKS)) {
                    byte[] bytes = AnvilCompression.readBounded(in, remaining);
                    remaining -= bytes.length;
                    result.put(name, bytes);
                }
            }
        }
        return result;
    }

    private static boolean pending(String name) {
        return journalName(name) || name.endsWith(".part") && journalName(name.substring(0, name.length() - 5))
                || name.equals("retiring.bin") || name.equals("retiring.bin.part") || ATTEMPT.matcher(name).matches();
    }

    private static boolean journalName(String name) {
        if (!JOURNAL.matcher(name).matches()) return false;
        try { Long.parseUnsignedLong(name.substring(name.lastIndexOf('-') + 1, name.length() - 4)); return true; }
        catch (NumberFormatException invalid) { return false; }
    }

    private static FileLock readLock(FileChannel channel) throws IOException {
        try {
            var lock = channel.tryLock(0, Long.MAX_VALUE, true);
            if (lock != null) return lock;
        } catch (OverlappingFileLockException ignored) {}
        throw new IOException("source session.lock is already held; stop the server first");
    }

    private static void copyWorld(Path source, Path copy, Path sourceLock) throws IOException {
        Files.walkFileTree(source, new SimpleFileVisitor<Path>() {
            @Override public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) throws IOException {
                if (!dir.equals(source)) Files.createDirectory(copy.resolve(source.relativize(dir)));
                return FileVisitResult.CONTINUE;
            }
            @Override public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                if (file.equals(sourceLock)) return FileVisitResult.CONTINUE;
                if (!attrs.isRegularFile()) throw new IOException("world copy refuses a symlink or special file: " + file);
                try (var in = Files.newInputStream(file, NOFOLLOW_LINKS)) {
                    Files.copy(in, copy.resolve(source.relativize(file)));
                }
                return FileVisitResult.CONTINUE;
            }
        });
    }

    private static void directories(Path path) throws IOException {
        for (Path parent = path; parent != null; parent = parent.getParent())
            if (!directoryPresent(parent)) throw new IOException("directory not found: " + parent);
    }

    private static boolean directoryPresent(Path path) throws IOException {
        var info = attributes(path);
        if (info == null) return false;
        if (!info.isDirectory()) throw new IOException("not a real directory: " + path);
        return true;
    }

    private static BasicFileAttributes requireRegular(Path path) throws IOException {
        var info = attributes(path);
        if (info == null || !info.isRegularFile()) throw new IOException("not a regular file: " + path);
        return info;
    }

    private static BasicFileAttributes attributes(Path path) throws IOException {
        try { return Files.readAttributes(path, BasicFileAttributes.class, NOFOLLOW_LINKS); }
        catch (NoSuchFileException absent) { return null; }
    }

    private static String leaf(Path path) { return path.getFileName() == null ? "" : path.getFileName().toString(); }
    private static boolean overlap(Path a, Path b) { return a.startsWith(b) || b.startsWith(a); }
}
