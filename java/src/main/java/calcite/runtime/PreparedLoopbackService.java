package calcite.runtime;

import calcite.game.PlayerEffects;
import calcite.wire.LoginConfigurationSession;
import calcite.wire.LoginConfigurationSession.VerifiedSpawnPreparation;
import calcite.wire.PinnedStockRecipeBook;
import calcite.wire.PinnedStockRecipeUpdate;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.PreparedLoopbackLauncher;
import calcite.wire.ProtocolException;
import calcite.world.SavedWorldStart;
import java.io.Closeable;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.IntSupplier;
import java.util.function.LongSupplier;

/** One explicit direct-verifier loopback session and pose-only continuity. Not a ServerMain mode. */
public final class PreparedLoopbackService {
    private PreparedLoopbackService() {}

    public record Policy(String brand,UUID sessionId,int compressionThreshold,boolean verifyAddress,
                         TickRate rate,LongSupplier spawnRandom,IntSupplier entityIds,long tickBudget,Duration drainTimeout) {
        public Policy {
            Objects.requireNonNull(brand);Objects.requireNonNull(sessionId);Objects.requireNonNull(rate);
            Objects.requireNonNull(spawnRandom);Objects.requireNonNull(entityIds);Objects.requireNonNull(drainTimeout);
            if(tickBudget<1||drainTimeout.isNegative()||drainTimeout.isZero()||drainTimeout.compareTo(Duration.ofMinutes(1))>0)
                throw new IllegalArgumentException("invalid prepared loopback tick or drain budget");
        }
    }

    public record Completion(long completedTicks,boolean poseSaved) {}
    private record RecipeAssets(PinnedStockRecipeUpdate update,PinnedStockRecipeBook catalog) {}
    private enum Route { POSE, DRY_WALK_WITH_OPTIONS }

    @FunctionalInterface public interface AfterTick {
        /** Called on the owner after a Play turn; false stops input and drains the existing writer. */
        boolean continuePlaying(PreparedWorldPlay play)throws IOException;
    }

    /** Takes the already bound one-shot launcher. The caller owns the verifier and its deadlines. */
    public static Completion run(PreparedLoopbackLauncher launcher,Path save,PinnedVanillaRegistrySnapshot registries,
            LoginConfigurationSession.SessionVerifier verifier,Policy policy,PreparedJoinPresentation.OwnerSource presentation,
            AfterTick afterTick)throws IOException,InterruptedException {
        return run(launcher,save,registries,verifier,policy,presentation,afterTick,null,Route.POSE);
    }

    /** Explicit continuity for an existing supported saved recipe book. No crafting or reload path. */
    public static Completion runWithSavedRecipes(PreparedLoopbackLauncher launcher,Path save,PinnedVanillaRegistrySnapshot registries,
            LoginConfigurationSession.SessionVerifier verifier,Policy policy,PreparedJoinPresentation.OwnerSource presentation,
            AfterTick afterTick,PinnedStockRecipeUpdate update,PinnedStockRecipeBook catalog)throws IOException,InterruptedException {
        return run(launcher,save,registries,verifier,policy,presentation,afterTick,
                new RecipeAssets(Objects.requireNonNull(update),Objects.requireNonNull(catalog)),Route.POSE);
    }

    /** Opt in to ordinary dry walking and bounded Play client options on the same verified loopback owner. */
    public static Completion runWithDryWalkingAndOptions(PreparedLoopbackLauncher launcher,Path save,
            PinnedVanillaRegistrySnapshot registries,LoginConfigurationSession.SessionVerifier verifier,Policy policy,
            PreparedJoinPresentation.OwnerSource presentation,AfterTick afterTick)throws IOException,InterruptedException {
        return run(launcher,save,registries,verifier,policy,presentation,afterTick,null,Route.DRY_WALK_WITH_OPTIONS);
    }

    private static Completion run(PreparedLoopbackLauncher launcher,Path save,PinnedVanillaRegistrySnapshot registries,
            LoginConfigurationSession.SessionVerifier verifier,Policy policy,PreparedJoinPresentation.OwnerSource presentation,
            AfterTick afterTick,RecipeAssets assets,Route route)throws IOException,InterruptedException {
        Objects.requireNonNull(launcher);
        try(launcher;var world=SavedWorldStart.openWithPlayerPoseContinuity(save)) {
            var worldRegistries=world.registry(registries);
            var session=new LoginConfigurationSession(verifier,world.configuration(worldRegistries,policy.brand()),policy.sessionId(),
                    policy.compressionThreshold(),policy.verifyAddress());
            return drive(world,worldRegistries,policy,presentation,afterTick,prep->launcher.run(session,prep),launcher::close,assets,route);
        }
    }

    @FunctionalInterface interface VerifyAndPlay {
        void run(VerifiedSpawnPreparation prep)throws IOException;
    }

    private static Completion drive(SavedWorldStart world,PinnedVanillaRegistrySnapshot registries,Policy policy,
            PreparedJoinPresentation.OwnerSource presentation,AfterTick afterTick,VerifyAndPlay connection,
            Closeable abort)throws IOException,InterruptedException {
        return drive(world,registries,policy,presentation,afterTick,connection,abort,null,Route.POSE);
    }

