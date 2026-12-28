package calcite.plugin;

import calcite.runtime.PreparedCohortService.Player;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;
import javax.tools.ToolProvider;

/** End-to-end integration tests against real ServiceLoader JARs created by the JDK. */
public final class PluginHostTest {
    private static final String STATE_MARKER = "calcite.fixture.initialized";
    private static final String CLASS_SOURCE = """
            package fixture;
            import calcite.plugin.*;
            import java.nio.charset.StandardCharsets;
            import java.util.UUID;
            public class Fixture implements CalcitePlugin {
                static { System.setProperty("calcite.fixture.initialized", "yes"); }
                private static byte[] data(String value) { return value.getBytes(StandardCharsets.UTF_8); }
                private static String text(byte[] value) { return new String(value, StandardCharsets.UTF_8); }
                private static final UUID PLAYER = UUID.fromString("b83497a1-6020-4207-a40f-88c05a68dbba");
                private static final PluginDataKey SAVED = PluginDataKey.global(PluginDataKey.Lifetime.SAVED, "count");
                private static final PluginDataKey WORLD = PluginDataKey.world("minecraft:overworld", PluginDataKey.Lifetime.SESSION, "count");
                private static final PluginDataKey PERSON = PluginDataKey.player(PLAYER, PluginDataKey.Lifetime.SESSION, "count");

                public void onLoad(PluginContext cx) {
                    cx.log("load " + cx.pluginId());
                    if (cx.pluginId().equals("badload")) {
                        cx.write(SAVED, data("bad"));
                        cx.schedule(0, 0, c -> c.log("leaked-task"));
                        cx.subscribe("touch", PluginContext.Priority.LATE, c -> c.log("leaked-load-handler"));
                        throw new IllegalStateException("planned load failure");
                    }
                    if (cx.pluginId().equals("noevents")) {
                        cx.subscribe("touch", PluginContext.Priority.NORMAL, c -> c.log("illegal"));
                    }
                    if (cx.pluginId().equals("tick-order")) {
                        cx.schedule(0, 0, c -> c.log("loaded-task " + c.tick()));
                        cx.subscribe("tick_start", PluginContext.Priority.NORMAL, c -> {
                            long announced = java.nio.ByteBuffer.wrap(c.currentEvent().fields().get("tick"))
                                    .order(java.nio.ByteOrder.LITTLE_ENDIAN).getLong();
                            c.log("started " + announced + " " + c.tick());
                            if (announced == 1) c.schedule(0, 0, task -> task.log("deferred-task " + task.tick()));
                        });
                        return;
                    }
                    if (cx.pluginId().equals("presence")) {
                        cx.write(WORLD, data("world"));
                        for (String name : new String[]{"player_joined", "player_left"})
                            cx.subscribe(name, PluginContext.Priority.NORMAL, c -> {
                                var fields = c.currentEvent().fields();
                                UUID id = UUID.fromString(text(fields.get("uuid")));
                                long entity = java.nio.ByteBuffer.wrap(fields.get("entity"))
                                        .order(java.nio.ByteOrder.LITTLE_ENDIAN).getLong();
                                var session = PluginDataKey.player(id, PluginDataKey.Lifetime.SESSION, "count");
                                var saved = PluginDataKey.player(id, PluginDataKey.Lifetime.SAVED, "count");
                                c.log(name + " " + entity + " " + c.read(session).isPresent()
                                        + " " + c.read(saved).isPresent() + " " + c.read(WORLD).isPresent());
                                c.write(session, data("session"));
                                c.write(saved, data("saved"));
                            });
                        return;
                    }
                    if (!cx.pluginId().equals("alpha")) return;
                    cx.log("saved " + cx.read(SAVED).map(Fixture::text).orElse("empty"));
                    cx.log("world " + cx.read(WORLD).map(Fixture::text).orElse("empty"));
                    cx.log("player " + cx.read(PERSON).map(Fixture::text).orElse("empty"));
                    cx.write(SAVED, data("working"));
                    cx.subscribe("remove_saved",PluginContext.Priority.NORMAL,c->c.remove(SAVED));
                    cx.write(WORLD, data("world-visit"));
                    cx.write(PERSON, data("player-visit"));
                    cx.schedule(0, 2, c -> c.log("timer " + c.tick()));
                    cx.subscribe("touch", PluginContext.Priority.EARLY, c -> {
                        try {
                            cx.tick();
                            throw new AssertionError("load context escaped its lifetime");
                        } catch (IllegalStateException expected) {
                            c.log("stale context refused");
                        }
                        c.setCancelled(true);
                        c.replaceField("text", data("early"));
                    });
                    cx.subscribe("touch", PluginContext.Priority.NORMAL, c -> {
                        if (!c.currentEvent().cancelled()) throw new AssertionError("priority order");
                        if (!"early".equals(text(c.currentEvent().fields().get("text"))))
                            throw new AssertionError("early write not visible");
                        c.setCancelled(false);
                        c.replaceField("text", data("normal"));
                    });
                    cx.subscribe("touch", PluginContext.Priority.OBSERVE, c -> {
                        try {
                            c.replaceField("text", data("observer mutation"));
                            throw new AssertionError("observer was allowed to mutate");
                        } catch (IllegalStateException expected) {
                            c.log("observer " + text(c.currentEvent().fields().get("text")));
                        }
                    });
                    cx.subscribe("fault", PluginContext.Priority.NORMAL, c -> {
                        c.setCancelled(true);
                        c.replaceField("text", data("discard"));
                        c.write(SAVED, data("discard"));
                        if (!"discard".equals(text(c.read(SAVED).orElseThrow())))
                            throw new AssertionError("missing read-your-writes");
                        c.schedule(0, 0, t -> t.log("leaked-event-task"));
                        throw new IllegalStateException("planned event failure");
                    });
                    cx.subscribe("session", PluginContext.Priority.NORMAL, c -> {
                        c.log("session " + c.read(WORLD).isPresent() + " " + c.read(PERSON).isPresent());
                    });
                }

                public void onUnload(PluginContext ctx) {
                    ctx.log("unload");
                }
            }
            """;

