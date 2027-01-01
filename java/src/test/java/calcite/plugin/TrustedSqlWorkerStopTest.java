package calcite.plugin;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.jar.*;

/** Actual trusted SPI query lane and a real held SQLite read transaction.
 * The standard Python SQLite driver is a fixture backend only. */
public final class TrustedSqlWorkerStopTest {
    public static final class ReaderPlugin implements CalcitePlugin {
        public void onLoad(PluginContext context){}
        public void onUnload(PluginContext context){context.log("unloaded");}
    }
    private static final String CREATE="""
            import sqlite3,sys
            db=sqlite3.connect(sys.argv[1]);db.executescript('CREATE TABLE sample(id INTEGER PRIMARY KEY); INSERT INTO sample VALUES(7),(8);');db.close()
            """;
    private static final String HOLD="""
            import sqlite3,sys,pathlib
            db=sqlite3.connect(pathlib.Path(sys.argv[1]).as_uri()+'?mode=ro',uri=True)
            db.execute('BEGIN')
            print(*db.execute('SELECT count(*),sum(id) FROM sample').fetchone(),flush=True)
            try:sys.stdin.readline()
            finally:db.close()
            """;
    private static final String EXCLUSIVE="""
            import sqlite3,sys
            db=sqlite3.connect(sys.argv[1],timeout=0)
            try:
                db.executescript('BEGIN EXCLUSIVE; ROLLBACK;');print('free')
            except sqlite3.OperationalError as e:
                assert 'locked' in str(e);print('locked')
            finally:db.close()
            """;
    private static final String COLD="""
            import sqlite3,sys,pathlib
            db=sqlite3.connect(pathlib.Path(sys.argv[1]).as_uri()+'?mode=ro',uri=True)
            print(db.execute('PRAGMA quick_check').fetchone()[0],*db.execute('SELECT count(*),sum(id) FROM sample').fetchone());db.close()
            """;
    private static final String SELECT="SELECT count(*),sum(id) FROM sample";
    private static final List<PluginSqliteQueryEngine.Value> VALUES=List.of(new PluginSqliteQueryEngine.Int(2),new PluginSqliteQueryEngine.Int(15));
    private static void check(boolean yes,String message){if(!yes)throw new AssertionError(message);}
    private static void eq(Object actual,Object expected){check(Objects.equals(actual,expected),actual+" != "+expected);}
    private static Process start(String code,Path file)throws IOException{
        return new ProcessBuilder("python3","-c",code,file.toString()).redirectErrorStream(true).start();
    }
    private static String command(String code,Path file)throws Exception{
        var p=start(code,file);
        try{
            check(p.waitFor(5,TimeUnit.SECONDS),"SQLite fixture timeout");
            var output=new String(p.getInputStream().readAllBytes(),StandardCharsets.UTF_8).strip();
            check(p.exitValue()==0,output);return output;
        }finally{if(p.isAlive())p.destroyForcibly().waitFor();}
    }
    private static void await(CountDownLatch gate,String description)throws IOException{
        long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(10);boolean interrupted=false;
        try{
            for(;;)try{
                long left=end-System.nanoTime();if(left<=0||!gate.await(left,TimeUnit.NANOSECONDS))throw new IOException(description);
                return;
            }catch(InterruptedException stopping){interrupted=true;}
        }finally{if(interrupted)Thread.currentThread().interrupt();}
    }
    private static final class PhysicalReader implements PluginSqliteQueryEngine {
        final PluginHost host;
        final boolean failClose;
        final CountDownLatch entered=new CountDownLatch(1),cancelled=new CountDownLatch(1),releaseQuery=new CountDownLatch(1),
                closing=new CountDownLatch(1),releaseClose=new CountDownLatch(1);
        final AtomicInteger opens=new AtomicInteger(),queries=new AtomicInteger(),closes=new AtomicInteger();
        volatile Process child;
        PhysicalReader(PluginHost host,boolean failClose){this.host=host;this.failClose=failClose;}
        public Result query(Request request){throw new AssertionError("not a worker session");}
        public Session openSession(Request first)throws IOException {
            opens.incrementAndGet();Thread owner=Thread.currentThread();var process=start(HOLD,first.database());child=process;
            try{
                var reader=new BufferedReader(new InputStreamReader(process.getInputStream(),StandardCharsets.UTF_8));
                String row=reader.readLine();eq(row,"2 15");
                return new Session(){
                    public Result query(Request request)throws IOException{
                        check(Thread.currentThread()==owner,"SQLite query changed worker");eq(request.statement(),SELECT);
                        check(request.params().isEmpty(),"fixture received SQL parameters");
                        if(queries.incrementAndGet()==2){
                            entered.countDown();long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(10);
                            while(!request.cancelled().getAsBoolean()&&System.nanoTime()-end<0)try{Thread.sleep(1);}
                            catch(InterruptedException stopping){} // the physical owner still has to close
                            check(request.cancelled().getAsBoolean(),"SQL shutdown not observed");cancelled.countDown();
                            await(releaseQuery,"held query not released");
                            // Calling close from this real held worker must refuse, not join itself.
                            try{host.close();throw new AssertionError("SQL worker closed its own host");}
                            catch(IOException expected){check(expected.getMessage().contains("held SQL worker"),expected.toString());}
                            throw new InterruptedIOException("actual held read stopped");
                        }
                        return new Result(List.of("count(*)","sum(id)"),List.of(VALUES));
                    }
                    public void close()throws IOException{
                        check(Thread.currentThread()==owner,"physical SQLite closed by a non-owner thread");
                        closing.countDown();await(releaseClose,"SQLite close not released");
                        try{
                            try(var output=process.getOutputStream()){output.write('\n');}
                            long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(5);boolean interrupted=Thread.interrupted();
                            try{
                                while(process.isAlive())try{
                                    long left=end-System.nanoTime();if(left<=0||!process.waitFor(left,TimeUnit.NANOSECONDS))throw new IOException("SQLite physical close timeout");
                                }catch(InterruptedException waiting){interrupted=true;}
                            }finally{if(interrupted)Thread.currentThread().interrupt();}
                            check(process.exitValue()==0,"SQLite connection did not close");closes.incrementAndGet();
                            if(failClose)throw new IOException("fixture physical close refusal after release");
                        }finally{if(process.isAlive())process.destroyForcibly();}
                    }
                };
            }catch(IOException|RuntimeException|Error failure){process.destroyForcibly();throw failure;}
        }
    }
    private static Path jar(Path path)throws IOException{
        var manifest=new Manifest();var attributes=manifest.getMainAttributes();
        attributes.put(Attributes.Name.MANIFEST_VERSION,"1.0");attributes.putValue("Calcite-Java-SPI","1");
        attributes.putValue("Calcite-Plugin-Id","reader");attributes.putValue("Calcite-Plugin-Version","1.0.0");
        try(var out=new JarOutputStream(Files.newOutputStream(path),manifest)){
            String name=ReaderPlugin.class.getName(),entry=name.replace('.','/')+".class";
            out.putNextEntry(new JarEntry(entry));try(var in=Objects.requireNonNull(ReaderPlugin.class.getResourceAsStream("/"+entry))){in.transferTo(out);}
            out.closeEntry();out.putNextEntry(new JarEntry("META-INF/services/calcite.plugin.CalcitePlugin"));
            out.write((name+"\n").getBytes(StandardCharsets.UTF_8));out.closeEntry();
        }return path;
    }
    private static PluginHost host(Path data,Queue<String> logs)throws IOException{
        return new PluginHost(data,Set.of("reader"),logs::add,Duration.ofSeconds(10),3,Duration.ofMinutes(1));
    }
    private static void refusal(Future<?> future,String message)throws Exception{
        try{future.get(5,TimeUnit.SECONDS);throw new AssertionError("expected "+message);}
        catch(ExecutionException failed){check(failed.getCause() instanceof IOException&&failed.getCause().getMessage().contains(message),failed.toString());}
    }
    private static void pending(Future<?> future,String message)throws Exception{
        try{future.get(200,TimeUnit.MILLISECONDS);throw new AssertionError(message);}
        catch(TimeoutException expected){}
    }
    private static Future<?> closer(ExecutorService workers,PluginHost host,boolean interrupt,CountDownLatch started){
        return workers.submit(()->{
            if(interrupt)Thread.currentThread().interrupt();started.countDown();
            try{host.close();return null;}
            finally{if(interrupt){check(Thread.currentThread().isInterrupted(),"lost caller interruption");Thread.interrupted();}}
        });
    }
    private static CompletableFuture<PluginSqliteQueryEngine.Result> query(PluginHost host,PhysicalReader backend)throws IOException{
        return host.queryDatabase("reader",SELECT,List.of(),4096,backend);
    }
    private static void run(Path data,Path artifact,boolean failClose,List<String> trace)throws Exception{
        var logs=new ConcurrentLinkedQueue<String>();var host=host(data,logs);var fixture=new PhysicalReader(host,failClose);
        try(var workers=Executors.newFixedThreadPool(2)){
            try{
                host.loadTrusted(artifact);var file=data.resolve("reader/plugin.sqlite");command(CREATE,file);byte[] original=Files.readAllBytes(file);
                eq(query(host,fixture).get(5,TimeUnit.SECONDS).rows().getFirst(),VALUES);
                eq(command(EXCLUSIVE,file),"locked");
                if(!failClose)trace.add("read 2 15");
                CompletableFuture<?> held=null,queued=null;
                if(!failClose){
                    held=query(host,fixture);check(fixture.entered.await(5,TimeUnit.SECONDS),"actual held read did not enter");
                    queued=query(host,fixture);
                }
                var firstStarted=new CountDownLatch(1);var first=closer(workers,host,true,firstStarted);
                check(firstStarted.await(5,TimeUnit.SECONDS),"first close not started");
                if(!failClose){
                    check(fixture.cancelled.await(5,TimeUnit.SECONDS),"running read not cancelled");refusal(queued,"lane stopped");
                    pending(first,"host acknowledged while actual query was held");
                }else check(fixture.closing.await(5,TimeUnit.SECONDS),"idle physical reader did not enter close");
                var secondStarted=new CountDownLatch(1);var second=closer(workers,host,false,secondStarted);
                check(secondStarted.await(5,TimeUnit.SECONDS),"second close not started");
                check(!first.isDone()&&!second.isDone()&&!logs.contains("plugin reader: unloaded"),"close or plugin disposal overtook physical read owner");
                try{query(host,fixture);throw new AssertionError("late SQL read admitted");}catch(IllegalStateException expected){}
                if(!failClose){
                    fixture.releaseQuery.countDown();check(fixture.closing.await(5,TimeUnit.SECONDS),"actual session did not start close");
                    refusal(held,"held read stopped");
                }
                eq(command(EXCLUSIVE,file),"locked");
                pending(first,"premature completion during physical close");
                pending(second,"concurrent close overtook actual session close");
                check(!logs.contains("plugin reader: unloaded"),"premature plugin disposal during physical close");
                if(!failClose)trace.add("stopped queued 0 lock held");
                fixture.releaseClose.countDown();
                if(failClose){
                    refusal(first,"SQL session close failed");refusal(second,"SQL session close failed");
                    try{host.close();throw new AssertionError("repeated close hid the physical refusal");}
                    catch(IOException expected){check(expected.getMessage().contains("SQL session close failed"),expected.toString());}
                }else{first.get(5,TimeUnit.SECONDS);second.get(5,TimeUnit.SECONDS);}
                eq(fixture.opens.get(),1);eq(fixture.queries.get(),failClose?1:2);eq(fixture.closes.get(),1);
                eq(logs.stream().filter("plugin reader: unloaded"::equals).count(),1L);
                eq(command(EXCLUSIVE,file),"free");eq(command(COLD,file),"ok 2 15");
                check(Arrays.equals(original,Files.readAllBytes(file)),"physical SQLite source changed");
                if(!failClose)trace.add("cold 2 15 unchanged");
                // A fresh host can cold-open the unchanged real database; no stale session survives.
                try(var cold=host(data,logs)){
                    cold.loadTrusted(artifact);var reader=new PhysicalReader(cold,false);reader.releaseClose.countDown();
                    eq(query(cold,reader).get(5,TimeUnit.SECONDS).rows().getFirst(),VALUES);cold.close();
                    eq(reader.opens.get(),1);eq(reader.closes.get(),1);
                }
                eq(command(EXCLUSIVE,file),"free");check(Arrays.equals(original,Files.readAllBytes(file)),"cold owner changed database");
            }finally{fixture.releaseQuery.countDown();fixture.releaseClose.countDown();}
        }finally{
            try{host.close();}catch(IOException failed){if(!failClose)throw failed;}
            var child=fixture.child;if(child!=null&&child.isAlive())child.destroyForcibly().waitFor();
        }
    }
    public static void main(String[] args)throws Exception{
        if(System.getProperty("os.name","").startsWith("Windows")){calcite.test.StandaloneSkip.missing("local SQLite physical reader fixture");return;}
        try{var p=new ProcessBuilder("python3","-c","import sqlite3").start();
            if(!p.waitFor(5,TimeUnit.SECONDS)||p.exitValue()!=0){if(p.isAlive())p.destroyForcibly();calcite.test.StandaloneSkip.missing("python3 sqlite3 fixture");return;}}
        catch(IOException unavailable){calcite.test.StandaloneSkip.missing("python3 sqlite3 fixture");return;}
        var root=Files.createTempDirectory("trusted-sql-stop");var trace=new ArrayList<String>();
        try{
            var artifact=jar(root.resolve("reader.jar"));run(root.resolve("healthy"),artifact,false,trace);run(root.resolve("refused"),artifact,true,trace);
            if(args.length>0)trace.forEach(System.out::println);
            else try(var in=Objects.requireNonNull(TrustedSqlWorkerStopTest.class.getResourceAsStream("/calcite/plugin/trusted-sql-stop-native.tsv"))){
                eq(trace,new String(in.readAllBytes(),StandardCharsets.UTF_8).lines().toList());}
        }finally{try(var files=Files.walk(root)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
        System.out.println("actual SQLite read lock, cancelled queued and held query, same-worker physical close, terminal and concurrent close waits, unchanged cold source and explicit close refusal");
    }
}
