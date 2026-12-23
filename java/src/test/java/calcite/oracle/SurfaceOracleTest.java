package calcite.oracle;

import calcite.data.JsonReader;
import calcite.world.SurfaceAssets;
import calcite.world.SurfaceOracle;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class SurfaceOracleTest {
    public static void main(String[] args) throws Exception {
        var send=new ByteArrayOutputStream();
        try(var out=new DataOutputStream(send)) {
            Main.emit(out,Map.of("type","hello","protocol",1),List.of());
            Main.emit(out,Map.of("type","run","probe","surface","id",1,"input",Map.of()),List.of());
            Main.emit(out,Map.of("type","bye"),List.of());
        }
        var receive=new ByteArrayOutputStream();
        Main.run(new DataInputStream(new ByteArrayInputStream(send.toByteArray())),new DataOutputStream(receive),false);
        var port=new DataInputStream(new ByteArrayInputStream(receive.toByteArray()));
        var hello=(Map<?,?>)Main.read(port).header().get("probes");
        if(hello.containsKey("surface")||!"unimplemented".equals(Main.read(port).header().get("status")))
            throw new AssertionError("surface must not advertise without an explicit verified asset");

        Path invalid=Files.createTempFile("calcite-surface-bad-",".gz");
        try {
            Files.write(invalid,new byte[] {31,-117,8,0});
            try {
                SurfaceAssets.open(invalid);
                throw new AssertionError("unverified archive was accepted");
            } catch(IOException expected) {
                if(!expected.getMessage().contains("file SHA-256 mismatch")) throw expected;
            }
        } finally {
            Files.deleteIfExists(invalid);
        }

        String path=System.getenv("CALCITE_TEST_SURFACE_ASSETS");
        if(path==null||path.isBlank()) {
            System.out.println("Surface material integration skipped: set CALCITE_TEST_SURFACE_ASSETS to a verified local export");
            System.out.println("ok");
            return;
        }
        var assets=SurfaceAssets.open(Path.of(path));
        try(var file=Objects.requireNonNull(SurfaceOracleTest.class.getResourceAsStream("surface-synthetic-fixtures.json"))) {
            var cases=(List<?>)JsonReader.parseFrame(new String(file.readAllBytes(),StandardCharsets.UTF_8));
            for(var entry:cases) {
                var row=(Map<?,?>)entry;
                var result=SurfaceOracle.run((Map<?,?>)row.get("source"),List.of(),assets);
                var digest=MessageDigest.getInstance("SHA-256");
                String json=Json.stringify(new java.util.TreeMap<>(result.output()));
                digest.update(json.getBytes(StandardCharsets.UTF_8));
                for(byte[] data:result.blobs()) {
                    digest.update(ByteBuffer.allocate(Long.BYTES).putLong(data.length).array());
                    digest.update(data);
                }
                String observed=HexFormat.of().formatHex(digest.digest());
                if(!row.get("sha256").equals(observed)) throw new AssertionError(row.get("id")+" material reference: "+observed);
            }
        }
    }
}