    private PluginHostTest() {}

    public static void main(String[] args) throws Exception {
        Path testRoot = Files.createTempDirectory("calcite-java-plugin-test");
        try {
            Path classes = compileFixture(testRoot);
            runTrustedLifecycle(testRoot, classes);
            playerPresence(testRoot, classes);
            tickOrder(testRoot, classes);
            testLoadAndDependencyOrdering(testRoot, classes);
            lastOwnedRecordRemoval(testRoot,classes);
            verifyAbi();
            System.out.println("PluginHostTest passed: lifecycle, isolation, transactional events/tasks/data, dependency order, ABI gates");
        } finally {
            try (var contents = Files.walk(testRoot)) {
                for (Path p : contents.sorted(java.util.Comparator.reverseOrder()).toList()) Files.deleteIfExists(p);
            }
        }
    }

    private static void tickOrder(Path root, Path classes) throws Exception {
        var plugin=jar(root,classes,"tick-order","events","",false);
        var log=new ArrayList<String>();
        try(var host=host(root.resolve("tick-order-store"),Set.of("tick-order"),log)){
            host.loadTrusted(plugin);
            host.startTick(1);
            try {
                host.startTick(1);
                throw new AssertionError("duplicate tick was accepted");
            } catch(IllegalArgumentException expected) {
                check(expected.getMessage().contains("tick must increase"),"duplicate tick diagnostic");
            }
            host.startTick(2);
            check(log.stream().filter(line->line.contains(" started ")||line.contains("-task "))
                    .map(line->line.substring("plugin tick-order: ".length())).toList()
                    .equals(List.of("started 1 1","loaded-task 1","started 2 2","deferred-task 2")),
                    "tick_start must see the current tick and delay newly scheduled work: "+log);
        }
    }

    private static void playerPresence(Path root, Path classes) throws Exception {
        var plugin = jar(root, classes, "presence", "events,persistence", "", false);
        var log = new ArrayList<String>();
        try (var host = host(root.resolve("presence-store"), Set.of("presence"), log)) {
            host.loadTrusted(plugin);
            var presence = new PluginPlayerPresence(host);
            UUID a = new UUID(1, 1), b = new UUID(1, 2);
            var first = new Player(a, 10, "minecraft:overworld", null);
            var other = new Player(b, 11, "minecraft:overworld", null);
            var transfer = new Player(a, 10, "minecraft:the_nether", null);
            var reconnect = new Player(a, 12, "minecraft:overworld", null);
            presence.update(List.of(first, other));
            presence.update(List.of(transfer, other));
            presence.update(List.of(reconnect, other));
            presence.update(List.of(other));
            presence.update(List.of());
            presence.update(List.of());
            var events = log.stream().filter(line -> line.contains(" player_joined ") || line.contains(" player_left "))
                    .map(line -> line.substring(line.indexOf(" player_")+1)).toList();
            check(events.equals(List.of("player_joined 10 false false true", "player_joined 11 false false true",
                    "player_left 10 true true true", "player_joined 12 false true true",
                    "player_left 12 true true true", "player_left 11 true true true")), "wrong player session lifecycle " + events);
        }
    }

