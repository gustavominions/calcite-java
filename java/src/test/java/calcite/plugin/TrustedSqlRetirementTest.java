package calcite.plugin;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.jar.*;

/** Actual trusted local read lane: physical read-only SQLite sessions, exact queued
 * cancellation/retirement, and same-ID/independent-owner cold recovery. */
public final class TrustedSqlRetirementTest {
    public static final class ReaderPlugin implements CalcitePlugin {public void onLoad(PluginContext context){}}
    private static final String SELECT="SELECT count(*),sum(id) FROM sample";
    private static final String CREATE="""
            import sqlite3,sys
            a=int(sys.argv[2]);db=sqlite3.connect(sys.argv[1]);db.executescript('CREATE TABLE sample(id INTEGER PRIMARY KEY);')
            db.executemany('INSERT INTO sample VALUES(?)',[(a,),(a+1,)]);db.commit();db.close()
            """;
    private static final String SESSION="""
            import sqlite3,sys,pathlib
            db=sqlite3.connect(pathlib.Path(sys.argv[1]).as_uri()+'?mode=ro',uri=True)
            try:
                if sys.argv[2]=='true':db.execute('BEGIN')
                for line in sys.stdin:
                    if line.strip()=='stop':break
                    assert line.strip()=='read'
                    print(*db.execute('SELECT count(*),sum(id) FROM sample').fetchone(),flush=True)
            finally:db.close()
            """;
    private static final String LOCK="""
            import sqlite3,sys
            db=sqlite3.connect(sys.argv[1],timeout=0)
            try:db.executescript('BEGIN EXCLUSIVE; ROLLBACK;');print('free')
            except sqlite3.OperationalError as e:
                assert 'locked' in str(e);print('locked')
            finally:db.close()
            """;
    private static final String COLD="""
            import sqlite3,sys,pathlib
            db=sqlite3.connect(pathlib.Path(sys.argv[1]).as_uri()+'?mode=ro',uri=True)
            print(db.execute('PRAGMA quick_check').fetchone()[0],*db.execute('SELECT count(*),sum(id) FROM sample').fetchone());db.close()
            """;
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static void eq(Object a,Object b){check(Objects.equals(a,b),a+" != "+b);}
    private static List<PluginSqliteQueryEngine.Value> row(int sum){return List.of(new PluginSqliteQueryEngine.Int(2),new PluginSqliteQueryEngine.Int(sum));}
    private static Process process(String code,Path file,String... args)throws IOException {
        var command=new ArrayList<>(List.of("python3","-c",code,file.toString()));command.addAll(List.of(args));
        return new ProcessBuilder(command).redirectErrorStream(true).start();
    }
    private static String command(String code,Path file,String... args)throws Exception {
        var p=process(code,file,args);try{
            check(p.waitFor(5,TimeUnit.SECONDS),"SQLite fixture timeout");
            var result=new String(p.getInputStream().readAllBytes(),StandardCharsets.UTF_8).strip();
            check(p.exitValue()==0,result);return result;
        }finally{if(p.isAlive())p.destroyForcibly().waitFor();}
    }
    private static void await(CountDownLatch latch,String why)throws IOException {
        long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(10);boolean interrupted=false;
        try{for(;;)try{
            long left=end-System.nanoTime();if(left<=0||!latch.await(left,TimeUnit.NANOSECONDS))throw new IOException(why);return;
        }catch(InterruptedException e){interrupted=true;}}finally{if(interrupted)Thread.currentThread().interrupt();}
    }
    private static final class Gate {
        final CountDownLatch entered=new CountDownLatch(1),cancelled=new CountDownLatch(1),release=new CountDownLatch(1);
        void hold(PluginSqliteQueryEngine.Request request)throws IOException{
            entered.countDown();long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(10);
            while(!request.cancelled().getAsBoolean()&&System.nanoTime()-end<0)try{Thread.sleep(1);}catch(InterruptedException ignored){}
            check(request.cancelled().getAsBoolean(),"active physical read never cancelled");cancelled.countDown();
            await(release,"active physical read not released");
        }
    }
    private static final class Reader implements PluginSqliteQueryEngine {
        final AtomicInteger opens=new AtomicInteger(),closes=new AtomicInteger(),queries=new AtomicInteger();
        final AtomicReference<Gate> gate=new AtomicReference<>();final List<Process> children=new CopyOnWriteArrayList<>();
        Gate arm(){var next=new Gate();check(gate.compareAndSet(null,next),"query gate already armed");return next;}
        public Result query(Request request){throw new AssertionError("use cached physical worker session");}
        public Session openSession(Request first)throws IOException {
            Thread worker=Thread.currentThread();int incarnation=opens.incrementAndGet();
            var child=process(SESSION,first.database(),Boolean.toString(incarnation==1));children.add(child);
            var input=new BufferedReader(new InputStreamReader(child.getInputStream(),StandardCharsets.UTF_8));
            var output=new BufferedWriter(new OutputStreamWriter(child.getOutputStream(),StandardCharsets.UTF_8));
            return new Session(){
                public Result query(Request request)throws IOException {
                    check(Thread.currentThread()==worker,"SQLite query left physical owner");eq(request.statement(),SELECT);check(request.params().isEmpty(),"unexpected parameters");
                    queries.incrementAndGet();output.write("read\n");output.flush();
                    var actual=input.readLine();check(actual!=null,"actual read did not return");var values=actual.split(" ");eq(values.length,2);
                    var result=List.<Value>of(new Int(Long.parseLong(values[0])),new Int(Long.parseLong(values[1])));
                    var hold=gate.getAndSet(null);if(hold!=null)hold.hold(request);
                    // A backend may finish a cancelled read normally. The owner must discard its
                    // result, not close a still-current, physically unchanged statement session.
                    return new Result(List.of("count(*)","sum(id)"),List.of(result));
                }
                public void close()throws IOException {
                    check(Thread.currentThread()==worker,"SQLite close left physical owner");
                    boolean interrupted=Thread.interrupted();
                    try{
                        output.write("stop\n");output.flush();output.close();
                        long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(5);
                        while(child.isAlive())try{
                            long left=end-System.nanoTime();if(left<=0||!child.waitFor(left,TimeUnit.NANOSECONDS))throw new IOException("physical SQLite close timeout");
                        }catch(InterruptedException waiting){interrupted=true;}
                        check(child.exitValue()==0,"physical SQLite close refused");closes.incrementAndGet();
                    }finally{if(child.isAlive())child.destroyForcibly();if(interrupted)Thread.currentThread().interrupt();}
                }
            };
        }
        void clean()throws InterruptedException {for(var child:children)if(child.isAlive())child.destroyForcibly().waitFor();}
    }
    private static Path jar(Path file,String id)throws IOException {
        var manifest=new Manifest();var a=manifest.getMainAttributes();a.put(Attributes.Name.MANIFEST_VERSION,"1.0");
        a.putValue("Calcite-Java-SPI","1");a.putValue("Calcite-Plugin-Id",id);a.putValue("Calcite-Plugin-Version","1.0.0");
        try(var out=new JarOutputStream(Files.newOutputStream(file),manifest)){
            String name=ReaderPlugin.class.getName(),entry=name.replace('.','/')+".class";
            out.putNextEntry(new JarEntry(entry));try(var in=Objects.requireNonNull(ReaderPlugin.class.getResourceAsStream("/"+entry))){in.transferTo(out);}
            out.closeEntry();out.putNextEntry(new JarEntry("META-INF/services/calcite.plugin.CalcitePlugin"));out.write((name+"\n").getBytes(StandardCharsets.UTF_8));out.closeEntry();
        }return file;
    }
    private static CompletableFuture<PluginSqliteQueryEngine.Result> ask(PluginHost host,String id,Reader reader)throws IOException {
        return host.queryDatabase(id,SELECT,List.of(),4096,reader);
    }
    private static void actual(CompletableFuture<PluginSqliteQueryEngine.Result> f,int sum)throws Exception {eq(f.get(5,TimeUnit.SECONDS).rows().getFirst(),row(sum));}
    private static void retired(Future<?> f)throws Exception {
        try{f.get(5,TimeUnit.SECONDS);throw new AssertionError("stale retired read returned a result");}
        catch(ExecutionException e){check(e.getCause() instanceof IOException&&e.getCause().getMessage().contains("owner"),e.toString());}
    }
    private static List<CompletableFuture<PluginSqliteQueryEngine.Result>> fill(PluginHost host,Reader alpha)throws IOException {
        var reads=new ArrayList<CompletableFuture<PluginSqliteQueryEngine.Result>>();for(int i=0;i<32;i++)reads.add(ask(host,"alpha",alpha));return reads;
    }
    private static void full(PluginHost host,Reader reader)throws Exception {
        try{ask(host,"beta",reader);throw new AssertionError("physical active operation permit was reclaimed too soon");}
        catch(IOException e){check(e.getMessage().contains("queue unavailable or full"),e.toString());}
    }
    public static void main(String[] args)throws Exception {
        if(System.getProperty("os.name","").startsWith("Windows")){calcite.test.StandaloneSkip.missing("local SQLite physical reader fixture");return;}
        try{var p=new ProcessBuilder("python3","-c","import sqlite3").start();
            if(!p.waitFor(5,TimeUnit.SECONDS)||p.exitValue()!=0){if(p.isAlive())p.destroyForcibly();calcite.test.StandaloneSkip.missing("python3 sqlite3 fixture");return;}}
        catch(IOException unavailable){calcite.test.StandaloneSkip.missing("python3 sqlite3 fixture");return;}
        var root=Files.createTempDirectory("trusted-sql-retirement");var trace=new ArrayList<String>();var alpha=new Reader();var beta=new Reader();
        var continuationRelease=new CountDownLatch(1);var admissionRelease=new CountDownLatch(1);Gate first=null,old=null;
        try{
            var data=root.resolve("data");var alphaJar=jar(root.resolve("alpha.jar"),"alpha");var betaJar=jar(root.resolve("beta.jar"),"beta");
            var a=data.resolve("alpha/plugin.sqlite");var b=data.resolve("beta/plugin.sqlite");
            try(var callers=Executors.newFixedThreadPool(2);var host=new PluginHost(data,Set.of("alpha","beta"))){
                try{
                    host.loadTrusted(alphaJar);host.loadTrusted(betaJar);command(CREATE,a,"7");command(CREATE,b,"12");
                    byte[] rawA=Files.readAllBytes(a),rawB=Files.readAllBytes(b);
                    actual(ask(host,"alpha",alpha),15);actual(ask(host,"beta",beta),25);
                    eq(command(LOCK,a),"locked");eq(command(LOCK,b),"locked");trace.add("before 2 15 2 25");
                    // A cancelled active operation still physically occupies one slot, even if
                    // the future is already cancelled. No extra permit may enter the bounded lane.
                    first=alpha.arm();var cancelled=ask(host,"alpha",alpha);
                    check(first.entered.await(5,TimeUnit.SECONDS),"held active read not entered");check(cancelled.cancel(false),"active cancel refused");
                    check(first.cancelled.await(5,TimeUnit.SECONDS),"actual read did not observe cancellation");
                    var blocked=fill(host,alpha);full(host,beta);
                    for(var request:blocked)check(request.cancel(false),"queued cancel refused");
                    var stillCurrent=ask(host,"alpha",alpha); // succeeds before the held reader is released
                    first.release.countDown();actual(stillCurrent,15);
                    eq(alpha.opens.get(),1);eq(alpha.closes.get(),0);eq(alpha.queries.get(),3);eq(command(LOCK,a),"locked");
                    trace.add("cancel live 2 15");
                    // A full old-incarnation queue cannot starve a healthy peer or a new instance.
                    old=alpha.arm();var retiring=ask(host,"alpha",alpha);
                    check(old.entered.await(5,TimeUnit.SECONDS),"old physical read not entered");
                    var queued=fill(host,alpha);full(host,beta);
                    var continuationEntered=new CountDownLatch(1);
                    queued.getFirst().whenComplete((result,failure)->{
                        continuationEntered.countDown();try{await(continuationRelease,"caller continuation not released");}
                        catch(IOException e){throw new CompletionException(e);}
                    });
                    var cancelWait=callers.submit(()->queued.getFirst().cancel(false));
                    check(continuationEntered.await(5,TimeUnit.SECONDS),"cancelled local continuation didn't enter");
                    var peer=ask(host,"beta",beta); // cancellation reclaims the queue even if caller code holds completion
                    for(int i=1;i<16;i++)check(queued.get(i).cancel(false),"individual queued cancel refused");
                    // queryDatabase already captured the old incarnation, but its bounded
                    // argument copy is still outside the host monitor. Retirement must fence
                    // that late submit too, even after the same ID has loaded again.
                    var copying=new CountDownLatch(1);
                    List<PluginSqliteQueryEngine.Value> delayed=new AbstractList<>(){
                        private void copied(){copying.countDown();try{await(admissionRelease,"late admission not released");}
                            catch(IOException e){throw new CompletionException(e);}}
                        @Override public PluginSqliteQueryEngine.Value get(int i){copied();if(i!=0)throw new IndexOutOfBoundsException(i);return new PluginSqliteQueryEngine.Int(7);}
                        @Override public int size(){copied();return 1;}
                        @Override public Object[] toArray(){copied();return new Object[]{new PluginSqliteQueryEngine.Int(7)};}
                    };
                    var late=callers.submit(()->host.queryDatabase("alpha",SELECT,delayed,4096,alpha));
                    check(copying.await(5,TimeUnit.SECONDS),"old owner admission not held");
                    var previous=host.localOwner("alpha");host.unload("alpha",false);
                    check(!previous.getAsBoolean()&&old.cancelled.await(5,TimeUnit.SECONDS),"old owner cancellation was not observed");
                    for(int i=16;i<32;i++)retired(queued.get(i)); // does not wait for the held physical worker
                    host.loadTrusted(alphaJar);admissionRelease.countDown();retired(late);
                    var fresh=ask(host,"alpha",alpha);
                    check(!retiring.isDone()&&!fresh.isDone()&&!peer.isDone(),"old worker lost physical lifetime or surviving order");
                    continuationRelease.countDown();check(cancelWait.get(5,TimeUnit.SECONDS),"cancelled continuation changed result");
                    old.release.countDown();retired(retiring);actual(peer,25);actual(fresh,15);
                    eq(alpha.opens.get(),2);eq(alpha.closes.get(),1);eq(alpha.queries.get(),5);
                    eq(beta.opens.get(),1);eq(beta.closes.get(),0);eq(beta.queries.get(),2);
                    eq(command(LOCK,a),"free");eq(command(LOCK,b),"locked");trace.add("retired 32 peer 2 25 fresh 2 15");
                    host.close();eq(alpha.closes.get(),2);eq(beta.closes.get(),1);
                    eq(command(LOCK,a),"free");eq(command(LOCK,b),"free");eq(command(COLD,a),"ok 2 15");eq(command(COLD,b),"ok 2 25");
                    check(Arrays.equals(rawA,Files.readAllBytes(a))&&Arrays.equals(rawB,Files.readAllBytes(b)),"physical source changed");trace.add("cold 2 15 2 25 unchanged");
                }finally{if(first!=null)first.release.countDown();if(old!=null)old.release.countDown();continuationRelease.countDown();admissionRelease.countDown();}
            }
            if(args.length>0)trace.forEach(System.out::println);
            else try(var in=Objects.requireNonNull(TrustedSqlRetirementTest.class.getResourceAsStream("/calcite/plugin/trusted-sql-retirement-native.tsv"))){
                eq(trace,new String(in.readAllBytes(),StandardCharsets.UTF_8).lines().toList());}
        }finally{alpha.clean();beta.clean();try(var files=Files.walk(root)){for(var path:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(path);}}
        System.out.println("actual local SQLite sessions: 32 cancelled slots, 32 mixed retired/cancelled reads, fixed active permit, held caller continuation, exact same-ID/peer physical connections and cold sources");
    }
}
