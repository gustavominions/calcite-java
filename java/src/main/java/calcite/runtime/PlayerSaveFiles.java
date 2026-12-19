package calcite.runtime;

import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.world.HistoricalModernData;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardCopyOption.ATOMIC_MOVE;
import static java.nio.file.StandardCopyOption.REPLACE_EXISTING;
import static java.nio.file.StandardOpenOption.*;

/**
 * Read/write the current-version players/data/<verified UUID>.dat format. Does no networking or
 * data fixing. Call on a storage lane; callers must serialize the load and save of one UUID before
 * letting that player reconnect. The synchronized methods also make one store instance serial.
 */
public final class PlayerSaveFiles {
    public static final int VERSION=MinecraftProtocol.DATA_VERSION;
    private static final int RAW_LIMIT=8<<20,COMPRESSED_LIMIT=RAW_LIMIT+64*1024;
    private static final DateTimeFormatter BACKUP=DateTimeFormatter.ofPattern("uuuu-MM-dd_HH-mm-ss",Locale.ROOT);
    private final Path folder;
    private final Clock time;
    private final boolean readOnly;

    public enum From { CURRENT, PREVIOUS }
    public record Loaded(CompoundTag data,From from,Optional<IOException> currentWarning){}
    public static final class VersionMismatch extends IOException {
        private static final long serialVersionUID=1L;
        public VersionMismatch(int got){super("player data version "+got+" is not supported; expected "+VERSION);}
    }

    public PlayerSaveFiles(Path folder,Clock time)throws IOException {
        this(folder,time,false);
    }
    /** Bootstrap reader: no player folder creation, corruption backup, upgrade or save. */
    public static PlayerSaveFiles readOnly(Path folder)throws IOException {
        return new PlayerSaveFiles(folder,Clock.systemUTC(),true);
    }
    private PlayerSaveFiles(Path folder,Clock time,boolean readOnly)throws IOException {
        this.folder=Objects.requireNonNull(folder).toAbsolutePath().normalize();
        this.time=Objects.requireNonNull(time);this.readOnly=readOnly;
        if(!readOnly)Files.createDirectories(this.folder);
        try {
            if(!Files.readAttributes(this.folder,BasicFileAttributes.class,NOFOLLOW_LINKS).isDirectory())
                throw new IOException("player data folder is not a directory");
        } catch(NoSuchFileException missing) {
            if(!readOnly)throw missing;
        }
    }
    private Path file(UUID player,String suffix){return folder.resolve(Objects.requireNonNull(player)+suffix);}
    private static void regularIfPresent(Path p)throws IOException {
        try {
            if(!Files.readAttributes(p,BasicFileAttributes.class,NOFOLLOW_LINKS).isRegularFile())
                throw new IOException("expected a regular player file: "+p.getFileName());
        }catch(NoSuchFileException absent){}
    }

    /**
     * Fallback to .dat_old after a missing/broken primary; preserve a bounded copy of corruption.
     * A version mismatch is not corruption and cannot silently switch sources or create a new player.
     * If both files exist but cannot be decoded, fail closed instead of overwriting them on exit.
     */
    public synchronized Optional<Loaded> load(UUID player)throws IOException {
        Path primary=file(player,".dat"),old=file(player,".dat_old");
        IOException broken=null;
        regularIfPresent(primary);
        try{return Optional.of(new Loaded(read(primary),From.CURRENT,Optional.empty()));}
        catch(NoSuchFileException missing){}
        catch(VersionMismatch wrong){throw wrong;}
        catch(IOException bad){
            broken=bad;
            if(!readOnly)try{preserve(primary,file(player,"_corrupted_"+BACKUP.format(LocalDateTime.now(time))+".dat"));}
            catch(IOException backupFailed){bad.addSuppressed(backupFailed);}
        }
        regularIfPresent(old);
        try{return Optional.of(new Loaded(read(old),From.PREVIOUS,Optional.ofNullable(broken)));}
        catch(NoSuchFileException absent){if(broken==null)return Optional.empty();broken.addSuppressed(absent);throw broken;}
        catch(IOException unreadable){if(broken!=null)unreadable.addSuppressed(broken);throw unreadable;}
    }