    private static void runTrustedLifecycle(Path root, Path classes) throws Exception {
        var alpha = jar(root, classes, "alpha", "events,persistence", "", false);
        var badload = jar(root, classes, "badload", "events,persistence", "", false);
        var noevents = jar(root, classes, "noevents", "", "", false);
        var indexed = jar(root, classes, "indexing", "", "", true);
        var log = new ArrayList<String>();
        Path storeRoot = root.resolve("store");
        System.clearProperty(STATE_MARKER);
        try (PluginHost host = host(storeRoot, Set.of(), log)) {
            check(host.inspect(alpha).id().equals("alpha"), "inert manifest inspection");
            expectFailure(() -> host.loadTrusted(alpha), "not trusted");
            check(System.getProperty(STATE_MARKER) == null, "refusal executed plugin initializer");
        }
        try (PluginHost host = host(storeRoot, Set.of("alpha", "badload", "noevents", "indexing"), log)) {
            check(host.loadTrusted(alpha).enabled(), "loaded provider");
            check("yes".equals(System.getProperty(STATE_MARKER)), "initializer absent");
            expectFailure(() -> host.loadTrusted(alpha), "Duplicate");
            expectFailure(() -> host.loadTrusted(badload), "Plugin load failed");
            expectFailure(() -> host.loadTrusted(noevents), "Plugin load failed");
            expectFailure(() -> host.loadTrusted(indexed), "package index");
            check(host.plugins().size() == 1, "failed providers visible");
            check(!Files.exists(storeRoot.resolve("badload/records-v1.bin")), "failed load persisted data");
            var original = event("touch");
            var result = host.dispatch(original);
            check(!result.cancelled(), "later callback must be able to uncancel");
            check("normal".equals(text(result.fields().get("text"))), "event mutation not committed");
            check("original".equals(text(original.fields().get("text"))), "event was not defensively copied");
            byte[] returned = result.fields().get("text");
            returned[0] = 0;
            check("normal".equals(text(result.fields().get("text"))), "event fields mutable by caller");
            check(log.stream().anyMatch(s -> s.contains("stale context refused")), "stale context check missing");
            check(log.stream().anyMatch(s -> s.contains("observer normal")), "observer did not see final event");
            host.advanceTick(0);
            check(log.stream().noneMatch(s -> s.contains("timer")), "zero-delay task ran in the same tick");
            host.advanceTick(1);
            host.advanceTick(2);
            host.advanceTick(3);
            check(timers(log) == 2, "recurring tasks not scheduled deterministically");
            host.dispatch(new PluginEvent("session", PluginEvent.Scope.GLOBAL, false, Map.of(), Set.of()));
            check(log.stream().anyMatch(s -> s.endsWith("session true true")), "session state absent");
            host.forgetWorldSession("minecraft:overworld");
            host.forgetPlayerSession(java.util.UUID.fromString("b83497a1-6020-4207-a40f-88c05a68dbba"));
            host.dispatch(new PluginEvent("session", PluginEvent.Scope.GLOBAL, false, Map.of(), Set.of()));
            check(log.stream().anyMatch(s -> s.endsWith("session false false")), "expired session records continue to exist");
            var fault = event("fault");
            check(fault.equals(host.dispatch(fault)), "event rollback on failure");
            check(fault.equals(host.dispatch(fault)), "second rollback on failure");
            check(!host.plugins().getFirst().enabled(), "fault window did not disable");
            host.advanceTick(4);
            host.advanceTick(5);
            check(timers(log) == 2, "disabled plugin kept tasks");
            check(log.stream().noneMatch(s -> s.contains("leaked-")), "failed callback committed staged work");
            host.flush();
        }
        try (PluginHost host = host(storeRoot, Set.of("alpha"), log)) {
            host.loadTrusted(alpha);
            check(log.stream().anyMatch(s -> s.endsWith("saved working")), "saved state absent or corrupt after restart");
            check(log.stream().anyMatch(s -> s.endsWith("world empty")), "session state persisted");
        }
        Files.write(storeRoot.resolve("alpha/records-v1.bin"), new byte[]{1}, java.nio.file.StandardOpenOption.APPEND);
        try (PluginHost host = host(storeRoot, Set.of("alpha"), log)) {
            expectFailure(() -> host.loadTrusted(alpha), "Trailing data");
        }
    }

