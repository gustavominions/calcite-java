package calcite.runtime;

import java.io.IOException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

public final class PreparedStorageWriteTest {
    public static void main(String[] args) throws Exception {
        waitsForActualStorage(false);
        waitsForActualStorage(true);
        System.out.println("Prepared storage: caller interruption neither cancels a write nor hides its result");
    }

    private static void waitsForActualStorage(boolean fail) throws Exception {
        var writing = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var waitingAgain = new CountDownLatch(1);
        var result = new AtomicReference<Throwable>();
        var storageFailure = new IOException("fixture write failed");
        var task = new FutureTask<Void>(() -> {
            writing.countDown();
            release.await();
            if (fail) throw storageFailure;
            return null;
        }) {
            @Override public Void get() throws InterruptedException, java.util.concurrent.ExecutionException {
                if (!Thread.currentThread().isInterrupted()) waitingAgain.countDown();
                return super.get();
            }
        };
        var worker = Thread.ofPlatform().daemon().start(task);
        require(writing.await(5, TimeUnit.SECONDS));
        var caller = Thread.ofPlatform().daemon().start(() -> {
            Thread.currentThread().interrupt();
            try {
                PreparedLocalService.awaitStorageWrite(task);
                require(!fail);
            } catch (Throwable failure) {
                result.set(failure);
            } finally {
                if (!Thread.currentThread().isInterrupted())
                    result.set(new AssertionError("caller interruption was lost"));
            }
        });
        try {
            require(waitingAgain.await(5, TimeUnit.SECONDS));
            require(caller.isAlive() && worker.isAlive() && !task.isCancelled());
        } finally {
            release.countDown();
        }
        caller.join(5_000);
        worker.join(5_000);
        require(!caller.isAlive() && !worker.isAlive());
        require(result.get() == (fail ? storageFailure : null));
    }

    private static void require(boolean valid) {
        if (!valid) throw new AssertionError("expected real, uncancelled storage result");
    }
}
