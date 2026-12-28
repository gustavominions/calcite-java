package calcite.plugin;

import com.sun.jna.*;
import com.sun.jna.ptr.PointerByReference;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.jar.*;

/** Actual SQLite CPU/sleep distinction and existing trusted ServiceLoader owner. */
public final class NativeSqliteQueryTest {
    public static final class Provider implements CalcitePlugin {
        public void onLoad(PluginContext context){}
    }
    private interface SQLiteFixture extends Library {
        int sqlite3_open_v2(String path,PointerByReference db,int flags,Pointer vfs);
        int sqlite3_exec(Pointer db,String sql,Pointer callback,Pointer arg,Pointer error);
        int sqlite3_close_v2(Pointer db);
    }
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    public static void main(String[] args)throws Exception{
        Path root=Files.createTempDirectory("calcite-local-sql");
        var sqlite=Native.load("sqlite3",SQLiteFixture.class);
        try(var host=new PluginHost(root.resolve("plugin-data"),Set.of("reader"))){
            var jar=jar(root);host.loadTrusted(jar);
            Path database=root.resolve("plugin-data/reader/plugin.sqlite");
            var ref=new PointerByReference();
            check(sqlite.sqlite3_open_v2(database.toString(),ref,6,null)==0,"local fixture create");
            var db=ref.getValue();
            try{
                check(sqlite.sqlite3_exec(db,"PRAGMA journal_mode=WAL; CREATE TABLE sample(id INTEGER, name TEXT, body BLOB);"
                    +"INSERT INTO sample VALUES(7,'sample',x'00ff'),(8,'other',x'01');",null,null,null)==0,"physical source");
                var regular=new NativeSqliteQueryEngine();
                var row=host.queryDatabase("reader","SELECT id,name,body,2.5,NULL FROM sample WHERE id=?",
                        List.of(new PluginSqliteQueryEngine.Int(7)),4096,regular).get(5,TimeUnit.SECONDS).rows().getFirst();
                check(row.get(0).equals(new PluginSqliteQueryEngine.Int(7))&&row.get(1).equals(new PluginSqliteQueryEngine.Text("sample"))
                        &&Arrays.equals(((PluginSqliteQueryEngine.Blob)row.get(2)).value(),new byte[]{0,-1})
                        &&row.get(3).equals(new PluginSqliteQueryEngine.Real(2.5))&&row.get(4).equals(new PluginSqliteQueryEngine.Null()),"typed exact read");
                // Native's result accounting is 64 envelope + 5/row + 20/cell + MUTF8/blob.
                var nul=host.queryDatabase("reader","SELECT char(0)",List.of(),91,regular).get().rows().getFirst().getFirst();
                check(nul.equals(new PluginSqliteQueryEngine.Text("\0")),"MUTF8 NUL");
                failed(host.queryDatabase("reader","SELECT char(0)",List.of(),90,regular),"result byte limit");
                check(host.queryDatabase("reader","SELECT cast(x'ff' AS TEXT),char(65533),char(128578)",List.of(),140,regular)
                        .get().rows().getFirst().equals(List.of(new PluginSqliteQueryEngine.Text(""),
                                new PluginSqliteQueryEngine.Text("\ufffd"),new PluginSqliteQueryEngine.Text("\ud83d\ude42"))),"malformed UTF8 differs from genuine replacement");
                failed(host.queryDatabase("reader","SELECT replace(hex(zeroblob(22000)),'00',char(128578))",List.of(),200000,regular),"SQL text too long for NBT");
                failed(host.queryDatabase("reader","WITH RECURSIVE n(i) AS(VALUES(1) UNION ALL SELECT i+1 FROM n WHERE i<32769) SELECT i,i FROM n",List.of(),4000000,regular),"result cell limit");
                // The actual cached connection opens once for repeated query operations and closes on
                // the old source's unload, on the same worker. Future continuations cannot stall it.
                var opens=new java.util.concurrent.atomic.AtomicInteger();var closes=new java.util.concurrent.atomic.AtomicInteger();
                var closedConnection=new CountDownLatch(1);var firstStep=new CountDownLatch(1);
                PluginSqliteQueryEngine tracked=new PluginSqliteQueryEngine(){
                    public Result query(Request request)throws IOException{throw new AssertionError("not a worker session");}
                    public Session openSession(Request first)throws IOException{
                        var thread=Thread.currentThread();var connection=regular.openSession(first);opens.incrementAndGet();
                        return new Session(){
                            public Result query(Request request)throws IOException{
                                check(Thread.currentThread()==thread,"same worker");
                                if(request.statement().equals("SELECT 1"))try{check(firstStep.await(2,TimeUnit.SECONDS),"first step release");}
                                catch(InterruptedException stop){throw new InterruptedIOException("first step interrupted");}
                                return connection.query(request);
                            }
                            public void close()throws IOException{check(Thread.currentThread()==thread,"worker-only close");connection.close();closes.incrementAndGet();closedConnection.countDown();}
                        };
                    }
                };
                var futureGate=new CountDownLatch(1);var futureEntered=new CountDownLatch(1);
                var first=host.queryDatabase("reader","SELECT 1",List.of(),4096,tracked);
                var continuation=first.thenRunAsync(()->{
                    futureEntered.countDown();try{check(futureGate.await(3,TimeUnit.SECONDS),"future not released");}
                    catch(InterruptedException stop){throw new AssertionError(stop);}
                },Runnable::run);
                firstStep.countDown();
                check(futureEntered.await(2,TimeUnit.SECONDS),"future continuation entered");
                check(host.queryDatabase("reader","SELECT 2",List.of(),4096,tracked).get(2,TimeUnit.SECONDS).rows().getFirst().getFirst()
                        .equals(new PluginSqliteQueryEngine.Int(2)),"continuation did not stall shared SQL lane");
                futureGate.countDown();continuation.get(2,TimeUnit.SECONDS);
                check(opens.get()==1&&closes.get()==0,"one physical connection per owner");
                host.unload("reader",false);
                check(closedConnection.await(2,TimeUnit.SECONDS)&&closes.get()==1,"idle native session retires on unload");
                host.loadTrusted(jar);
                check(host.queryDatabase("reader","SELECT count(*) FROM sample",List.of(),4096,tracked).get().rows().getFirst().getFirst()
                        .equals(new PluginSqliteQueryEngine.Int(2))&&opens.get()==2,"new incarnation opens its own exact database");
                // Stall the actual worker for >500ms before its first SQLite VM step;
                // a busy machine is not a CPU budget violation, and owner tick is independent.
                var entered=new CountDownLatch(1);var release=new CountDownLatch(1);
                var elapsed=new long[1];
                var held=new NativeSqliteQueryEngine(()->{
                    entered.countDown();long start=System.nanoTime();
                    try{check(release.await(2,TimeUnit.SECONDS),"owner tick blocked by SQL");Thread.sleep(740);}
                    catch(InterruptedException e){Thread.currentThread().interrupt();throw new AssertionError(e);}
                    elapsed[0]=System.nanoTime()-start;
                });
                var waiting=host.queryDatabase("reader","SELECT count(*) FROM sample",List.of(),4096,held);
                if(!entered.await(2,TimeUnit.SECONDS))throw new AssertionError("worker entered",waiting.handle((v,e)->e).get());
                host.startTick(1);release.countDown();
                check(waiting.get(5,TimeUnit.SECONDS).rows().getFirst().getFirst().equals(new PluginSqliteQueryEngine.Int(2))
                        &&elapsed[0]>=700_000_000L,"short SQL survives held worker");
                // The actual SQLite virtual machine, not a fake timer, executes this recursive query.
                failed(host.queryDatabase("reader","WITH RECURSIVE n(i) AS(VALUES(1) UNION ALL SELECT i+1 FROM n WHERE i<100000000) SELECT sum(i) FROM n",
                        List.of(),4096,regular),"CPU budget exceeded");
                // An actual wall overrun is still cancelled, even with negligible CPU cost.
                var stalled=new NativeSqliteQueryEngine(()->{
                    try{Thread.sleep(5200);}catch(InterruptedException e){Thread.currentThread().interrupt();}
                });
                failed(host.queryDatabase("reader","SELECT 1",List.of(),4096,stalled),"wall budget exceeded");
                for(String statement:List.of("DELETE FROM sample","PRAGMA journal_mode","SELECT 1; SELECT 2","SELECT load_extension('no')"))
                    failed(host.queryDatabase("reader",statement,List.of(),4096,regular),null);
                failed(host.queryDatabase("reader","SELECT zeroblob(2048)",List.of(),16,regular),"result byte limit");
                // Same ID, new SPI incarnation must not receive a stale completed query.
                var againEntered=new CountDownLatch(1);var againRelease=new CountDownLatch(1);
                var old=new NativeSqliteQueryEngine(()->{
                    againEntered.countDown();
                    try{check(againRelease.await(3,TimeUnit.SECONDS),"reload gate not released");}
                    catch(InterruptedException e){Thread.currentThread().interrupt();throw new AssertionError(e);}
                });
                var stale=host.queryDatabase("reader","SELECT count(*) FROM sample",List.of(),4096,old);
                check(againEntered.await(2,TimeUnit.SECONDS),"old owner query entered");
                host.unload("reader",false);host.loadTrusted(jar);againRelease.countDown();
                failed(stale,"cancelled");
                check(host.queryDatabase("reader","SELECT count(*) FROM sample",List.of(),4096,regular).get(5,TimeUnit.SECONDS)
                        .rows().getFirst().getFirst().equals(new PluginSqliteQueryEngine.Int(2)),"new owner and source unchanged");
                System.out.println("ok: actual persistent SQLite owner, native result bounds, CPU cutoff, held worker "+elapsed[0]/1_000_000+"ms survives, wall cutoff, trusted reload, typed confined reads");
            }finally{sqlite.sqlite3_close_v2(db);}
        }finally{try(var files=Files.walk(root)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
    private static void failed(CompletableFuture<?> f,String message)throws Exception{
        try{f.get(8,TimeUnit.SECONDS);throw new AssertionError("unexpected successful query");}
        catch(ExecutionException e){check(e.getCause() instanceof IOException,"wrong failure "+e);
            if(message!=null)check(e.getCause().getMessage().contains(message),"wrong reason "+e.getCause());}
    }
    private static Path jar(Path root)throws IOException{
        Path target=root.resolve("reader.jar");var manifest=new Manifest();var attrs=manifest.getMainAttributes();
        attrs.putValue("Manifest-Version","1.0");attrs.putValue("Calcite-Java-SPI","1");
        attrs.putValue("Calcite-Plugin-Id","reader");attrs.putValue("Calcite-Plugin-Version","1.0.0");
        String name=Provider.class.getName(),path=name.replace('.','/')+".class";
        try(var out=new JarOutputStream(Files.newOutputStream(target),manifest)){
            out.putNextEntry(new JarEntry(path));
            try(var in=Provider.class.getClassLoader().getResourceAsStream(path)){Objects.requireNonNull(in).transferTo(out);}
            out.closeEntry();out.putNextEntry(new JarEntry("META-INF/services/calcite.plugin.CalcitePlugin"));
            out.write((name+"\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));out.closeEntry();
        }
        return target;
    }
}
