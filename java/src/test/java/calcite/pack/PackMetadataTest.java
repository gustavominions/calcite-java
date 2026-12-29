package calcite.pack;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;

public final class PackMetadataTest {
    private static final HexFormat HEX = HexFormat.of();

    public static void main(String[] args) throws Exception {
        int rows = 0;
        try (var in = PackMetadataTest.class.getResourceAsStream("/calcite/pack/pack-metadata-native.tsv")) {
            if (in == null) throw new AssertionError("pack metadata vectors missing");
            var lines = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            var failures = new ArrayList<String>();
            for (String line; (line = lines.readLine()) != null;) {
                try { check(line.split("\t", -1)); }
                catch (AssertionError error) { failures.add(error.getMessage()); }
                rows++;
            }
            if (!failures.isEmpty()) throw new AssertionError(String.join("\n", failures));
        }
        if (rows != 40) throw new AssertionError("expected 40 native metadata rows, got " + rows);
        try(var in=PackMetadataTest.class.getResourceAsStream("/calcite/pack/pack-passive-descriptions-native.tsv")){
            if(in==null)throw new AssertionError("native passive metadata vectors missing");
            var lines=new BufferedReader(new InputStreamReader(in,StandardCharsets.UTF_8));int extra=0;
            for(String line;(line=lines.readLine())!=null;){check(line.split("\\t",-1));extra++;}
            if(extra!=14)throw new AssertionError("expected 14 passive native rows, got "+extra);
        }
        outside("""
                {"pack":{"description":{"selector":"@a"},"min_format":129,"max_format":129}}
                """);
        outside("""
                {"pack":{"description":{"text":"label","click_event":{"action":"run_command","command":"say label"}},"min_format":129,"max_format":129}}
                """);
        outside("""
                {"pack":{"description":{"object":"player","player":"Sample"},"min_format":129,"max_format":129}}
                """);
        outside("""
                {"pack":{"description":{"translate":"fixture","with":[0.25]},"min_format":129,"max_format":129}}
                """);
        outside("""
                {"pack":{"description":{"text":"label","shadow_color":[0,0,0]},"min_format":129,"max_format":129}}
                """);
        outside("""
                {"pack":{"description":{"type":"text","keybind":"key.jump"},"min_format":129,"max_format":129}}
                """);
        physicalPacks();
        System.out.println("pack metadata: 40 previous + 14 native passive description rows; actual folder/ZIP selection, overlay data and cold reselect exact; dynamic fields refused");
    }

    private static void physicalPacks() throws Exception {
        var world=java.nio.file.Files.createTempDirectory("pack-passive-world-");
        try{
            var packs=java.nio.file.Files.createDirectory(world.resolve("datapacks"));
            var folder=java.nio.file.Files.createDirectory(packs.resolve("folder"));
            String folderMeta="""
                    {"pack":{"description":{"sprite":"fixture:icon","fallback":{"keybind":"key.jump"}},"min_format":129,"max_format":129}}
                    """;
            String zipMeta="""
                    {"pack":{"description":{"translate":"fixture","with":[1,true,{"keybind":"key.jump"}],"shadow_color":[0,0.5,1,1]},"min_format":129,"max_format":129},"overlays":{"entries":[{"directory":"chosen","min_format":129,"max_format":129}]}}
                    """;
            java.nio.file.Files.writeString(folder.resolve("pack.mcmeta"),folderMeta);
            var data=java.nio.file.Files.createDirectories(folder.resolve("data/fixture/recipe"));
            java.nio.file.Files.writeString(data.resolve("sample.json"),"folder");
            var zip=packs.resolve("zip.zip");
            try(var out=new java.util.zip.ZipOutputStream(java.nio.file.Files.newOutputStream(zip))){
                zip(out,"pack.mcmeta",zipMeta);zip(out,"data/fixture/recipe/sample.json","zip-base");
                zip(out,"chosen/data/fixture/recipe/sample.json","zip-overlay");
            }
            byte[] before=java.nio.file.Files.readAllBytes(zip);
            var first=ServerDataPacks.open(world,java.util.Optional.empty(),1);
            require("actual selected",List.of("vanilla","file/folder","file/zip.zip"),first.enabled());
            require("actual overlay","zip-overlay",new String(first.resource("fixture","recipe/sample.json").orElseThrow(),StandardCharsets.UTF_8));
            var saved=new calcite.world.LevelData.DataPacks(List.of("vanilla","file/folder"),List.of("file/zip.zip"));
            var second=ServerDataPacks.open(world,java.util.Optional.of(saved),1);
            require("cold selection",List.of("vanilla","file/folder"),second.enabled());
            require("cold folder","folder",new String(second.resource("fixture","recipe/sample.json").orElseThrow(),StandardCharsets.UTF_8));
            if(!java.util.Arrays.equals(before,java.nio.file.Files.readAllBytes(zip)))throw new AssertionError("metadata selection wrote ZIP");
            require("unchanged folder metadata",folderMeta,java.nio.file.Files.readString(folder.resolve("pack.mcmeta")));
        }finally{try(var paths=java.nio.file.Files.walk(world)){for(var p:paths.sorted(java.util.Comparator.reverseOrder()).toList())java.nio.file.Files.delete(p);}}
    }
    private static void zip(java.util.zip.ZipOutputStream out,String path,String text)throws java.io.IOException{
        out.putNextEntry(new java.util.zip.ZipEntry(path));out.write(text.getBytes(StandardCharsets.UTF_8));out.closeEntry();
    }

    private static void check(String[] row) {
        if (row.length != 7) throw new AssertionError(List.of(row));
        var got = PackMetadata.decode("file/p", row[1].equals("-") ? null : unhex(row[1]));
        var actual = got.metadata().map(meta -> List.of(meta.compatibility().name(), String.valueOf(meta.features()),
                String.join(",", meta.overlays()), meta.descriptionJson())).orElseGet(() -> List.of("-", "-", "-", "-"));
        var expected = row[2].equals("-") ? List.of("-", "-", "-", "-")
                : List.of(row[2], row[3], unhex(row[4]), unhex(row[5]));
        require(row[0], expected, actual);

        String log = String.join("\u001f", got.logs().stream().map(l -> l.level() + ": " + l.message()).toList());
        require(row[0] + " diagnostic", unhex(row[6]), log);
    }

    private static void outside(String json) {
        try { PackMetadata.decode("file/p", json); }
        catch (UnsupportedOperationException expected) { return; }
        throw new AssertionError("unsupported description was accepted");
    }

    private static String unhex(String text) {
        return text.equals("-") ? "" : new String(HEX.parseHex(text), StandardCharsets.UTF_8);
    }

    private static void require(String label, Object expected, Object actual) {
        if (!expected.equals(actual)) throw new AssertionError(label + ": expected " + expected + ", got " + actual);
    }
}
