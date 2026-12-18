package calcite.world;

import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlayLevelInfoPackets;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Map;

public final class SavedBorderMigrationTest {
    public static void main(String[] args) throws Exception {
        Path root=Files.createTempDirectory("calcite-saved-border-version");
        try {
            SavedWorldStartTest.setUp(root);
            Path file=Files.createDirectories(root.resolve("dimensions/fixture/deep/data/minecraft")).resolve("world_border.dat");
            var data=new CompoundTag(Map.of("center_x",new DoubleTag(40),"center_z",new DoubleTag(-12),
                    "size",new DoubleTag(3000),"warning_blocks",new IntTag(8),"warning_time",new IntTag(7),
                    "damage_per_block",new DoubleTag(.2),"safe_zone",new DoubleTag(5),
                    "lerp_time",new LongTag(0),"lerp_target",new DoubleTag(3000)));
            for(int version:new int[]{4656,4657,MinecraftProtocol.DATA_VERSION}) {
                byte[] bytes=saved(data,version);
                Files.write(file,bytes);
                try(var start=SavedWorldStart.open(root)) {
                    var expected=new PlayLevelInfoPackets.Border(40,-12,3000,3000,0,29_999_984,8,version==4656?140:7);
                    assert start.border("fixture:deep").equals(expected);
                    assert start.border().warningTime()==300;
                }
                assert Arrays.equals(bytes,Files.readAllBytes(file));
            }
            Files.write(file,saved(data,MinecraftProtocol.DATA_VERSION+1));
            try(var ignored=SavedWorldStart.open(root)) {
                throw new AssertionError("accepted a future border schema");
            } catch(IOException refused) {
                assert refused.getMessage().equals("saved data needs explicit migration: world_border.dat");
            }
        } finally {
            try(var all=Files.walk(root)) {
                for(var file:all.sorted(Comparator.reverseOrder()).toList()) Files.delete(file);
            }
        }
    }

    private static byte[] saved(CompoundTag data,int version) throws IOException {
        return NbtCodec.writeNamed(new Named("",new CompoundTag(Map.of("data",data,"DataVersion",new IntTag(version)))));
    }
}