    /** A destination UUID and its validated save bytes, with no filesystem state or permission. */
    public static final class PreparedSave {
        private final UUID player;
        private final byte[] compressed;

        private PreparedSave(UUID player,byte[] compressed) {
            this.player=player;
            this.compressed=compressed;
        }
    }

    /** A fully converted player document and the exact original compressed source. */
    public static final class PreparedMigration {
        private final UUID player;
        private final byte[] source;
        private final CompoundTag data;
        private final PreparedSave replacement;
        private PreparedMigration(UUID player,byte[] source,CompoundTag data,PreparedSave replacement){
            this.player=player;this.source=source;this.data=data;this.replacement=replacement;
        }
        public CompoundTag data(){return data;}
    }

    /** Read and convert only the primary file. No files are changed by preparation. */
    public synchronized PreparedMigration prepareMigration(UUID player)throws IOException {
        var primary=file(player,".dat");
        regularIfPresent(primary);
        byte[] source=storedBytes(primary);
        var document=decodeNamed(source);
        var old=(CompoundTag)document.tag();
        var n=SavedPlayerPosition.number(old.children().get("DataVersion"));
        int version=n==null?-1:n.intValue();
        if(version<4769||version>=VERSION)throw new VersionMismatch(version);
        CompoundTag converted;
        try {
            var fields=new LinkedHashMap<>(HistoricalModernData.player(old,version,VERSION).children());
            fields.put("DataVersion",new IntTag(VERSION));
            converted=new CompoundTag(fields);
        }catch(IllegalArgumentException invalid){throw new IOException("player data conversion failed",invalid);}
        return new PreparedMigration(player,source,converted,prepare(player,converted,document.name()));
    }

    /** Publish under the world lease after admission checks. The previous file becomes .dat_old. */
    public synchronized void publishMigration(PreparedMigration migration,Runnable begins)throws IOException {
        ensureWritable();Objects.requireNonNull(migration);Objects.requireNonNull(begins);
        regularIfPresent(file(migration.player,".dat"));
        checkSaveTargets(migration.replacement);
        if(!Arrays.equals(migration.source,storedBytes(file(migration.player,".dat"))))
            throw new IOException("player source changed before migration publication");
        begins.run();
        publish(migration.replacement);
    }

    /** Validate and encode the exact snapshot before a coupled caller begins any disk writes. */
    public static PreparedSave prepare(UUID player,CompoundTag data)throws IOException {
        return prepare(player,data,"");
    }
    private static PreparedSave prepare(UUID player,CompoundTag data,String rootName)throws IOException {
        Objects.requireNonNull(player);
        requireVersion(Objects.requireNonNull(data));
        byte[] compressed=gzip(data,rootName);
        if(compressed.length>COMPRESSED_LIMIT)throw new IOException("compressed player save exceeds input limit");
        return new PreparedSave(player,compressed);
    }

    public synchronized void save(UUID player,CompoundTag data)throws IOException {
        ensureWritable();
        publish(prepare(player,data));
    }

    /** Refuse invalid destinations without making the directory or publishing anything. */
    public synchronized void checkSaveTargets(PreparedSave ready)throws IOException {
        regularIfPresent(file(ready.player,".dat"));
        regularIfPresent(file(ready.player,".dat_old"));
    }

    /** Publish the already encoded snapshot. The caller still owns its before-image checks. */
    public synchronized void savePrepared(PreparedSave ready)throws IOException {
        ensureWritable();
        publish(Objects.requireNonNull(ready));
    }

    private void ensureWritable()throws IOException {
        if(readOnly)throw new IOException("player saves were opened read-only");
    }

    private void publish(PreparedSave ready)throws IOException {
        UUID player=ready.player;
        Path primary=file(player,".dat"),old=file(player,".dat_old");
        checkSaveTargets(ready);
        var replacement=Files.createTempFile(folder,player+"-",".dat");
        try{
            putAndSync(replacement,ready.compressed);
            // Snapshot the existing primary first, leaving it visible until replacement completes.
            try{preserve(primary,old);}catch(NoSuchFileException fresh){}
            Files.move(replacement,primary,ATOMIC_MOVE,REPLACE_EXISTING);
        }finally{Files.deleteIfExists(replacement);}
    }