    private static Completion drive(SavedWorldStart world,PinnedVanillaRegistrySnapshot registries,Policy policy,
            PreparedJoinPresentation.OwnerSource presentation,AfterTick afterTick,VerifyAndPlay connection,
            Closeable abort,RecipeAssets assets,Route route)throws IOException,InterruptedException {
        Objects.requireNonNull(presentation);Objects.requireNonNull(afterTick);
        if(assets!=null&&route!=Route.POSE)throw new IllegalArgumentException("prepared recipes require the pose route");
        var gate=new OwnerGate();
        var packets=new PreparedJoinPresentation(registries,(ack,placed)->{
            var view=presentation.capture(ack,placed);
            if(!policy.rate().snapshot().equals(view.ticking()))throw new ProtocolException("join tick snapshot differs from the running owner");
            if(!view.effects().active().isEmpty()||!PlayerEffects.read(placed.savedData()).effects().isEmpty())
                throw new ProtocolException("pose-only loopback has no active effect owner");
            return view;
        });
        try(var storage=Executors.newSingleThreadExecutor(Thread.ofPlatform().name("calcite-verified-storage").factory());
                var reader=Executors.newThreadPerTaskExecutor(Thread.ofVirtual().name("calcite-verified-peer").factory())) {
            PreparedWorldPlay.VerifiedOwner factory = receipt -> storageResult(storage.submit(() -> {
                if(route==Route.DRY_WALK_WITH_OPTIONS)return PreparedWorldPlay.prepareDryWalking(world,receipt.result(),
                        policy.spawnRandom(),policy.entityIds(),packets);
                if(assets!=null)return PreparedWorldPlay.prepareWithSavedRecipes(world,receipt.result(),policy.spawnRandom(),
                        policy.entityIds(),packets,assets.update(),assets.catalog());
                return PreparedWorldPlay.prepare(world,receipt.result(),policy.spawnRandom(),policy.entityIds(),packets);
            }));
            var preparation=route==Route.DRY_WALK_WITH_OPTIONS
                    ? PreparedWorldPlay.verifiedPreparationWithClientOptions(factory,gate::publish)
                    : PreparedWorldPlay.verifiedPreparationWithOrdinaryHelp(factory,gate::publish);
            var exchange=reader.submit(()->{connection.run(preparation);return null;});
            var loop=new AtomicReference<TickLoop>();
            var failed=new AtomicReference<IOException>();
            try(var ticks=new TickLoop(policy.rate(),nanos->{
                var current=loop.get();
                if(exchange.isDone()){current.requestStop();return false;}
                try {
                    var owner=gate.current();
                    if(owner!=null)owner.tick(TimeUnit.NANOSECONDS.toMillis(nanos));
                    if(exchange.isDone()||owner!=null&&owner.playing()&&!afterTick.continuePlaying(owner))current.requestStop();
                    else if(current.completedTicks()+1>=policy.tickBudget())throw new IOException("prepared loopback tick budget exhausted");
                    return true;
                }catch(IOException|RuntimeException error){
                    failed.set(io("prepared loopback owner failed",error));
                    current.requestStop();
                    return false;
                }
            },ignored->{},gate::stopOnOwner)) {
                loop.set(ticks);
                ticks.start();
                ticks.awaitStopped();
                if(ticks.failure().isPresent())throw new IOException("prepared loopback owner did not stop cleanly",ticks.failure().orElseThrow());
                if(failed.get()!=null)throw failed.get();
                awaitExchange(exchange,policy.drainTimeout());
                var owner=gate.current();
                if(owner==null)throw new IOException("loopback exchange completed without a prepared owner");
                boolean saved=storageResult(storage.submit((java.util.concurrent.Callable<Boolean>)owner::flushVerifiedPose));
                return new Completion(ticks.completedTicks(),saved);
            }catch(IOException|InterruptedException|RuntimeException|Error failure){
                if(!exchange.isDone()) {
                    try { abort.close(); }
                    catch(IOException close) { failure.addSuppressed(close); }
                    finally { exchange.cancel(true); }
                }
                throw failure;
            }
        }
    }

    private static final class OwnerGate {
        private PreparedWorldPlay owner;
        private boolean stopped;

        synchronized void publish(PreparedWorldPlay prepared) {
            if(stopped||owner!=null)throw new IllegalStateException("verified owner cannot be published after stop or twice");
            owner=prepared;
        }

        synchronized PreparedWorldPlay current(){return owner;}

        void stopOnOwner() {
            PreparedWorldPlay closing;
            synchronized(this){stopped=true;closing=owner;}
            if(closing!=null)closing.close();
        }
    }

    private static void awaitExchange(Future<?> exchange,Duration timeout)throws IOException,InterruptedException {
        try { exchange.get(timeout.toNanos(),TimeUnit.NANOSECONDS); }
        catch(TimeoutException error){throw new IOException("prepared loopback reader/writer did not drain",error);}
        catch(ExecutionException error){throw io("prepared loopback exchange failed",error.getCause());}
    }

    /** Keep the world lease until storage preparation or an already authorized flush returns. */
    private static <T> T storageResult(Future<T> task)throws IOException {
        boolean interrupted=false;
        try {
            for(;;) {
                try { return task.get(); }
                catch(InterruptedException stop){interrupted=true;}
                catch(ExecutionException error){throw io("prepared loopback storage failed",error.getCause());}
            }
        }finally{if(interrupted)Thread.currentThread().interrupt();}
    }

    private static IOException io(String message,Throwable failure) {
        return failure instanceof IOException existing?existing:new IOException(message,failure);
    }
}
