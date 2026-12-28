package calcite.plugin;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.Objects;
import java.util.Optional;

/** Owns a concrete ABI backend and its owner-thread service bindings. */
public final class CalciteV1ModuleSession implements AutoCloseable {
    private final Thread owner = Thread.currentThread();
    private final CalciteV1PluginRuntime.Module module;
    private final CalciteV1EndpointSession session;
    private final ArrayDeque<Long> faults;
    private boolean closed;

    private CalciteV1ModuleSession(CalciteV1PluginRuntime.Module module, CalciteV1EndpointSession session,
                                   ArrayDeque<Long> faults) {
        this.module = module;
        this.session = session;
        this.faults = faults;
    }

    /** The caller must admit the plugin and determine its grants before opening its backend. */
    public static CalciteV1ModuleSession open(String id, long granted, long features,
            CalciteV1PluginRuntime.Factory factory, CalciteV1EventRegistration.Binding registration,
            CalciteV1EndpointSession.Services services) throws IOException {
        CalciteV1PluginRuntime.Module module = null;
        try {
            module = Objects.requireNonNull(factory.open());
            if ((module.abiVersion() >>> 16) != CalciteV1Catalog.ABI_MAJOR || !module.bind())
                throw new IOException("incompatible or unbound plugin: " + id);
            if(module.stockMenuProfile()&&(!id.equals(module.stockMenuOwnerId())||(granted&65)!=65||features!=33||(granted&~module.stockMenuRequestedGrants())!=0))
                throw new IOException("stock menu profile requires explicit existing virtual/events grants and features");
            if(module.stockWorldStateProfile()&&(!id.equals(module.stockWorldStateOwnerId())||(granted&1)!=1||features!=1||
                    (granted&~module.stockWorldStateRequestedGrants())!=0))
                throw new IOException("stock world-state profile requires explicit events grant and core feature");
            var backend = module;
            var faults = new ArrayDeque<Long>();
            var hooks = new CalciteV1EndpointSession.Hooks(
                    (call, core) -> {
                        int status=invoke(id,core,()->backend.onLoad(call.token(),core));
                        if(status<0)reportReturn(id,"load",status,core);
                        return status;
                    },
                    (call, core) -> {
                        int status = invoke(id, core, () -> backend.onCall(call.token(), call.kind(), call.target(), call.inputLength(), core));
                        if (status < 0 && call.kind() != 10) {
                            recordFault(faults);
                            reportReturn(id,"callback",status,core);
                        }
                        return status;
                    },
                    Optional.of((call, core) -> {
                        int status=invoke(id,core,()->backend.onUnload(call.token(),core));
                        if(status<0&&status!=CalciteV1.UNSUPPORTED)reportReturn(id,"unload",status,core);
                        return status;
                    }));
            var endpoint=new CalciteV1EndpointSession(id,granted,features,registration,hooks,services);
            endpoint.bindMeasuredCpu(backend.measureCallThreadCpu());
            if(backend.stockWorldStateProfile())endpoint.bindStockWorldStateProfile();
            return new CalciteV1ModuleSession(module,endpoint,faults);
        } catch (Exception | LinkageError failure) {
            if (module != null) {
                try { module.close(); }
                catch (Exception | LinkageError closeFailure) { failure.addSuppressed(closeFailure); }
            }
            if (failure instanceof IOException io) throw io;
            throw new IOException("could not open plugin " + id, failure);
        }
    }

    private static void recordFault(ArrayDeque<Long> faults){
        long now=System.nanoTime();
        while(!faults.isEmpty()&&now-faults.peekFirst()>60_000_000_000L)faults.removeFirst();
        faults.addLast(now);
    }
    void bindOptionalRawTickBudget(String id,java.util.function.LongSupplier clock,boolean realAnchor){
        if(!module.rawTickBudget())return;
        session.bindRawTickMeter(new CalciteV1RawTickMeter(clock,realAnchor),core->{
            recordFault(faults);
            reportReturn(id,"callback",-15,core);
        });
    }
    private static String oneLine(String message){
        return message.replaceAll("[\\p{Cntrl}&&[^\\t]]","?");
    }

    private static void reportReturn(String id,String phase,int status,CalciteV1Core core){
        String why=core.lastErrorMessage();
        System.err.println("plugin "+id+" "+phase+" returned "+status+": "
                +(why.isEmpty()?CalciteV1Core.statusName(status):oneLine(why)));
    }

    @FunctionalInterface private interface Call { int run() throws Exception; }
    private static int invoke(String id, CalciteV1Core core, Call call) {
        try { return call.run(); }
        catch (RuntimeException failure) { throw failure; }
        catch (Exception | LinkageError | AssertionError failure) {
            String why=failure.getMessage();
            throw new IllegalStateException("plugin backend failed: "
                    +oneLine(why==null||why.isEmpty()?failure.getClass().getSimpleName():why),failure);
        }
        finally {
            for (var entry : core.logs()) {
                String message = oneLine(entry.message());
                System.err.println("plugin " + id + " [" + entry.level() + "] " + message);
            }
        }
    }

    public boolean faultLimitReached() {
        if (Thread.currentThread() != owner) throw new IllegalStateException("foreign plugin session owner");
        return faults.size() >= 5;
    }

    boolean stockMenuProfile(){return module.stockMenuProfile();}
    boolean stockWorldStateProfile(){return module.stockWorldStateProfile();}

    public CalciteV1EndpointSession session() {
        if (Thread.currentThread() != owner || closed) throw new IllegalStateException("plugin session unavailable");
        return session;
    }

    /** Revoke bindings before releasing the backend. Graceful unload is explicit. */
    @Override public void close() {
        if (Thread.currentThread() != owner) throw new IllegalStateException("foreign plugin session owner");
        if (closed) return;
        session.close();
        closed = true;
        try { module.close(); }
        catch (Exception | LinkageError failure) { throw new IllegalStateException("could not close plugin backend", failure); }
    }
}
