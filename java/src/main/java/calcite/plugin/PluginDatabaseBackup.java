package calcite.plugin;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** Exact local trusted owner's new SQLite snapshot, not a generic filesystem copier. */
final class PluginDatabaseBackup {
    private PluginDatabaseBackup(){}
    static final class CleanupFailure extends IOException{
        CleanupFailure(Throwable cause){super("owned plugin database backup cleanup failed",cause);}
    }
    @FunctionalInterface interface Publish {void run(Checked action)throws IOException;}
    @FunctionalInterface interface Checked {void run()throws IOException;}
    static void checkName(String name)throws IOException{
        if(name==null||!name.matches("[a-z0-9][a-z0-9_-]{0,63}"))throw new IOException("invalid plugin backup name");
    }
    static Object directory(Path p)throws IOException{
        var attrs=Files.readAttributes(p,BasicFileAttributes.class,NOFOLLOW_LINKS);
        if(!attrs.isDirectory()||attrs.fileKey()==null)throw new IOException("plugin backup requires a physical directory identity");
        return attrs.fileKey();
    }
    static Object source(Path p)throws IOException{
        var attrs=Files.readAttributes(p,BasicFileAttributes.class,NOFOLLOW_LINKS);
        if(!attrs.isRegularFile()||attrs.fileKey()==null)throw new IOException("invalid plugin database identity");
        for(String suffix:java.util.List.of("-wal","-journal","-shm")){
            Path side=p.resolveSibling(p.getFileName()+suffix);
            try{
                if(!Files.readAttributes(side,BasicFileAttributes.class,NOFOLLOW_LINKS).isRegularFile())
                    throw new IOException("invalid plugin database sidecar");
            }catch(NoSuchFileException absent){}
        }
        return attrs.fileKey();
    }
    static Path copy(Path owner,String name,PluginSqliteBackupEngine engine,BooleanSupplier cancelled,Publish publish)throws IOException{
        checkName(name);
        // Resolve exactly the files owned by this plugin; no arbitrary file parameter.
        for(Path p=owner;p!=null;p=p.getParent())directory(p);
        var ownerKey=directory(owner);
        Path database=owner.resolve("plugin.sqlite");
        var identity=source(database);
        cancelled(cancelled);
        Path backups=owner.resolve("backups");
        try{Files.createDirectory(backups);}
        catch(FileAlreadyExistsException exists){}
        var backupsKey=directory(backups);
        PluginRecordTombstone.forceDirectory(owner);
        Path target=backups.resolve(name);
        if(!Files.notExists(target,NOFOLLOW_LINKS))throw new IOException("plugin backup already exists");
        Path stage=Files.createTempDirectory(backups,".sqlite-pending-");
        var stageKey=directory(stage);
        Path image=stage.resolve("plugin.sqlite");
        boolean published=false;
        Throwable original=null;
        try{
            Files.createFile(image);
            cancelled(cancelled);
            engine.copy(new PluginSqliteBackupEngine.Request(database,image,cancelled));
            cancelled(cancelled);
            if(!Files.isRegularFile(image,NOFOLLOW_LINKS)||Files.size(image)==0)
                throw new IOException("SQLite backup did not produce a database");
            // The closed SQLite destination must be a single self-contained image.
            try(var entries=Files.list(stage)){
                if(!entries.toList().equals(java.util.List.of(image)))throw new IOException("SQLite backup retained sidecars");
            }
            PluginRecordTombstone.forceFile(image);
            PluginRecordTombstone.forceDirectory(stage);
            publish.run(()->{
                cancelled(cancelled);
                if(!Objects.equals(ownerKey,directory(owner))||!Objects.equals(backupsKey,directory(backups))
                        ||!Objects.equals(identity,source(database))||!Objects.equals(stageKey,directory(stage))
                        ||!Files.notExists(target,NOFOLLOW_LINKS))
                    throw new IOException("plugin database or backup destination changed");
                Files.move(stage,target,StandardCopyOption.ATOMIC_MOVE);
                PluginRecordTombstone.forceDirectory(backups);
            });
            published=true;
            return target.resolve("plugin.sqlite");
        }catch(IOException|RuntimeException|Error failure){original=failure;throw failure;}
        finally{
            if(!published)try{
                if(!Files.notExists(stage,NOFOLLOW_LINKS)){
                    // Never clean through a substituted name or delete
                    // arbitrary files introduced into the owned directory.
                    if(!Objects.equals(ownerKey,directory(owner))||!Objects.equals(backupsKey,directory(backups))
                            ||!Objects.equals(stageKey,directory(stage)))
                        throw new IOException("plugin backup stage physical owner changed");
                    for(String suffix:java.util.List.of("-journal","-wal","-shm",""))
                        Files.deleteIfExists(stage.resolve("plugin.sqlite"+suffix));
                    Files.delete(stage);
                    if(!Objects.equals(backupsKey,directory(backups)))
                        throw new IOException("plugin backup directory changed during cleanup");
                    PluginRecordTombstone.forceDirectory(backups);
                }
            }catch(IOException|RuntimeException failure){
                var cleanup=new CleanupFailure(failure);
                if(original!=null)cleanup.addSuppressed(original);
                throw cleanup;
            }
        }
    }
    private static void cancelled(BooleanSupplier cancelled)throws IOException{
        if(cancelled.getAsBoolean()||Thread.currentThread().isInterrupted())
            throw new InterruptedIOException("plugin database backup stopped");
    }
}