    /** Build the current named-root player document without changing unrelated saved fields. */
    public static CompoundTag withPose(CompoundTag prior,String dimension,SavedPlayerPosition.Position p,
                                       SavedPlayerPosition.Rotation r) {
        var fields=new LinkedHashMap<String,Tag>();
        if(prior!=null)fields.putAll(prior.children());
        fields.put("DataVersion",new IntTag(VERSION));
        fields.put("Dimension",new StringTag(SavedPlayerPosition.dimensionId(dimension)));
        fields.put("Pos",new ListTag(6,List.of(
                new DoubleTag(p.x()),new DoubleTag(p.y()),new DoubleTag(p.z()))));
        fields.put("Rotation",new ListTag(5,List.of(new FloatTag(r.yaw()),new FloatTag(r.pitch()))));
        return new CompoundTag(fields);
    }

    private static void requireVersion(CompoundTag c)throws IOException {
        var v=SavedPlayerPosition.number(c.children().get("DataVersion"));
        int version=v==null?-1:v.intValue();
        if(version!=VERSION)throw new VersionMismatch(version);
    }
    private static CompoundTag read(Path f)throws IOException {
        var c=decode(storedBytes(f));
        requireVersion(c);return c;
    }
    private static CompoundTag decode(byte[] stored)throws IOException {
        return (CompoundTag)decodeNamed(stored).tag();
    }
    private static Named decodeNamed(byte[] stored)throws IOException {
        byte[] raw;
        try(var in=new GZIPInputStream(new ByteArrayInputStream(stored))){
            raw=in.readNBytes(RAW_LIMIT+1);
        }
        if(raw.length>RAW_LIMIT)throw new IOException("player NBT exceeds decompression limits");
        var named=NbtCodec.readNamed(raw,NbtCodec.DEFAULT_LIMITS);
        if(!(named.tag() instanceof CompoundTag))
            throw new IOException("player save must be a named-root compound");
        return named;
    }
    private static byte[] storedBytes(Path f)throws IOException{
        try(var in=Files.newInputStream(f,NOFOLLOW_LINKS)){
            byte[] bytes=in.readNBytes(COMPRESSED_LIMIT+1);
            if(bytes.length>COMPRESSED_LIMIT)throw new IOException("compressed player save exceeds input limit");
            return bytes;
        }
    }
    private static byte[] gzip(CompoundTag c,String rootName)throws IOException {
        byte[] raw=NbtCodec.writeNamed(new Named(rootName,c));
        if(raw.length>RAW_LIMIT)throw new IOException("player NBT exceeds serialization limit");
        // Refuse our own writes if their NBT encoding would not load through the bounded read path.
        NbtCodec.readNamed(raw,NbtCodec.DEFAULT_LIMITS);
        var sink=new ByteArrayOutputStream();
        try(var out=new GZIPOutputStream(sink)){out.write(raw);}
        return sink.toByteArray();
    }
    private void preserve(Path current,Path to)throws IOException {
        regularIfPresent(current);regularIfPresent(to);
        byte[] bytes=storedBytes(current);
        var stamp=Files.getLastModifiedTime(current,NOFOLLOW_LINKS);
        var tmp=Files.createTempFile(folder,"player-prev-",".dat");
        try{
            putAndSync(tmp,bytes);
            Files.setLastModifiedTime(tmp,stamp);
            Files.move(tmp,to,ATOMIC_MOVE,REPLACE_EXISTING);
        }finally{Files.deleteIfExists(tmp);}
    }
    private static void putAndSync(Path p,byte[] bytes)throws IOException {
        try(var f=FileChannel.open(p,WRITE,TRUNCATE_EXISTING,NOFOLLOW_LINKS)){
            var b=ByteBuffer.wrap(bytes);while(b.hasRemaining())f.write(b);
            f.force(true);
        }
    }
}
