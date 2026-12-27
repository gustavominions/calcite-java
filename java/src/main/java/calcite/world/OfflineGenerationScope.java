package calcite.world;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.concurrent.CountDownLatch;

/** Private CAL-2493 scratch generation ownership. Only its owning thread
 * deletes the region tree, after its worker owners have stopped. A JVM
 * termination request cancels that owner and waits for this cleanup. */
final class OfflineGenerationScope implements AutoCloseable {
    private final Path folder;
    private final Thread owner=Thread.currentThread();
    private final CountDownLatch done=new CountDownLatch(1);
    private final Object lifecycle=new Object();
    private final Thread shutdown=Thread.ofPlatform().name("calcite-offline-generation-cleanup").unstarted(this::cancelAndWait);
    private boolean closing,canceled;

    private OfflineGenerationScope(Path folder){
        this.folder=folder;
    }

    static OfflineGenerationScope open(String prefix)throws IOException{
        checkCanceled();
        var scope=new OfflineGenerationScope(Files.createTempDirectory(prefix));
        try{
            Runtime.getRuntime().addShutdownHook(scope.shutdown);
        }catch(RuntimeException failure){
            try{delete(scope.folder);}catch(IOException cleanup){failure.addSuppressed(cleanup);}
            throw new IOException("cannot own offline generation scratch",failure);
        }
        return scope;
    }

    Path folder(){return folder;}

    static void checkCanceled()throws InterruptedIOException{
        if(Thread.currentThread().isInterrupted())throw new InterruptedIOException("offline generation canceled");
    }

    private void cancelAndWait(){
        synchronized(lifecycle){
            canceled=true;
            if(!closing)owner.interrupt();
        }
        boolean interrupted=false;
        for(;;)try{done.await();break;}
        catch(InterruptedException e){interrupted=true;}
        if(interrupted)Thread.currentThread().interrupt();
    }

    static void delete(Path folder)throws IOException{
        try(var paths=Files.walk(folder)){
            for(var file:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(file);
        }
    }

    @Override public void close()throws IOException{
        if(Thread.currentThread()!=owner)throw new IllegalStateException("offline scratch closed by non-owner");
        synchronized(lifecycle){
            if(closing)throw new IllegalStateException("offline scratch already closed");
            closing=true;
        }
        // Cancellation must not interrupt the cleanup of already-closed
        // Anvil files. Restore the interruption for callers afterwards.
        boolean interrupted=Thread.interrupted();
        try{
            delete(folder);
            synchronized(lifecycle){
                if(canceled||interrupted)throw new InterruptedIOException("offline generation canceled");
            }
        }finally{
            done.countDown();
            try{Runtime.getRuntime().removeShutdownHook(shutdown);}
            catch(IllegalStateException shuttingDown){/* The running hook awaits done. */}
            finally{if(interrupted)Thread.currentThread().interrupt();}
        }
    }
}