    private static void lastOwnedRecordRemoval(Path root,Path classes)throws Exception {
        var plugin=jar(root.resolve("tomb-plugin"),classes,"alpha","events,persistence","",false);
        var storage=root.resolve("tomb-host");var log=new ArrayList<String>();
        var file=storage.resolve("alpha/records-v1.bin");
        try(var host=host(storage,Set.of("alpha"),log)){
            host.loadTrusted(plugin);host.flush();
            check(Files.isRegularFile(file),"host did not save owned record");
            host.dispatch(event("remove_saved"));host.flush();
            check(!Files.exists(file),"host retained the last deleted record");
        }
        log.clear();
        try(var host=host(storage,Set.of("alpha"),log)){
            host.loadTrusted(plugin);
            check(log.stream().anyMatch(s->s.endsWith("saved empty")),"deleted host record came back on restart");
        }
    }

    private static void testLoadAndDependencyOrdering(Path root, Path classes) throws Exception {
        var alpha = jar(root.resolve("deps"), classes, "alpha", "events,persistence", "beta", false);
        var beta = jar(root.resolve("deps"), classes, "beta", "", "", false);
        var zeta = jar(root.resolve("deps"), classes, "zeta", "", "beta", false);
        var missing = jar(root.resolve("deps"), classes, "missing", "", "nonexistent", false);
        var c1 = jar(root.resolve("deps"), classes, "cyc-one", "", "cyc-two", false);
        var c2 = jar(root.resolve("deps"), classes, "cyc-two", "", "cyc-one", false);
        try (PluginHost host = host(root.resolve("dependency-data"),
                Set.of("alpha", "beta", "zeta", "missing", "cyc-one", "cyc-two"), new ArrayList<>())) {
            var report = host.loadTrusted(List.of(zeta, missing, c2, c1, alpha, beta));
            check(report.loaded().stream().map(PluginHost.PluginInfo::id).toList()
                    .equals(List.of("beta", "alpha", "zeta")), "hard dependencies and ID ties");
            check(report.rejected().keySet().equals(Set.of("missing", "cyc-one", "cyc-two")),
                    "dependency rejection did not separate invalid plugins");
        }
    }

    private static void verifyAbi() {
        check(CalciteV1Catalog.ABI_MAJOR == 1 && CalciteV1Catalog.ABI_MINOR == 1, "exact upstream ABI");
        check(CalciteV1Catalog.FUNCTIONS.size() == 199 && CalciteV1Catalog.EVENTS.size() == 58
                && CalciteV1Catalog.PROVIDERS.size() == 15, "catalog completeness");
        var handle = CalciteV1.Handle.make(255, 0xfedc_ba98L, 0xab_cdef);
        check(handle.raw() == 0xffab_cdef_fedc_ba98L && handle.kind() == 255 && handle.index() == 0xfedc_ba98L
                && handle.generation() == 0xab_cdef, "ABI handle bit order");
        var context = CalciteV1.ContextToken.make(CalciteV1.Scope.GLOBAL, true, 0xab_1234, 0x8765_4321L);
        check(context.raw() == 0x12ab_1234_8765_4321L && context.inLoad() && context.slot() == 0x8765_4321L
                && context.serial() == 0xab1234, "ABI context bit order");
        int subscribe = CalciteV1Catalog.FUNCTIONS.stream().filter(x -> x.name().equals("event_subscribe"))
                .findFirst().orElseThrow().id();
        int capability = CalciteV1Catalog.CAPABILITIES.get("events");
        var now = new CalciteV1.Invocation(context, 1L << capability, 1);
        check(CalciteV1.checkCall(subscribe, context, now) == CalciteV1.OK, "valid scope, phase and capability");
        check(CalciteV1.checkCall(99999, null, null) == CalciteV1.UNSUPPORTED, "unknown ABI function");
        check(CalciteV1.checkCall(subscribe, new CalciteV1.ContextToken(context.raw() ^ 1), now)
                == CalciteV1.STALE_CONTEXT, "must compare exact token");
        check(CalciteV1.checkCall(subscribe, context, new CalciteV1.Invocation(context, 0, 0))
                == CalciteV1.UNSUPPORTED, "feature gate precedes capability");
        check(CalciteV1.checkCall(subscribe, context, new CalciteV1.Invocation(context, 0, 1))
                == CalciteV1.MISSING_CAPABILITY, "capability gate");
        var ready = CalciteV1.ContextToken.make(CalciteV1.Scope.GLOBAL, false, 0, 0);
        check(CalciteV1.checkCall(subscribe, ready, new CalciteV1.Invocation(ready, 0, 0))
                == CalciteV1.WRONG_PHASE, "phase gate before feature");
        var net = CalciteV1.ContextToken.make(CalciteV1.Scope.NET, true, 0, 0);
        check(CalciteV1.checkCall(subscribe, net, new CalciteV1.Invocation(net, 1L << capability, 1))
                == CalciteV1.WRONG_SCOPE, "scope gate");
    }

