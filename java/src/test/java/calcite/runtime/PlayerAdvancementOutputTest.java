package calcite.runtime;

import calcite.data.JsonReader;
import calcite.data.JsonReader.NumberToken;
import calcite.wire.MinecraftProtocol;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.Map;
import java.util.UUID;

import static calcite.runtime.PlayerProgressFiles.Kind.ADVANCEMENTS;

public final class PlayerAdvancementOutputTest {
    private static final UUID OWNER = UUID.fromString("069a79f4-44e9-4726-a5be-fca90e38aaf5");

    public static void main(String[] args) throws Exception {
        var world=Files.createTempDirectory("calcite-advancement-output");
        try {
            var files=new PlayerProgressFiles(world);
            var folder=world.resolve("players/advancements");
            var path=folder.resolve(OWNER + ".json");
            var source=members("""
                    {"minecraft:story/<start>":{"criteria":{"first":"A<&>'"},"done":true,"unused":null},
                     "DataVersion":"old","mixed":[-0,1.50,null,{"absent":null}]}
                    """);
            var expected="""
                    {
                      "minecraft:story/\\u003cstart\\u003e": {
                        "criteria": {
                          "first": "A\\u003c\\u0026\\u003e\\u0027"
                        },
                        "done": true
                      },
                      "DataVersion": 5141,
                      "mixed": [
                        -0,
                        1.50,
                        null,
                        {}
                      ]
                    }""";

            require(files.load(ADVANCEMENTS,OWNER).isEmpty() && Files.notExists(folder), "missing snapshot");
            require(new String(calcite.data.ProgressJson.advancements(source,MinecraftProtocol.DATA_VERSION,8*1024*1024),
                    java.nio.charset.StandardCharsets.UTF_8).equals(expected), "formatter preserves exact escaping and numbers");
            refuses(() -> files.saveAdvancements(OWNER,source));
            require(Files.notExists(folder),"invalid location, timestamp and value do not create storage");
            var valid=members("""
                    {"minecraft:story/start":{"criteria":{"first<&>":"2026-12-23 12:00:00 +0000"},"done":true,"unused":null}}
                    """);
            var validExpected=new String(calcite.data.ProgressJson.advancements(valid,MinecraftProtocol.DATA_VERSION,8*1024*1024),
                    java.nio.charset.StandardCharsets.UTF_8);
            files.saveAdvancements(OWNER,valid);
            require(Files.readString(path).equals(validExpected), "typed snapshot retains exact formatter bytes");
            var loaded=files.load(ADVANCEMENTS,OWNER).orElseThrow();
            require(loaded.version()==MinecraftProtocol.DATA_VERSION
                    && loaded.data().equals(JsonReader.parseDocument(validExpected)), "strict reopen preserves typed tree");
            require("old".equals(source.get("DataVersion")), "source snapshot remains intact");

            files.saveAdvancements(OWNER,members("{\"minecraft:story/root\":{\"done\":false}}"));
            require(Files.readString(path).equals("""
                    {
                      "minecraft:story/root": {
                        "done": false
                      },
                      "DataVersion": 5141
                    }"""), "new version appended");

            byte[] original=Files.readAllBytes(path);
            refuses(() -> files.saveAdvancements(OWNER,Map.of("number",new NumberToken("1,\"added\":true"))));
            require(java.util.Arrays.equals(Files.readAllBytes(path),original), "invalid snapshot cannot alter original");
            Files.writeString(path,"{bad JSON");
            refuses(() -> files.saveAdvancements(OWNER,valid));
            require(Files.readString(path).equals("{bad JSON"), "broken existing record must not disappear");
            Files.writeString(path,"null");
            refuses(() -> files.saveAdvancements(OWNER,valid));
            require(Files.readString(path).equals("null"), "present non-object is not treated as absent");

            Files.delete(path);
            var target=world.resolve("other-player.json");
            Files.writeString(target,"{\"other\":true}");
            Files.createSymbolicLink(path,target);
            refuses(() -> files.saveAdvancements(OWNER,valid));
            require(Files.isSymbolicLink(path) && Files.readString(target).equals("{\"other\":true}"),
                    "refuses replacement through a link");
            try(var children=Files.list(folder)) {
                require(children.noneMatch(p->p.getFileName().toString().endsWith(".pending")), "no abandoned staging file");
            }
        } finally {
            try(var tree=Files.walk(world)) {
                for(Path p:tree.sorted(Comparator.reverseOrder()).toList())Files.delete(p);
            }
        }
        System.out.println("Advancement files: ordered stock JSON, disk reopen, and fail-closed replacement");
    }

    @SuppressWarnings("unchecked")
    private static Map<String,Object> members(String json) {
        return (Map<String,Object>)JsonReader.parseDocument(json);
    }

    private interface Write { void run() throws IOException; }
    private static void refuses(Write attempted) throws IOException {
        try { attempted.run(); throw new AssertionError("unsafe advancement write accepted"); }
        catch(IOException expected) { }
    }

    private static void require(boolean condition,String message) {
        if(!condition)throw new AssertionError(message);
    }
}
