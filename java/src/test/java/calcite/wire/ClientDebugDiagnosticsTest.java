package calcite.wire;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.Optional;

/** Source-derived CAL-3047/CAL-1424 exact diagnostic and hash-map state controls. */
public final class ClientDebugDiagnosticsTest {
    private static byte[] mod(String... triples){
        var w=new PacketWriter().varInt(triples.length/3);
        for(int i=0;i<triples.length;i+=3)w.string("test:"+triples[i],256).varInt(1)
                .string("key:"+triples[i+1],64).string(triples[i+2],128);
        return w.toByteArray();
    }
    @FunctionalInterface interface Run{void run()throws Exception;}
    private static ProtocolException failed(Run run,String expected)throws Exception{
        try{run.run();throw new AssertionError("state accepted");}
        catch(ProtocolException invalid){
            if(!ClientDebugDiagnostics.stateFailure(invalid)||!invalid.getMessage().equals(expected))
                throw new AssertionError(invalid);
            return invalid;
        }
    }
    public static void main(String[] args)throws Exception{
        var brand=new ClientBrand(Optional.empty(),false);brand.accept(ClientBrandContractTest.payload("old\rbrand"));
        var invalid=failed(()->brand.accept(ClientBrandContractTest.payload("new\nbrand\u001b")),
                "Brand already set to old\\u{D}brand");
        var mods=new ClientDebugInfo();
        mods.append(mod("a","v","old\rvalue","b","v","other"));
        // Source Identifier JavaHashMap orders test:b before test:a at
        // initial capacity16 (spread buckets 2 and13), regardless of input.
        failed(()->mods.append(mod("a","v","new","b","v","two")),"Duplicate mod property: test:b/key:v, old: other, new: two");
        mods.reset();mods.append(mod("a","v","old\rvalue"));
        var modfail=failed(()->mods.append(mod("a","v","new\nvalue\u001b")),
                "Duplicate mod property: test:a/key:v, old: old\\u{D}value, new: new\\u{A}value\\u{1B}");
        // Duplicate identifiers within the same packet collapse to the final
        // actual map value before charging the cumulative quota.
        mods.reset();mods.append(mod("a","v","one","a","v","two"));
        failed(()->mods.append(mod("a","v","three")),"Duplicate mod property: test:a/key:v, old: two, new: three");
        var good=new ConfigurationPackets.CustomPayload("minecraft:mod_list",mod("a","v","one"));
        var malformed=new ConfigurationPackets.CustomPayload("minecraft:mod_list",new byte[]{1});
        if(!ClientDebugDiagnostics.callbackReady(good)||ClientDebugDiagnostics.callbackReady(malformed))
            throw new AssertionError("callback preflight");
        var previous=System.err;var log=new ByteArrayOutputStream();
        try(var capture=new PrintStream(log,true,StandardCharsets.UTF_8)){
            System.setErr(capture);
            ClientDebugDiagnostics.report(new ConfigurationPackets.CustomPayload("minecraft:brand",
                    ClientBrandContractTest.payload("new\nbrand\u001b")),invalid);
            ClientDebugDiagnostics.report(good,modfail);
            ClientDebugDiagnostics.report(malformed,new ProtocolException("malformed\nraw"));
        }finally{System.setErr(previous);}
        String want="Failed to handle packet ServerboundCustomPayloadPacket[payload=BrandPayload[brand=new\\u{A}brand\\u{1B}]], suppressing error\n"+
                "java.lang.IllegalStateException: Brand already set to old\\u{D}brand\n"+
                "Failed to handle packet serverbound/minecraft:custom_payload, suppressing error\n"+
                "java.lang.IllegalStateException: Duplicate mod property: test:a/key:v, old: old\\u{D}value, new: new\\u{A}value\\u{1B}\n";
        String got=log.toString(StandardCharsets.UTF_8).replace("\r\n","\n");
        if(!got.equals(want))throw new AssertionError(got);
        String controls=ClientDebugDiagnostics.escape("a\\\u00a7\u200b\u202e\u2028\uFE0F\uD83D\uDE03");
        if(!controls.equals("a\\\\\\u{A7}\\u{200B}\\u{202E}\\u{2028}\\u{FE0F}\uD83D\uDE03"))
            throw new AssertionError(controls);
        System.out.println("native CAL-3047/1424 exact escaped brand/mod diagnostics, map order and collapse, shape-only callback preflight");
    }
}