    private static Path compileFixture(Path root) throws IOException {
        Path source = root.resolve("Fixture.java");
        Path classes = Files.createDirectory(root.resolve("classes"));
        Files.writeString(source, CLASS_SOURCE, StandardCharsets.UTF_8);
        var compiler = ToolProvider.getSystemJavaCompiler();
        check(compiler != null, "integration fixture requires a JDK");
        int result = compiler.run(null, null, null, "--release", "21", "-classpath",
                System.getProperty("java.class.path"), "-d", classes.toString(), source.toString());
        check(result == 0, "fixture not compiled");
        return classes;
    }

    private static Path jar(Path directory, Path classes, String id, String capabilities,
                            String requires, boolean index) throws IOException {
        Files.createDirectories(directory);
        Path path = directory.resolve(id + ".jar");
        var manifest = new Manifest();
        var attributes = manifest.getMainAttributes();
        attributes.put(Attributes.Name.MANIFEST_VERSION, "1.0");
        attributes.putValue("Calcite-Java-SPI", "1");
        attributes.putValue("Calcite-Plugin-Id", id);
        attributes.putValue("Calcite-Plugin-Version", "1.0.0");
        attributes.putValue("Calcite-Capabilities", capabilities);
        attributes.putValue("Calcite-Requires", requires);
        try (var out = new JarOutputStream(Files.newOutputStream(path), manifest)) {
            out.putNextEntry(new JarEntry("fixture/Fixture.class"));
            Files.copy(classes.resolve("fixture/Fixture.class"), out);
            out.closeEntry();
            out.putNextEntry(new JarEntry("META-INF/services/calcite.plugin.CalcitePlugin"));
            out.write("fixture.Fixture\n".getBytes(StandardCharsets.UTF_8));
            out.closeEntry();
            if (index) {
                out.putNextEntry(new JarEntry("META-INF/INDEX.LIST"));
                out.write("JarIndex-Version: 1.0\n".getBytes(StandardCharsets.UTF_8));
                out.closeEntry();
            }
        }
        return path;
    }

    private static PluginHost host(Path storage, Set<String> trusted, List<String> log) throws IOException {
        return new PluginHost(storage, trusted, log::add, Duration.ofSeconds(30), 2, Duration.ofMinutes(1));
    }

    private static PluginEvent event(String name) {
        return new PluginEvent(name, PluginEvent.Scope.REGION, true,
                Map.of("text", "original".getBytes(StandardCharsets.UTF_8)), Set.of("text"));
    }

    private static long timers(List<String> log) {
        return log.stream().filter(s -> s.contains("timer")).count();
    }

    private static String text(byte[] bytes) { return new String(bytes, StandardCharsets.UTF_8); }

    private static void check(boolean okay, String what) {
        if (!okay) throw new AssertionError(what);
    }

    @FunctionalInterface
    private interface CheckedCallback { void run() throws Exception; }

    private static void expectFailure(CheckedCallback run, String expected) throws Exception {
        try {
            run.run();
            throw new AssertionError("expected failure: " + expected);
        } catch (IOException error) {
            if (error.getMessage() == null || !error.getMessage().contains(expected)) throw error;
        }
    }
}
