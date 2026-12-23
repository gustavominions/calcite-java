package calcite.oracle;

import calcite.data.JsonReader;
import calcite.world.CarverAssets;
import calcite.world.CarversOracle;
import calcite.world.SurfaceAssets;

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

public final class CarversOracleTest {
    public static void main(String[] args) throws Exception {
        var send=new ByteArrayOutputStream();
        try(var out=new DataOutputStream(send)) {
            Main.emit(out,Map.of("type","hello","protocol",1),List.of());
            Main.emit(out,Map.of("type","run","probe","carvers","id",1,"input",Map.of()),List.of());
            Main.emit(out,Map.of("type","bye"),List.of());
        }
        var receive=new ByteArrayOutputStream();
        Main.run(new DataInputStream(new ByteArrayInputStream(send.toByteArray())),new DataOutputStream(receive),false);
        var port=new DataInputStream(new ByteArrayInputStream(receive.toByteArray()));
        var hello=(Map<?,?>)Main.read(port).header().get("probes");
        if(hello.containsKey("carvers")||!"unimplemented".equals(Main.read(port).header().get("status")))
            throw new AssertionError("carvers must not advertise without both verified local assets");
        Path invalid=Files.createTempFile("calcite-carver-unverified-",".gz");
        try {
            Files.write(invalid,new byte[]{31,-117,8,0});
            try {
                CarverAssets.open(invalid);
                throw new AssertionError("unverified carver gzip was accepted");
            } catch(IOException expected) {
                if(!expected.getMessage().contains("file SHA-256 mismatch")) throw expected;
            }
        } finally {
            Files.deleteIfExists(invalid);
        }

        String surface=System.getenv("CALCITE_TEST_SURFACE_ASSETS"),carver=System.getenv("CALCITE_TEST_CARVER_ASSETS");
        if(surface==null||surface.isBlank()||carver==null||carver.isBlank()) {
            System.out.println("Carver terrain integration skipped: set CALCITE_TEST_SURFACE_ASSETS and CALCITE_TEST_CARVER_ASSETS");
            System.out.println("ok");
            return;
        }
        var surfaces=SurfaceAssets.open(Path.of(surface));
        var config=CarverAssets.open(Path.of(carver));
        try(var file=Objects.requireNonNull(CarversOracleTest.class.getResourceAsStream("carver-synthetic-fixtures.json"))) {
            var cases=(List<?>)JsonReader.parseFrame(new String(file.readAllBytes(),StandardCharsets.UTF_8));
            for(var entry:cases) {
                var row=(Map<?,?>)entry;
                var result=CarversOracle.run((Map<?,?>)row.get("source"),List.of(),surfaces,config);
                var digest=MessageDigest.getInstance("SHA-256");
                digest.update(Json.stringify(new java.util.TreeMap<>(result.output())).getBytes(StandardCharsets.UTF_8));
                for(byte[] data:result.blobs()) {
                    digest.update(ByteBuffer.allocate(Long.BYTES).putLong(data.length).array());
                    digest.update(data);
                }
                String observed=HexFormat.of().formatHex(digest.digest());
                if(!row.get("sha256").equals(observed)) throw new AssertionError(row.get("id")+" carver reference: "+observed);
            }
        }
    }
}
