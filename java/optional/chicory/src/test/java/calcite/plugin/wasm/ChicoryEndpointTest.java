package calcite.plugin.wasm;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.concurrent.atomic.AtomicBoolean;

public final class ChicoryEndpointTest {
    private ChicoryEndpointTest() {}
    private static void check(boolean b) { if (!b) throw new AssertionError(); }
    private static byte[] hex(String s) { return HexFormat.of().parseHex(s); }
    private static byte[] utf(String s) { return s.getBytes(StandardCharsets.UTF_8); }
    private static void expect(Class<? extends Exception> type, String reason, Runnable fn) {
        try { fn.run(); }
        catch (RuntimeException e) {
            if (type.isInstance(e) && e.getMessage().contains(reason)) return;
            throw new AssertionError("unexpected refusal: " + e, e);
        }
        throw new AssertionError("accepted: " + reason);
    }
    private static int find(byte[] src, byte[] pattern) {
        for (int i = 0; i <= src.length - pattern.length; i++)
            if (Arrays.equals(src, i, i + pattern.length, pattern, 0, pattern.length)) return i;
        throw new AssertionError("fixture pattern missing");
    }
    private static byte[] replace(byte[] src, byte[] a, byte[] b) {
        check(a.length == b.length);
        var v = src.clone(); System.arraycopy(b, 0, v, find(v, a), b.length); return v;
    }
    private static void rejects(byte[] src, String reason) {
        expect(IllegalArgumentException.class, reason, () -> new ChicoryEndpoint("plug", src));
    }
    private static int var(byte[] b, int[] pos) {
        int x=0, sh=0, v;
        do { v = b[pos[0]++] & 255; x |= (v & 127) << sh; sh += 7; } while ((v & 128) != 0);
        return x;
    }
    private static void put(ByteArrayOutputStream os, int n) {
        while (n >= 128) { os.write((n & 127) | 128); n >>>= 7; }
        os.write(n);
    }
    // Add harmless const/drop pairs to the ABI query; fix both nested Wasm lengths.
    private static byte[] overBudget(byte[] b) {
        int[] p = {8};
        for (;;) {
            int tagAt = p[0], tag = b[p[0]++], len = var(b,p);
            if (tag != 10) { p[0] += len; continue; }
            int section = p[0]; int count = var(b,p); int first = var(b,p); int start = p[0];
            var body = new ByteArrayOutputStream(); body.write(0);
            for (int i=0; i<64; i++) body.writeBytes(hex("41001a"));
            body.write(b,start+1,first-1);
            var sectionBytes = new ByteArrayOutputStream(); put(sectionBytes,count); put(sectionBytes,body.size());
            sectionBytes.writeBytes(body.toByteArray()); sectionBytes.write(b,start+first,section+len-start-first);
            var all = new ByteArrayOutputStream(); all.write(b,0,tagAt); all.write(10); put(all,sectionBytes.size());
            all.writeBytes(sectionBytes.toByteArray()); return all.toByteArray();
        }
    }

    private static void versionedGeneralImports(byte[] echo) throws Exception {
        byte[] fixture = hex(Files.readString(Path.of("fixtures/abi-negotiation.hex")).replaceAll("\\s",""));
        var requested = GeneralWasmProfile.check(fixture).imports();
        check(requested.size() == 2 && requested.get(0).id() == 0 && requested.get(1).id() == 7);
        try (var ep = ChicoryEndpoint.general("link", fixture, 0, 1, null, null)) {
            var load = ep.load(new byte[0]);
            check(load.status() == 0 && Arrays.equals(hex("01000100"), load.output()));
            check(ep.call(0, 0, new byte[0]).status() == 19);
            check(ep.unload().status() == 0);
        }
        // Both import indices can resolve to a single host function of the same signature.
        byte[] repeated = replace(echo, utf("has_feature"), utf("abi_version"));
        check(GeneralWasmProfile.check(repeated).imports().size() == 8);
        try (var ep = ChicoryEndpoint.general("repeat", repeated, 0, 1, null, null)) {
            var load = ep.load(new byte[0]);
            check(load.status() == 0 && Arrays.equals(hex("01000100"), load.output()));
        }
        // event_flags has the same wire shape as abi_version but entered in 1.17.
        byte[] future = replace(fixture, utf("abi_version"), utf("event_flags"));
        expect(IllegalArgumentException.class, "event_flags requires ABI 1.17; host is 1.1",
                () -> ChicoryEndpoint.general("link", future, 0, 1, null, null));
        byte[] unknown = replace(fixture, utf("abi_version"), utf("not_defined"));
        expect(IllegalArgumentException.class, "unsupported Wasm import",
                () -> ChicoryEndpoint.general("link", unknown, 0, 1, null, null));
        byte[] wrongShape = replace(fixture, utf("abi_version"), utf("player_name"));
        check(GeneralWasmProfile.check(wrongShape).imports().getFirst().id() == 27);
        try (var linked = ChicoryEndpoint.general("link", wrongShape, 0, 1, null, null)) {
            throw new AssertionError("wrong import signature linked: "+linked);
        } catch (com.dylibso.chicory.wasm.UnlinkableException expected) {
            check(expected.getMessage().contains("incompatible import type"));
        }
    }

