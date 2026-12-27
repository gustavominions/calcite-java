package calcite.plugin.wasm;

import calcite.plugin.*;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.*;

/** CAL-2904 actual trusted Chicory host import words and callback stop reason. */
public final class ChicoryErrorWordsFixture {
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static void eq(Object got,Object expected){check(Objects.equals(got,expected),got+" != "+expected);}
    public static void main(String[] args)throws Exception{
        byte[] bytes=HexFormat.of().parseHex(Files.readString(Path.of("fixtures/error-words.hex")).replaceAll("\\s",""));
        String hash=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        eq(hash,"6a6627e9736463cb73c7cff9d0d879a988f56fcacd2ffa0c9a163e5fb1b2cdca");
        var root=Files.createTempDirectory("chicory-error-words");
        var captured=new ByteArrayOutputStream();PrintStream original=System.err;
        try(var console=new PrintStream(captured,true,StandardCharsets.UTF_8);
            var data=new CalciteV1DataService(root,new CalciteV1DataService.Owners(){
                public UUID player(long handle){return null;}
                public String world(long handle){return null;}
            });
            var host=new CalciteV1CohortHost(new CalciteV1EndpointSession.Services(
                    new CalciteV1PermissionService(h->null,null),data,new CalciteV1GlobalTaskService(1)))){
            System.setErr(console);
            // Actual metered optional interpreter, authorized local fixture only.
            eq(host.loadTrusted("words",1,1,ChicoryEndpoint.module("words",bytes),0).status(),0);
            eq(host.start(0),List.of());
            var first=host.tick(1,1);eq(first.size(),1);var returned=first.getFirst();
            eq(returned.status(),0);eq(returned.fault(),Optional.empty());
            eq(new String(returned.output(),StandardCharsets.UTF_8),"log: bad_argument");
            var second=host.tick(2,2);eq(second.size(),1);var rejected=second.getFirst();
            eq(rejected.status(),-1);eq(rejected.output().length,0);eq(rejected.fault(),Optional.empty());
            var log=captured.toString(StandardCharsets.UTF_8);
            check(log.lines().filter("plugin words callback returned -1: log: bad_argument"::equals).count()==1,"missing exact callback words: "+log);
            var third=host.tick(3,3);eq(third.size(),1);var trapped=third.getFirst();
            eq(trapped.status(),-19);eq(trapped.output().length,0);
            String reason=trapped.fault().orElseThrow();
            check(reason.toLowerCase(Locale.ROOT).contains("unreachable"),"interpreter reason lost: "+reason);
            check(captured.toString(StandardCharsets.UTF_8).lines().anyMatch("plugin words [2] trap-ready"::equals),
                    "guest stopped before the deliberate trap");
            check(host.tick(4,4).isEmpty(),"stopped guest invoked again");
            System.out.println("Chicory error words: linked real last_error, invocation reset, success/stale retention, negative callback and actual engine trap/retirement ("+reason+")");
        }finally{System.setErr(original);try(var files=Files.walk(root)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}
