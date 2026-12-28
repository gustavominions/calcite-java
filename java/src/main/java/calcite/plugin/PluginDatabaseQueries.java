package calcite.plugin;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.BooleanSupplier;

/** Bounded local database read lane. It never waits on the server tick or plugin callback lock. */
final class PluginDatabaseQueries implements AutoCloseable {
    private final ThreadPoolExecutor worker=new ThreadPoolExecutor(1,1,0,TimeUnit.MILLISECONDS,
            new ArrayBlockingQueue<>(32),r->Thread.ofPlatform().daemon().name("plugin-sql-reader").unstarted(r),
            new ThreadPoolExecutor.AbortPolicy());
    private record Query(Path owner,String sql,List<PluginSqliteQueryEngine.Value> params,int maxBytes,
                         PluginSqliteQueryEngine engine,BooleanSupplier ended,
                         CompletableFuture<PluginSqliteQueryEngine.Result> answer) implements Runnable {
        boolean stopped(){return answer.isCancelled()||ended.getAsBoolean()||Thread.currentThread().isInterrupted();}
        @Override public void run(){
            try{
                if(stopped())throw new InterruptedIOException("plugin SQL owner ended");
                for(Path p=owner;p!=null;p=p.getParent())PluginDatabaseBackup.directory(p);
                Object ownerKey=PluginDatabaseBackup.directory(owner);var database=owner.resolve("plugin.sqlite");
                Object sourceKey=PluginDatabaseBackup.source(database);
                var result=engine.query(new PluginSqliteQueryEngine.Request(database,sql,params,maxBytes,this::stopped));
                if(stopped()||!Objects.equals(ownerKey,PluginDatabaseBackup.directory(owner))
                        ||!Objects.equals(sourceKey,PluginDatabaseBackup.source(database)))
                    throw new InterruptedIOException("plugin SQL owner changed");
                // Immutable result is accepted at this owner check; continuations run off tick.
                answer.complete(result);
            }catch(IOException|RuntimeException|LinkageError|AssertionError failure){answer.completeExceptionally(failure);}
        }
    }
    CompletableFuture<PluginSqliteQueryEngine.Result> query(Path owner,String sql,List<PluginSqliteQueryEngine.Value> params,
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
        try{worker.execute(new Query(owner,sql,params,maxBytes,engine,ended,answer));}
        catch(RejectedExecutionException full){throw new IOException("local SQL queue unavailable or full",full);}
        return answer;
    }
    @Override public void close(){
        var pending=worker.shutdownNow();
        if(!pending.isEmpty())Thread.ofVirtual().start(()->{
            for(var query:pending)((Query)query).answer.completeExceptionally(new InterruptedIOException("plugin SQL lane stopped"));
        });
    }
}