    private static void section(ByteArrayOutputStream os,int id,byte[] bytes){os.write(id);put(os,bytes.length);os.writeBytes(bytes);}
    private static void wasmName(ByteArrayOutputStream os,String name){var bytes=utf(name);put(os,bytes.length);os.writeBytes(bytes);}
    /** Authored module declares exactly one import but never calls it; no capability or host data is requested. */
    private static byte[] negotiationModule(String name,byte[] type){
        var out=new ByteArrayOutputStream();out.writeBytes(hex("0061736d01000000"));
        var types=new ByteArrayOutputStream();types.write(4);types.writeBytes(type);
        types.writeBytes(hex("6000017f60017e017f60047e7f7e7f017f"));section(out,1,types.toByteArray());
        var imports=new ByteArrayOutputStream();imports.write(1);wasmName(imports,"calcite_v1");wasmName(imports,name);imports.writeBytes(hex("0000"));section(out,2,imports.toByteArray());
        section(out,3,hex("03010203"));section(out,5,hex("01010101"));
        var exports=new ByteArrayOutputStream();exports.write(4);
        for(var e:new String[]{"calcite_v1_plugin_abi","calcite_v1_on_load","calcite_v1_on_call"}){
            wasmName(exports,e);exports.write(0);exports.write(e.endsWith("abi")?1:e.endsWith("load")?2:3);
        }
        wasmName(exports,"memory");exports.writeBytes(hex("0200"));section(out,7,exports.toByteArray());
        section(out,10,hex("030600418180040b040041000b040041130b"));return out.toByteArray();
    }
    private static void liveManifestNegotiation()throws Exception{
        var good=negotiationModule("player_selected_slot",hex("60037e7e7f017f"));
        var future=negotiationModule("inventory_set_virtual_interactive",hex("60047e7e7e7e017f"));
        expect(IllegalArgumentException.class,"inventory_set_virtual_interactive requires ABI 1.25; host is 1.1",
            ()->ChicoryEndpoint.general("future",future,0,1,null,null));
        var tmp=Files.createTempDirectory("calcite-abi-import-manifest");
        try(var host=new calcite.plugin.CalciteV1PluginRuntime(tmp,new calcite.plugin.CalciteV1DataService.Owners(){
            public java.util.UUID player(long handle){return null;}public String world(long handle){return null;}
        },h->null,null,new calcite.plugin.CalciteV1LoaderPreview.Target(1,779,1),
            new calcite.plugin.CalciteV1LoaderPreview.OperatorPolicy(java.util.Set.of(),java.util.Map.of(),calcite.plugin.CalciteV1LoaderPreview.Budgets.defaults()),
            1,4,java.time.Duration.ofSeconds(30),ignored->{})){
            for(int minor:new int[]{0,1,26}){
                String id="negotiation-"+minor;
                var descriptor=new calcite.plugin.CalciteV1LoaderPreview.Descriptor(id,1,minor,java.util.List.of(),java.util.List.of());
                var manifest=new calcite.plugin.CalciteV1ManifestOrder.Manifest(id,new calcite.plugin.CalciteV1ManifestDigest.Version(1,0,0,""),java.util.List.of());
                var candidate=new calcite.plugin.CalciteV1PluginRuntime.Candidate(descriptor,manifest,ChicoryEndpoint.module(id,good));
                try{
                    var loaded=host.load(candidate);
                    if(minor==0)throw new AssertionError("underdeclared module loaded");
                    check(loaded.enabled()&&loaded.granted()==0&&loaded.features()==1);
                    check(host.call(id,calcite.plugin.CalciteV1.Scope.GLOBAL,0,0,new byte[0])==19);
                }catch(java.io.IOException refusal){
                    if(minor!=0||!refusal.getMessage().contains("imports require ABI 1.1; manifest declares 1.0"))throw refusal;
                    check(host.plugins().isEmpty());
                }
            }
        }finally{try(var paths=Files.walk(tmp)){for(var p:paths.sorted(java.util.Comparator.reverseOrder()).toList())Files.delete(p);}}
        System.out.println("live Wasm negotiation: exact 1.1 import rejected from 1.0 manifest; 1.1/1.26 legacy subset loaded with zero grants; 1.25 guest menu import refused by unchanged 1.1 host");
    }

