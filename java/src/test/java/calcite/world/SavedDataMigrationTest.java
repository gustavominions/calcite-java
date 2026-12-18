package calcite.world;

import calcite.data.JsonReader;
import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.IntTag;
import calcite.wire.NbtCodec.LongTag;
import calcite.wire.NbtCodec.StringTag;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

public final class SavedDataMigrationTest {
    public static void main(String[] args) throws Exception {
        var typed=new CompoundTag(Map.of("DataVersion",new LongTag(4656),"data",
                new CompoundTag(Map.of("warning_time",new StringTag("wrong type")))));
        var original=SavedDataMigration.upgrade("world_border",typed,4656,4656);
        assert original.data()==typed;
        var converted=SavedDataMigration.upgrade("world_border",typed,4656,4657).data();
        assert converted.children().get("DataVersion").equals(new LongTag(4656));
        assert ((CompoundTag)converted.children().get("data")).children().get("warning_time").equals(new IntTag(300));
        assert ((CompoundTag)typed.children().get("data")).children().get("warning_time").equals(new StringTag("wrong type"));

        var beforeIndex=(CompoundTag)SnbtInspection.parse("{DataVersion:1924,map:3}",true);
        assert SavedDataMigration.upgrade("map_index",beforeIndex,1924,5141).data().children().get("data").equals(beforeIndex);
        assert SavedDataMigration.upgrade("map_index",beforeIndex,1925,5141).data()==beforeIndex;

        Path repo=Files.isRegularFile(Path.of("cases/datafix/saved.json"))?Path.of("."):Path.of("..");
        var cases=(Map<?,?>)JsonReader.parseFrame(Files.readString(repo.resolve("cases/datafix/saved.json")));
        var fixture=(Map<?,?>)JsonReader.parseFrame(Files.readString(repo.resolve("expected/26.4.1/datafix.json")));
        var goldens=(Map<?,?>)fixture.get("hashes");
        int checked=0;
        for(var entry:(List<?>)cases.get("cases")) {
            var row=(Map<?,?>)entry;
            var input=(Map<?,?>)row.get("input");
            String kind=((String)input.get("type")).substring("saved_data_".length());
            if(!SavedDataMigration.supports(kind)) continue;
            var tag=(CompoundTag)SnbtInspection.parse((String)input.get("snbt"),true);
            int from=input.containsKey("version")?(int)Long.parseLong((String)input.get("version")):SavedDataMigration.version(tag);
            var actual=SavedDataMigration.upgrade(kind,tag,from,MinecraftProtocol.DATA_VERSION);
            var snbt=NbtInspection.print(actual.data());
            var canonical="{\"snbt\":\""+snbt.replace("\\","\\\\").replace("\"","\\\"")+"\"}";
            String digest=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(canonical.getBytes(StandardCharsets.UTF_8)));
            assert digest.equals(goldens.get(row.get("id"))):row.get("id")+": "+digest+" "+snbt;
            if(row.get("id").equals("raids-heroes-2513"))
                assert actual.warnings().equals(List.of("HeroesOfTheVillage contained invalid UUIDs.",
                        "HeroesOfTheVillage contained invalid UUIDs."));
            else assert actual.warnings().isEmpty();
            checked++;
        }
        assert checked==38:checked;
    }
}
