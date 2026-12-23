package calcite.oracle;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/** Probes the actual Java entry point and its fail-closed optional asset dependencies. */
public final class StructuresOptInTest {
    public static void main(String[] args) throws Exception {
        hello(false,List.of());
        var malformed=Files.createTempFile("invalid-structure-test-",".gz");
        try {
            Files.write(malformed,new byte[]{31,-117,8,0});
            denied("requires both --surface-assets and --vanilla-bundle",List.of("--structure-assets",malformed.toString()));
            denied("requires both --surface-assets and --vanilla-bundle",List.of("--structure-assets",malformed.toString(),
                    "--surface-assets",malformed.toString()));
            denied("requires both --surface-assets and --vanilla-bundle",List.of("--structure-assets",malformed.toString(),
                    "--vanilla-bundle",malformed.toString()));
            String bundle=System.getenv("CALCITE_TEST_JIGSAW_BUNDLE");
            if(bundle==null||bundle.isBlank()) {
                System.out.println("stock structure integration skipped: local vanilla bundle required");
                System.out.println("ok");
                return;
            }
            String surface=System.getenv("CALCITE_TEST_SURFACE_ASSETS");
            String structure=System.getenv("CALCITE_TEST_STRUCTURE_ASSETS");
            var alone=List.of("--vanilla-bundle",bundle,"--surface-assets",surface);
            hello(false,alone);
            hello(true,List.of("--vanilla-bundle",bundle,"--surface-assets",surface,"--structure-assets",structure));
            denied("SHA-256",List.of("--vanilla-bundle",bundle,"--surface-assets",surface,"--structure-assets",malformed.toString()));
            denied("SHA-256",List.of("--vanilla-bundle",malformed.toString(),"--surface-assets",surface,"--structure-assets",structure));
            denied("SHA-256",List.of("--vanilla-bundle",bundle,"--surface-assets",malformed.toString(),"--structure-assets",structure));
            System.out.println("Structures hello: opt-in only, explicit paired dependencies, exact version, all three tampering refusals");
        } finally { Files.deleteIfExists(malformed); }
    }
    private static void hello(boolean advertised,List<String> args) throws Exception {
        var child=process(args);
        try(var out=new DataOutputStream(new BufferedOutputStream(child.getOutputStream()));
            var in=new DataInputStream(new BufferedInputStream(child.getInputStream()))) {
            Main.emit(out,Map.of("type","hello","protocol",1),List.of());
            var response=Main.read(in);
            assert response!=null && response.blobs().isEmpty();
            var found=(Map<?,?>)response.header().get("probes");
            assert found.containsKey("structures")==advertised : response.header();
            if(advertised) assert Long.valueOf(2).equals(found.get("structures"));
            else {
                Main.emit(out,Map.of("type","run","id",21,"case","asset-refusal","probe","structures","input",Map.of()),List.of());
                var absent=Main.read(in);
                assert absent!=null && absent.blobs().isEmpty() && "unimplemented".equals(absent.header().get("status"));
            }
            Main.emit(out,Map.of("type","bye"),List.of());
            var bye=Main.read(in);
            assert bye!=null && "bye".equals(bye.header().get("type"));
            assert child.waitFor(45,TimeUnit.SECONDS) && child.exitValue()==0;
        } finally { if(child.isAlive()) child.destroyForcibly(); }
    }
    private static void denied(String explanation,List<String> args) throws Exception {
        var child=process(args);
        try {
            child.getOutputStream().close();
            assert child.waitFor(45,TimeUnit.SECONDS) && child.exitValue()!=0;
            assert child.getInputStream().readAllBytes().length==0;
            var error=new String(child.getErrorStream().readAllBytes(),StandardCharsets.UTF_8);
            assert error.contains(explanation) : error;
        } finally { if(child.isAlive()) child.destroyForcibly(); }
    }
    private static Process process(List<String> args) throws Exception {
        var command=new ArrayList<>(List.of(Path.of(System.getProperty("java.home"),"bin","java").toString(),
                "-Xms32m","-Xmx384m","-cp",System.getProperty("java.class.path"),"calcite.oracle.Main"));
        command.addAll(args);
        return new ProcessBuilder(command).start();
    }
}
