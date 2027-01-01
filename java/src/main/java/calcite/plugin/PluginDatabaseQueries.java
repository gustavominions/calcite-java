package calcite.plugin;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** Bounded local database read lane. It never waits on the server tick or plugin callback lock. */
final class PluginDatabaseQueries {
    private static final int MAX_SESSIONS=32;
    // Only the lane touches native connections; retirees never close a connection on the tick.
    private final Map<Path,Open> sessions=new LinkedHashMap<>(16,.75f,true);
    private final Semaphore outstanding=new Semaphore(33);
    private final Object admission=new Object();
    private volatile boolean stopping;
    private volatile Thread workerThread;
    // The lane is the only closer. Remember a physical close refusal, even
    // for a session retired just before terminal shutdown.
    private IOException closeFailure;
    private final ThreadPoolExecutor worker=new ThreadPoolExecutor(1,1,0,TimeUnit.MILLISECONDS,
            new ArrayBlockingQueue<>(32),r->{
                var thread=Thread.ofPlatform().daemon().name("plugin-sql-reader").unstarted(r);
                workerThread=thread;return thread;
            },
            new ThreadPoolExecutor.AbortPolicy()){
        @Override protected void afterExecute(Runnable task,Throwable failure){PluginDatabaseQueries.this.purge(false);}
    };
    private record Open(Object incarnation,Object ownerKey,Object sourceKey,PluginSqliteQueryEngine engine,
                        BooleanSupplier ended,PluginSqliteQueryEngine.Session connection){}
    private void close(Open item){
        try{item.connection.close();}
        catch(IOException|RuntimeException|LinkageError|AssertionError failure){
            if(closeFailure==null)closeFailure=new IOException("plugin SQL session close failed",failure);
        }
    }
    boolean onWorker(){return workerThread==Thread.currentThread();}
    private void purge(boolean all){
        var it=sessions.values().iterator();
        while(it.hasNext()){
            var item=it.next();
            if(all||item.ended.getAsBoolean()){it.remove();close(item);}
        }
    }
    void retire(){
        // A full queue already promises afterExecute. An idle worker needs an explicit wake.
        synchronized(admission){
            if(stopping)return;
            try{worker.execute(()->{});}catch(RejectedExecutionException fullOrStopped){}
        }
    }
    private final class Query implements Runnable {
        private final Path owner;
        private final Object incarnation;
        private final String sql;
        private final List<PluginSqliteQueryEngine.Value> params;
        private final int maxBytes;
        private final PluginSqliteQueryEngine engine;
        private final BooleanSupplier ended;
        private final CompletableFuture<PluginSqliteQueryEngine.Result> answer;
        Query(Path owner,Object incarnation,String sql,List<PluginSqliteQueryEngine.Value> params,int maxBytes,
              PluginSqliteQueryEngine engine,BooleanSupplier ended,CompletableFuture<PluginSqliteQueryEngine.Result> answer){
            this.owner=owner;this.incarnation=incarnation;this.sql=sql;this.params=params;this.maxBytes=maxBytes;
            this.engine=engine;this.ended=ended;this.answer=answer;
        }
        boolean stopped(){return stopping||answer.isCancelled()||ended.getAsBoolean()||Thread.currentThread().isInterrupted();}
        void finish(PluginSqliteQueryEngine.Result result,Throwable failure){
            // Local future continuations aren't SQLite jobs. Never let one hold the shared lane.
            Thread.ofVirtual().start(()->{
                try{if(failure==null){
                    if(stopping||ended.getAsBoolean())answer.completeExceptionally(new InterruptedIOException("plugin SQL owner ended"));
                    else answer.complete(result);
                }else answer.completeExceptionally(failure);}
                finally{outstanding.release();}
            });
        }
        @Override public void run(){
            try{
                if(stopped())throw new InterruptedIOException("plugin SQL owner ended");
                for(Path p=owner;p!=null;p=p.getParent())PluginDatabaseBackup.directory(p);
                Object ownerKey=PluginDatabaseBackup.directory(owner);var database=owner.resolve("plugin.sqlite");
                Object sourceKey=PluginDatabaseBackup.source(database);
                var request=new PluginSqliteQueryEngine.Request(database,sql,params,maxBytes,this::stopped);
                var item=sessions.get(owner);
                if(item!=null&&(!Objects.equals(ownerKey,item.ownerKey)||!Objects.equals(sourceKey,item.sourceKey))){
                    sessions.remove(owner);close(item);throw new IOException("plugin SQL physical owner changed");
                }
                if(item!=null&&(item.incarnation!=incarnation||item.engine!=engine||item.ended.getAsBoolean())){
                    sessions.remove(owner);close(item);item=null;
                }
                if(item==null){
                    if(sessions.size()==MAX_SESSIONS){var it=sessions.values().iterator();var evicted=it.next();it.remove();close(evicted);}
                    var connection=engine.openSession(request);
                    item=new Open(incarnation,ownerKey,sourceKey,engine,ended,connection);
                    sessions.put(owner,item);
                }
                var result=item.connection.query(request);
                if(stopped()||!Objects.equals(ownerKey,PluginDatabaseBackup.directory(owner))
                        ||!Objects.equals(sourceKey,PluginDatabaseBackup.source(database))){
                    sessions.remove(owner);close(item);throw new InterruptedIOException("plugin SQL owner changed");
                }
                finish(result,null);
            }catch(IOException|RuntimeException|LinkageError|AssertionError failure){finish(null,failure);}
        }
    }
    CompletableFuture<PluginSqliteQueryEngine.Result> query(Path owner,Object incarnation,String sql,List<PluginSqliteQueryEngine.Value> params,
            int maxBytes,PluginSqliteQueryEngine engine,BooleanSupplier ended)throws IOException {
        Objects.requireNonNull(sql);Objects.requireNonNull(engine);params=List.copyOf(params);
        if(sql.isBlank()||sql.indexOf(0)>=0||sql.length()>1_048_576
                ||sql.getBytes(StandardCharsets.UTF_8).length>1_048_576||params.size()>1024||maxBytes<1||maxBytes>16_777_216)
            throw new IOException("invalid local SQL query bounds");
        long cost=0;
        for(var value:params){
            if(value instanceof PluginSqliteQueryEngine.Text t)cost+=t.value().getBytes(StandardCharsets.UTF_8).length;
            else if(value instanceof PluginSqliteQueryEngine.Blob b)cost+=b.length();
            else cost+=8;
            if(cost>16_777_216)throw new IOException("local SQL parameter bytes exceeded");
        }
        var answer=new CompletableFuture<PluginSqliteQueryEngine.Result>();
        if(!outstanding.tryAcquire())throw new IOException("local SQL queue unavailable or full");
        synchronized(admission){
            if(stopping){outstanding.release();throw new IOException("local SQL lane stopped");}
            try{worker.execute(new Query(owner,incarnation,sql,params,maxBytes,engine,ended,answer));}
            catch(RejectedExecutionException full){outstanding.release();throw new IOException("local SQL queue unavailable or full",full);}
        }
        return answer;
    }
    /** Stop admission before cancellation; signal only after the executor's
     * final worker turn has closed its physical sessions. The waiting helper
     * never owns the host monitor or a SQLite connection. */
    void stop(Consumer<IOException> terminal){
        var pending=new ArrayList<Runnable>();
        synchronized(admission){
            stopping=true;
            worker.getQueue().drainTo(pending);
            // The executor termination hook can run on its shutdown caller,
            // not the thread that opened a SQLite connection. Close sessions
            // in a final actual worker turn, never from that hook.
            var thread=workerThread;
            if(thread!=null)thread.interrupt();
            worker.execute(()->purge(true));
            worker.shutdown();
        }
        for(var task:pending)if(task instanceof Query query)
            query.finish(null,new InterruptedIOException("plugin SQL lane stopped"));
        Thread.ofVirtual().name("plugin-sql-stop").start(()->{
            boolean interrupted=false;
            try{
                while(!worker.isTerminated())try{worker.awaitTermination(Long.MAX_VALUE,TimeUnit.NANOSECONDS);}
                catch(InterruptedException waiting){interrupted=true;}
                terminal.accept(closeFailure);
            }finally{if(interrupted)Thread.currentThread().interrupt();}
        });
    }
}
