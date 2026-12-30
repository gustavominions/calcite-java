package calcite.plugin;

import com.sun.jna.*;
import com.sun.jna.ptr.PointerByReference;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.jar.*;

/** Native SQLite engine, actual trusted plugin owner and a concurrent WAL writer. */
public final class NativeSqliteBackupTest {
    private interface SqlFixture extends Library {
        int sqlite3_open_v2(String name,PointerByReference db,int flags,Pointer vfs);
        int sqlite3_close_v2(Pointer db);
        String sqlite3_errmsg(Pointer db);
        int sqlite3_exec(Pointer db,String sql,Pointer cb,Pointer arg,Pointer err);
        int sqlite3_prepare_v2(Pointer db,String sql,int bytes,PointerByReference stmt,Pointer tail);
        int sqlite3_step(Pointer stmt);
        long sqlite3_column_int64(Pointer stmt,int col);
        int sqlite3_finalize(Pointer stmt);
    }
    private static final class DB implements AutoCloseable{
        final SqlFixture sql;final Pointer db;
        DB(SqlFixture sql,Path path,int flags)throws IOException{
            this.sql=sql;var ref=new PointerByReference();
            if(sql.sqlite3_open_v2(path.toString(),ref,flags,null)!=0)throw new IOException("SQLite fixture open failed");
            db=ref.getValue();
        }
        void exec(String fixed)throws IOException{if(sql.sqlite3_exec(db,fixed,null,null,null)!=0)throw new IOException(sql.sqlite3_errmsg(db));}
        long scalar(String fixed)throws IOException{
            var ref=new PointerByReference();
            if(sql.sqlite3_prepare_v2(db,fixed,-1,ref,null)!=0)throw new IOException(sql.sqlite3_errmsg(db));
            var query=ref.getValue();
            try{if(sql.sqlite3_step(query)!=100)throw new IOException(sql.sqlite3_errmsg(db));return sql.sqlite3_column_int64(query,0);}
            finally{sql.sqlite3_finalize(query);}
        }
        @Override public void close(){sql.sqlite3_close_v2(db);}
    }
    public static void main(String[] args)throws Exception{
        var sql=Native.load("sqlite3",SqlFixture.class);
        Path root=Files.createTempDirectory("calcite-sqlite-backup");
        Path store=root.resolve("plugin-data"),owned=store.resolve("ridge"),database=owned.resolve("plugin.sqlite");
        try(var host=new PluginHost(store,Set.of("ridge"));var workers=Executors.newFixedThreadPool(2)){
            host.loadTrusted(jar(root));
            try(var first=new DB(sql,database,6)){
                first.exec("PRAGMA journal_mode=WAL; PRAGMA wal_autocheckpoint=0; CREATE TABLE rows(id INTEGER PRIMARY KEY, payload BLOB);"
                        +"WITH RECURSIVE n(i) AS(VALUES(1) UNION ALL SELECT i+1 FROM n WHERE i<256) INSERT INTO rows SELECT i,zeroblob(4096) FROM n;");
                var entered=new CountDownLatch(1);var written=new CountDownLatch(1);
                var writer=workers.submit(()->{
                    try(var live=new DB(sql,database,2)){
                        if(!entered.await(5,TimeUnit.SECONDS))throw new IOException("backup did not yield first pages");
                        live.exec("BEGIN; INSERT INTO rows VALUES(257,zeroblob(4096)),(258,zeroblob(4096)); COMMIT;");
                        live.exec("BEGIN; INSERT INTO rows VALUES(9999,zeroblob(4096)); ROLLBACK;");
                    }finally{written.countDown();}
                    return null;
                });
                var observed=new java.util.concurrent.atomic.AtomicBoolean();
                var engine=new NativeSqliteBackupEngine(()->{
                    if(observed.compareAndSet(false,true)){
                        entered.countDown();
                        try{if(!written.await(5,TimeUnit.SECONDS))throw new AssertionError("concurrent writer stalled");}
                        catch(InterruptedException interrupted){Thread.currentThread().interrupt();throw new AssertionError(interrupted);}
                    }
                });
                Path backup=host.backupDatabase("ridge","snapshot",engine);
                writer.get(5,TimeUnit.SECONDS);
                check(observed.get()&&backup.equals(owned.resolve("backups/snapshot/plugin.sqlite")),"wrong owned destination");
                try(var copy=new DB(sql,backup,1)){
                    check(copy.scalar("SELECT count(*) FROM rows")==258,"incomplete backup");
                    check(copy.scalar("SELECT max(id) FROM rows")==258,"rollback leaked into backup");
                    check(copy.scalar("SELECT sum(length(payload)) FROM rows")==258L*4096,"page content differs");
                }
                check(first.scalar("SELECT count(*) FROM rows")==258,"source changed by backup");
                refused(()->host.backupDatabase("ridge","snapshot",engine));
                refused(()->host.backupDatabase("ridge","../outside",engine));
                refused(()->host.backupDatabase("other","snapshot",engine));

                // Stop the trusted host during a second live page copy: no
                // destination directory or partially copied database escapes.
                var copyEntered=new CountDownLatch(1);var release=new CountDownLatch(1);
                var stoppedEngine=new NativeSqliteBackupEngine(()->{
                    copyEntered.countDown();
                    try{if(!release.await(5,TimeUnit.SECONDS))throw new AssertionError("stop fixture was not released");}
                    catch(InterruptedException e){Thread.currentThread().interrupt();throw new AssertionError(e);}
                });
                var live=host.localOwner("ridge");
                var stopped=workers.submit(()->host.backupDatabase("ridge","stopped",stoppedEngine));
                Future<?> closing=null;
                try{
                    check(copyEntered.await(5,TimeUnit.SECONDS),"second copy did not start");
                    closing=workers.submit(()->{host.close();return null;});
                    long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(5);
                    while(live.getAsBoolean()&&System.nanoTime()-deadline<0)Thread.sleep(1);
                    check(!live.getAsBoolean()&&!closing.isDone(),"host returned before the real SQLite backup closed");
                }finally{release.countDown();}
                try{stopped.get(5,TimeUnit.SECONDS);throw new AssertionError("stopped backup published");}
                catch(ExecutionException failure){check(failure.getCause() instanceof IOException,"wrong failure");}
                closing.get(5,TimeUnit.SECONDS);
                try(var files=Files.list(owned.resolve("backups"))){check(files.toList().equals(List.of(backup.getParent())),"partial output leaked");}
            }
            System.out.println("ok");
        }finally{try(var files=Files.walk(root)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
    private static Path jar(Path root)throws IOException{
        Path target=root.resolve("ridge.jar");var manifest=new Manifest();var attrs=manifest.getMainAttributes();
        attrs.put(Attributes.Name.MANIFEST_VERSION,"1.0");attrs.putValue("Calcite-Java-SPI","1");
        attrs.putValue("Calcite-Plugin-Id","ridge");attrs.putValue("Calcite-Plugin-Version","1.0.0");
        attrs.putValue("Calcite-Capabilities","persistence");
        try(var out=new JarOutputStream(Files.newOutputStream(target),manifest)){
            String key="fixture/sqlite/BackupPlugin.class";
            out.putNextEntry(new JarEntry(key));
            try(var in=NativeSqliteBackupTest.class.getResourceAsStream("/"+key)){Objects.requireNonNull(in).transferTo(out);}
            out.closeEntry();out.putNextEntry(new JarEntry("META-INF/services/calcite.plugin.CalcitePlugin"));
            out.write("fixture.sqlite.BackupPlugin\n".getBytes(java.nio.charset.StandardCharsets.UTF_8));out.closeEntry();
        }
        return target;
    }
    @FunctionalInterface private interface Action{void run()throws Exception;}
    private static void refused(Action action)throws Exception{try{action.run();throw new AssertionError("accepted invalid backup");}catch(IOException expected){}}
    private static void check(boolean ok,String detail){if(!ok)throw new AssertionError(detail);}
}
