package calcite.plugin;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.jar.*;

/** Actual fixed trusted local host copy lifecycle, with the installed SQLite
 * driver (Python's sqlite3 for the fixture only). No production backend or
 * guest API is selected by this test. A paused real online backup keeps its
 * connection and partial file open until the host requests cancellation. */
public final class PluginDatabaseBackupShutdownTest {
    public static final class BackupPlugin implements CalcitePlugin {
        public void onLoad(PluginContext ignored){}
    }
    private static final String CREATE="""
            import sqlite3,sys
            db=sqlite3.connect(sys.argv[1])
            db.executescript('CREATE TABLE rows(id INTEGER PRIMARY KEY,payload BLOB); WITH RECURSIVE n(i) AS(VALUES(1) UNION ALL SELECT i+1 FROM n WHERE i<256) INSERT INTO rows SELECT i,zeroblob(4096) FROM n;')
            db.commit();db.close()
            """;
    private static final String VERIFY="""
            import sqlite3,sys,pathlib
            db=sqlite3.connect(pathlib.Path(sys.argv[1]).as_uri()+'?mode=ro',uri=True)
            print(db.execute('PRAGMA quick_check').fetchone()[0],*db.execute('SELECT count(*),sum(length(payload)) FROM rows').fetchone())
            db.close()
            """;
    private static final String COPY="""
            import sqlite3,sys,pathlib
            src=sqlite3.connect(pathlib.Path(sys.argv[1]).as_uri()+'?mode=ro',uri=True)
            dst=sqlite3.connect(sys.argv[2])
            paused=sys.argv[3]=='true'
            def progress(status,remaining,total):
                global paused
                if paused and remaining>0:
                    paused=False
                    print('READY',flush=True)
                    if sys.stdin.readline().strip()=='stop': raise InterruptedError('owner stopped')
            try:
                src.backup(dst,pages=8,progress=progress)
            except InterruptedError:
                sys.exit(2)
            finally:
                dst.close();src.close()
            """;
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static String command(String code,Path path)throws Exception{
        var child=new ProcessBuilder("python3","-c",code,path.toString()).redirectErrorStream(true).start();
        try{
            if(!child.waitFor(10,TimeUnit.SECONDS))throw new IOException("SQLite fixture timeout");
            String out=new String(child.getInputStream().readAllBytes(),StandardCharsets.UTF_8).trim();
            if(child.exitValue()!=0)throw new IOException(out);
            return out;
        }finally{if(child.isAlive())child.destroyForcibly().waitFor();}
    }
    private static Path jar(Path root)throws IOException{
        var target=root.resolve("ridge.jar");var manifest=new Manifest();var attrs=manifest.getMainAttributes();
        attrs.put(Attributes.Name.MANIFEST_VERSION,"1.0");
        attrs.putValue("Calcite-Java-SPI","1");attrs.putValue("Calcite-Plugin-Id","ridge");attrs.putValue("Calcite-Plugin-Version","1.0.0");
        try(var out=new JarOutputStream(Files.newOutputStream(target),manifest)){
            String key=BackupPlugin.class.getName().replace('.','/')+".class";
            out.putNextEntry(new JarEntry(key));
            try(var in=BackupPlugin.class.getClassLoader().getResourceAsStream(key)){Objects.requireNonNull(in).transferTo(out);}
            out.closeEntry();out.putNextEntry(new JarEntry("META-INF/services/calcite.plugin.CalcitePlugin"));
            out.write((BackupPlugin.class.getName()+"\n").getBytes(StandardCharsets.UTF_8));out.closeEntry();
        }return target;
    }
    private static void copy(PluginSqliteBackupEngine.Request request,CountDownLatch entered,CountDownLatch noticed,
            CountDownLatch release,boolean obstruct)throws IOException{
        var child=new ProcessBuilder("python3","-c",COPY,request.source().toString(),request.destination().toString(),
                Boolean.toString(entered!=null)).redirectErrorStream(true).start();
        try{
            if(entered!=null){
                var output=new BufferedReader(new InputStreamReader(child.getInputStream(),StandardCharsets.UTF_8));
                if(!"READY".equals(output.readLine()))throw new IOException("actual SQLite online backup did not pause");
                if(obstruct)Files.write(request.destination().resolveSibling("foreign"),new byte[]{3,1,4});
                entered.countDown();
                long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(10);
                while(!request.cancelled().getAsBoolean()&&System.nanoTime()-deadline<0)Thread.sleep(1);
                check(request.cancelled().getAsBoolean(),"shutdown did not reach actual SQLite owner");
                noticed.countDown();
                if(!release.await(10,TimeUnit.SECONDS))throw new IOException("SQLite shutdown fixture not released");
                // The real native SQLite copy and its source/destination
                // handles are still live until this explicit cancellation.
                try(var in=child.getOutputStream()){in.write("stop\n".getBytes(StandardCharsets.UTF_8));}
            }
            if(!child.waitFor(10,TimeUnit.SECONDS))throw new IOException("SQLite backend did not close");
            if(entered!=null){
                check(child.exitValue()==2,"wrong SQLite cancellation completion");
                throw new InterruptedIOException("actual SQLite copy stopped");
            }
            if(child.exitValue()!=0)throw new IOException(new String(child.getInputStream().readAllBytes(),StandardCharsets.UTF_8));
        }catch(InterruptedException e){Thread.currentThread().interrupt();throw new InterruptedIOException("SQLite owner interrupted");}
        finally{
            if(child.isAlive()){
                child.destroyForcibly();
                try{child.waitFor();}catch(InterruptedException e){Thread.currentThread().interrupt();}
            }
        }
    }
    private static void failure(Future<?> future,String reason)throws Exception{
        try{future.get(5,TimeUnit.SECONDS);throw new AssertionError("expected "+reason);}
        catch(ExecutionException failed){check(failed.getCause() instanceof IOException&&failed.getCause().getMessage().contains(reason),failed.toString());}
    }
    private static void run(Path root,Path artifact,boolean obstruct)throws Exception{
        var data=Files.createDirectory(root.resolve(obstruct?"obstructed":"healthy"));
        var owned=data.resolve("ridge");
        try(var host=new PluginHost(data,Set.of("ridge"));var workers=Executors.newFixedThreadPool(3)){
            host.loadTrusted(artifact);
            var database=owned.resolve("plugin.sqlite");command(CREATE,database);
            byte[] original=Files.readAllBytes(database);
            Path done=host.backupDatabase("ridge","done",request->{
                try{host.close();throw new AssertionError("backup released its own host");}
                catch(IOException expected){check(expected.getMessage().contains("held database backup"),expected.toString());}
                copy(request,null,null,null,false);
            });
            check("ok 256 1048576".equals(command(VERIFY,done)),"actual closed SQLite copy");
            var entered=new CountDownLatch(1);var stopped=new CountDownLatch(1);var release=new CountDownLatch(1);
            var backup=workers.submit(()->host.backupDatabase("ridge","stopping",request->copy(request,entered,stopped,release,obstruct)));
            Future<?> closer=null,second=null;
            try{
                check(entered.await(10,TimeUnit.SECONDS),"actual SQLite copy did not enter");
                // A caller interruption must not release the host before
                // the physical backup's terminal cleanup.
                closer=workers.submit(()->{
                    Thread.currentThread().interrupt();
                    try{host.close();return null;}
                    finally{check(Thread.currentThread().isInterrupted(),"shutdown lost caller interrupt");Thread.interrupted();}
                });
                check(stopped.await(5,TimeUnit.SECONDS),"backup did not observe shutdown");
                var secondThread=new java.util.concurrent.atomic.AtomicReference<Thread>();
                second=workers.submit(()->{secondThread.set(Thread.currentThread());host.close();return null;});
                long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(5);
                while((secondThread.get()==null||secondThread.get().getState()!=Thread.State.WAITING)&&System.nanoTime()-deadline<0)
                    Thread.sleep(1);
                check(secondThread.get()!=null&&secondThread.get().getState()==Thread.State.WAITING
                        &&!closer.isDone()&&!second.isDone(),"early success while SQLite connection still held");
                try(var names=Files.list(owned.resolve("backups"))){
                    check(names.anyMatch(p->p.getFileName().toString().startsWith(".sqlite-pending-")),"actual partial stage was not retained while worker held");
                }
                try{host.backupDatabase("ridge","late",request->{throw new AssertionError("late backup entered");});
                    throw new AssertionError("new copy admitted during stop");}
                catch(IllegalStateException expected){}
            }finally{release.countDown();}
            if(obstruct){
                failure(backup,"cleanup failed");failure(closer,"cleanup failed");failure(second,"cleanup failed");
                try(var names=Files.list(owned.resolve("backups"))){
                    var left=names.filter(p->p.getFileName().toString().startsWith(".sqlite-pending-")).findFirst().orElseThrow();
                    check(Arrays.equals(Files.readAllBytes(left.resolve("foreign")),new byte[]{3,1,4})&&!Files.exists(left.resolve("plugin.sqlite")),"cleanup deleted foreign content or left known partial");
                }
            }else{
                failure(backup,"stopped");closer.get(5,TimeUnit.SECONDS);second.get(5,TimeUnit.SECONDS);
                try(var names=Files.list(owned.resolve("backups"))){check(names.toList().equals(List.of(done.getParent())),"terminal stop leaked temporary image");}
            }
            check(Arrays.equals(original,Files.readAllBytes(database))&&"ok 256 1048576".equals(command(VERIFY,database)),"physical source changed");
            check(Files.notExists(owned.resolve("backups/stopping"))&&Files.notExists(owned.resolve("backups/late")),"unexpected backup published");
        }
    }
    public static void main(String[] args)throws Exception{
        if(System.getProperty("os.name","").startsWith("Windows")){calcite.test.StandaloneSkip.missing("local SQLite directory fence fixture");return;}
        try{
            var p=new ProcessBuilder("python3","-c","import sqlite3").start();
            if(!p.waitFor(5,TimeUnit.SECONDS)||p.exitValue()!=0){if(p.isAlive())p.destroyForcibly();calcite.test.StandaloneSkip.missing("python3 sqlite3 fixture");return;}
        }catch(IOException unavailable){calcite.test.StandaloneSkip.missing("python3 sqlite3 fixture");return;}
        var root=Files.createTempDirectory("local-sqlite-stop");
        try{var jar=jar(root);run(root,jar,false);run(root,jar,true);}
        finally{try(var files=Files.walk(root)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
        System.out.println("actual SQLite 256-row source and completed copy, two held physical cancellation cuts, interrupted and concurrent host close waits, foreign cleanup refusal leaves no known partial image");
    }
}