    public static void main(String[] args) throws Exception {
        byte[] module = hex(Files.readString(Path.of("fixtures/echo.hex")).replaceAll("\\s",""));
        var digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(module));
        check(digest.equals("9d5344fd6ac9436267ad209a3047139baec0372c72d14df665e7ef5b1b8fc5b4"));
        versionedGeneralImports(module);
        liveManifestNegotiation();
        if(args.length==1&&args[0].equals("--abi-negotiation-only"))return;
        ChicoryCallStartFixture.run(module);
        ChicorySharedRawDiagnosticFixture.run(module);
        ChicoryLazyErrorWordsFixture.run();
        byte[] input = utf("déterministe");
        try (var ep = new ChicoryEndpoint("plug", module)) {
            expect(IllegalStateException.class,"state", () -> ep.call(1, 0, input));
            var load = ep.load(new byte[0]);
            check(load.status() == 0 && Arrays.equals(hex("01000100"), load.output()));
            var res = ep.call(19, -1, input);
            check(res.status() == 0 && Arrays.equals(input,res.output()));
            check(res.logs().size() == 1 && res.logs().get(0).level() == 2 &&
                    res.logs().get(0).message().equals("déterministe"));
            byte[] full = new byte[65536]; Arrays.fill(full,(byte)'x');
            check(Arrays.equals(full, ep.call(0,0,full).output()));
            check(ep.call(0,0,new byte[0]).output().length == 0);
            expect(IllegalArgumentException.class,"input exceeds", () -> ep.call(0,0,new byte[65537]));
            var refused = new AtomicBoolean();
            var t = Thread.ofVirtual().start(() -> {
                try { ep.call(0,0,input); }
                catch (IllegalStateException expected) { refused.set(true); }
            });
            t.join(); check(refused.get());
            var out = ep.unload();
            check(out.status() == 0 && Arrays.equals(out.output(), utf("plug")));
            expect(IllegalStateException.class,"state", () -> ep.call(0,0,input));
        }
        rejects(new byte[8193], "module byte limit");
        rejects(replace(module,utf("calcite_v1"),utf("foreign_v1")),"foreign module");
        rejects(replace(module,utf("abi_version"),utf("bad_version")),"unsupported import");
        rejects(replace(module,hex("050401010101"),hex("050401010102")),"unexpected wire value");
        rejects(replace(module,hex("20004100200310070b"),hex("20004100200310090b")),"index out of range"); // internal call
        rejects(replace(module,hex("20004100200310070b"),hex("20004100200310070c")),"unsupported opcode");
        rejects(replace(module,hex("20004100200310070b"),hex("20000300200310070b")),"unsupported opcode"); // block/loop not admitted
        rejects(overBudget(module),"instruction budget");
        rejects(Arrays.copyOf(module,module.length+1),"trailing bytes");
        rejects(replace(module,hex("418180040b"),hex("418180080b")),"unsupported ABI major");
        try (var stale = new ChicoryEndpoint("s", replace(module,hex("20004100200310070b"),hex("42004100200310070b")))) {
            stale.load(input);
            var out = stale.call(0,0,input);
            check(out.status() == -8 && out.output().length == 0);
        }
        // Guest supplies a one-past-end buffer; core returns BAD_ARGUMENT without copying or wrapping.
        try (var oob = new ChicoryEndpoint("s", replace(module,hex("20004100200310070b"),hex("2000417f200310070b")))) {
            oob.load(input); var out = oob.call(0,0,input); check(out.status() == -1 && out.output().length == 0);
        }
        scratchLifecycle();
        ChicoryAbiNegotiationFixture.main(new String[0]);
        ChicoryErrorWordsFixture.main(new String[0]);
        ChicoryConfigurationChannelFixture.run();
        rejects(hex(Files.readString(Path.of("fixtures/hotbar-guest.hex")).replaceAll("\\s", "")), "unsupported import");
        calcite.plugin.ChicoryHotbarFixture.run();
        calcite.runtime.ChicoryChunkEventsFixture.main(new String[0]);
        calcite.plugin.ChicoryPlayerParticlesFixture.run();
        calcite.runtime.ChicoryPlayerFoodFixture.run();
        calcite.runtime.ChicoryPlayerExperienceFixture.run();
        calcite.plugin.ChicoryStockSoundFixture.run();
        calcite.runtime.ChicoryPlayerHealFixture.run();
        calcite.runtime.ChicoryResidentHealFixture.run();
        calcite.runtime.ChicoryPlayerHealEventFixture.run();
        calcite.runtime.ChicoryResidentDamageFixture.run();
        calcite.runtime.ChicoryResidentProjectileDamageFixture.run();
        calcite.runtime.ChicoryPlayerMobDamageFixture.run();
        calcite.runtime.ChicoryPlayerFireballDamageFixture.run();
        calcite.runtime.ChicoryPlayerVelocityFixture.run();
        calcite.plugin.ChicoryPlayerTitleFixture.run();
        calcite.plugin.ChicoryWorldSettingsFixture.run();
        calcite.runtime.ChicoryPlayerBookFixture.run();
        calcite.runtime.ChicoryPlayerInventoryFixture.run();
        calcite.runtime.ChicoryInventoryClickFixture.run();
        calcite.runtime.ChicoryPlayerNbtFixture.run();
        calcite.runtime.ChicoryRegionEntityNbtFixture.run();
        System.out.println("ChicoryEndpointTest: ok (echo and scratch target fixtures, 11 linked imports, bounded profile)");
        if (args.length != 0 && args[0].equals("--bench")) {
            int[] rounds = {10000, 100000, 100000, 100000, 100000, 100000};
            try (var ep = new ChicoryEndpoint("bench",module)) {
                ep.load(new byte[0]);
                for (int n : rounds) {
                    long sum=0, start=System.nanoTime();
                    for (int i=0; i<n; i++) {
                        var result = ep.call(0,i,input);
                        sum += result.output()[0] + result.output().length + result.logs().size() + result.status();
                    }
                    long elapsed=System.nanoTime()-start;
                    check(sum == (input[0] + input.length + 1L) * n);
                    System.out.printf(java.util.Locale.ROOT,"iterations=%d ns/call=%.1f checksum=%d%n",n,(double)elapsed/n,sum);
                }
            }
        }
    }
    private static void scratchLifecycle() throws Exception {
        byte[] module = hex(Files.readString(Path.of("fixtures/scratch-target.hex")).replaceAll("\\s", ""));
        check(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(module)).equals("8c6249aabf94289e6b7ff1c7123d0608aa0aac13de9578e3303735f13e414d51"));
        byte[] noInput = new byte[0];
        long targets = 0x0800_0001_0000_0000L;
        try (var ep = new ChicoryEndpoint("scratch", module)) {
            var load = ep.load(noInput);
            check(load.status() == 7 && Arrays.equals(load.output(), hex("01000100")));
            load.output()[1] = 42; // Java caller cannot overwrite the endpoint's stored target map
            for (int i = 0; i < 2; i++) {
                var result = ep.call(0, targets, noInput);
                check(result.status() == 0 && Arrays.equals(result.output(), hex("000100")));
            }
            check(ep.unload().status() == 0); // upstream maps STATUS_UNSUPPORTED to OK on unload
        }
        try (var ep = new ChicoryEndpoint("failed", replace(module, hex("41070b"), hex("41760b")))) {
            check(ep.load(noInput).status() == -10);
            expect(IllegalStateException.class, "state", () -> ep.call(0, targets, noInput));
        }
    }

}
