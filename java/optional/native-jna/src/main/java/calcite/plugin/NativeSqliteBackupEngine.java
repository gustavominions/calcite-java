package calcite.plugin;

import com.sun.jna.Library;
import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.ptr.PointerByReference;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.nio.file.Path;
import java.util.Objects;
import java.util.function.BooleanSupplier;

/** Optional SQLite online backup bridge. No arbitrary statements are exported. */
public final class NativeSqliteBackupEngine implements PluginSqliteBackupEngine {
    private static final int OK=0,BUSY=5,LOCKED=6,ROW=100,DONE=101;
    private static final int NOFOLLOW=0x01000000,READONLY=1,READWRITE=2;
    private static final int PAGES=64,MOST_RESTARTS=3;
    private static final long TURN_NS=2_000_000L,HELD_NS=2_000_000_000L;
    private interface SQLite extends Library {
        int sqlite3_open_v2(String name,PointerByReference db,int flags,Pointer vfs);
        int sqlite3_close_v2(Pointer db);
        String sqlite3_errmsg(Pointer db);
        Pointer sqlite3_backup_init(Pointer destination,String target,Pointer source,String given);
        int sqlite3_backup_step(Pointer backup,int pages);
        int sqlite3_backup_remaining(Pointer backup);
        int sqlite3_backup_pagecount(Pointer backup);
        int sqlite3_backup_finish(Pointer backup);
        int sqlite3_prepare_v2(Pointer db,String sql,int bytes,PointerByReference statement,Pointer tail);
        int sqlite3_step(Pointer statement);
        String sqlite3_column_text(Pointer statement,int column);
        int sqlite3_finalize(Pointer statement);
    }
    private final SQLite sql;
    private final Runnable onStep;
    public NativeSqliteBackupEngine()throws IOException{this(()->{});}
    NativeSqliteBackupEngine(Runnable onStep)throws IOException{
        this.onStep=Objects.requireNonNull(onStep);
        if(System.getProperty("os.name","").toLowerCase(java.util.Locale.ROOT).startsWith("windows"))
            throw new IOException("SQLite NOFOLLOW backup is not enabled on Windows");
        try{sql=Native.load("sqlite3",SQLite.class);}
        catch(LinkageError|RuntimeException unavailable){throw new IOException("local SQLite library unavailable",unavailable);}
    }
    @Override public void copy(PluginSqliteBackupEngine.Request request)throws IOException{
        Objects.requireNonNull(request);
        var stop=request.cancelled();
        try(var src=open(request.source(),READONLY);var dst=open(request.destination(),READWRITE)){
            var backup=sql.sqlite3_backup_init(dst.db,"main",src.db,"main");
            if(backup==null)throw error(dst.db,"begin SQLite backup");
            IOException problem=null;
            try{
                int prior=0,restarts=0,holds=0;
                long held=0,turn=System.nanoTime();
                for(;;){
                    cancelled(stop);
                    int rc=sql.sqlite3_backup_step(backup,restarts>MOST_RESTARTS?-1:PAGES);
                    if(rc==DONE)break;
                    if(rc==OK){
                        int copied=sql.sqlite3_backup_pagecount(backup)-sql.sqlite3_backup_remaining(backup);
                        if(copied<=prior&&prior>0)restarts++;
                        prior=copied;held=0;holds=0;
                        onStep.run();
                        if(System.nanoTime()-turn>=TURN_NS){Thread.yield();turn=System.nanoTime();}
                    }else if(rc==BUSY||rc==LOCKED){
                        long now=System.nanoTime();
                        if(held==0)held=now;
                        if(now-held>=HELD_NS){held=now;if(++holds>=5)throw error(dst.db,"SQLite database remained locked");}
                        try{Thread.sleep(2);}catch(InterruptedException stopped){Thread.currentThread().interrupt();throw new InterruptedIOException("SQLite backup interrupted");}
                    }else throw error(dst.db,"step SQLite backup "+rc);
                }
            }catch(IOException stopped){problem=stopped;throw stopped;}
            finally{
                int rc=sql.sqlite3_backup_finish(backup);
                if(rc!=OK){
                    var failed=error(dst.db,"finish SQLite backup "+rc);
                    if(problem!=null)problem.addSuppressed(failed);else throw failed;
                }
            }
            cancelled(stop);
            // A closed complete destination is independently checked, not just
            // assumed healthy from the last sqlite3_backup_step result.
            quickCheck(dst.db);
        }
    }
    private void quickCheck(Pointer db)throws IOException{
        var statement=new PointerByReference();
        if(sql.sqlite3_prepare_v2(db,"PRAGMA quick_check",-1,statement,null)!=OK)
            throw error(db,"prepare SQLite integrity check");
        var s=statement.getValue();
        try{
            if(sql.sqlite3_step(s)!=ROW||!"ok".equals(sql.sqlite3_column_text(s,0))||sql.sqlite3_step(s)!=DONE)
                throw new IOException("SQLite backup failed quick_check");
        }finally{if(sql.sqlite3_finalize(s)!=OK)throw error(db,"finish SQLite integrity check");}
    }
    private Connection open(Path path,int flags)throws IOException{
        var ref=new PointerByReference();
        int rc=sql.sqlite3_open_v2(path.toAbsolutePath().toString(),ref,flags|NOFOLLOW,null);
        var ptr=ref.getValue();
        if(rc!=OK){
            IOException failed=error(ptr,"open SQLite backup endpoint "+rc);
            if(ptr!=null)sql.sqlite3_close_v2(ptr);
            throw failed;
        }
        return new Connection(ptr);
    }
    private final class Connection implements AutoCloseable{
        final Pointer db;
        Connection(Pointer db){this.db=db;}
        @Override public void close()throws IOException{
            if(sql.sqlite3_close_v2(db)!=OK)throw new IOException("close SQLite backup endpoint failed");
        }
    }
    private IOException error(Pointer db,String action){
        return new IOException(action+(db==null?"":": "+sql.sqlite3_errmsg(db)));
    }
    private static void cancelled(BooleanSupplier stop)throws IOException{
        if(stop.getAsBoolean()||Thread.currentThread().isInterrupted())throw new InterruptedIOException("SQLite backup stopped");
    }
}
