package calcite.rig.vanilla;

import com.google.gson.JsonObject;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.FileDescriptor;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.List;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;

/** Tiny offline launcher for the pinned upstream Vanilla RegistriesProbe, not a server. */
public final class RegistryOracleMain {
    private RegistryOracleMain() {}

    public static void main(String[] args) throws Exception {
        var out = new DataOutputStream(new BufferedOutputStream(new FileOutputStream(FileDescriptor.out)));
        System.setOut(System.err);
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var in = new DataInputStream(new BufferedInputStream(new FileInputStream(FileDescriptor.in)));
        var registry = new RegistriesProbe();
        for (Frame request; (request = Frame.read(in)) != null;) {
            JsonObject header = request.header();
            var reply = new JsonObject();
            switch (header.get("type").getAsString()) {
                case "hello" -> {
                    reply.addProperty("type","hello");
                    reply.addProperty("protocol",1);
                    reply.addProperty("adapter","vanilla");
                    reply.addProperty("game_version",SharedConstants.getCurrentVersion().name());
                    var probes = new JsonObject();
                    probes.addProperty(registry.name(),registry.version());
                    reply.add("probes",probes);
                    new Frame(reply,List.of()).write(out);
                }
                case "run" -> {
                    if (!registry.name().equals(header.get("probe").getAsString()))
                        throw new IllegalArgumentException("not a detached registry check");
                    var result = registry.run(header.getAsJsonObject("input"),request.blobs());
                    reply.addProperty("type","result");
                    reply.add("id",header.get("id"));
                    reply.addProperty("status",result.status());
                    reply.add("output",result.output());
                    new Frame(reply,result.blobs()).write(out);
                }
                case "bye" -> {
                    reply.addProperty("type","bye");
                    new Frame(reply,List.of()).write(out);
                    return;
                }
                default -> throw new IllegalArgumentException("unknown framed request");
            }
        }
    }
}
