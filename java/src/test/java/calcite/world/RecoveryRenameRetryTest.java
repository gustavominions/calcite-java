package calcite.world;
import java.io.*;
import java.nio.file.*;
import java.util.concurrent.atomic.AtomicInteger;
public final class RecoveryRenameRetryTest {
    public static void main(String[] args)throws Exception{
        var attempts=new AtomicInteger();var pauses=new AtomicInteger();
        NativeRecoveryAttempt.retryRecoveryMove(true,20,()->{
            if(attempts.incrementAndGet()<=20)throw new AccessDeniedException("local fixture");
        },pauses::incrementAndGet);
        if(attempts.get()!=21||pauses.get()!=20)throw new AssertionError("native final retry count");
        for(boolean windows:new boolean[]{false,true}){
            attempts.set(0);pauses.set(0);
            try{
                NativeRecoveryAttempt.retryRecoveryMove(windows,4,()->{
                    attempts.incrementAndGet();throw new AccessDeniedException("local fixture");
                },pauses::incrementAndGet);
                throw new AssertionError("failed rename reported as success");
            }catch(AccessDeniedException expected){}
            if(attempts.get()!=(windows?5:1)||pauses.get()!=(windows?4:0))throw new AssertionError("platform retry count");
        }
        attempts.set(0);
        try{
            NativeRecoveryAttempt.retryRecoveryMove(true,20,()->{
                attempts.incrementAndGet();throw new NoSuchFileException("local fixture");
            },()->{throw new AssertionError("missing source retried");});
            throw new AssertionError("missing source accepted");
        }catch(NoSuchFileException expected){}
        if(attempts.get()!=1)throw new AssertionError("missing source retried");
        try{
            NativeRecoveryAttempt.retryRecoveryMove(true,20,()->{throw new AccessDeniedException("local fixture");},
                    ()->{throw new InterruptedException();});
            throw new AssertionError("interrupt ignored");
        }catch(InterruptedIOException expected){if(!Thread.interrupted())throw new AssertionError("lost interrupt");}
        System.out.println("native recovery rename retry counts, denial, absent source and cancellation passed");
    }
}
