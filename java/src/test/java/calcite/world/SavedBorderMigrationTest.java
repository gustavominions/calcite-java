package calcite.world;

import calcite.wire.ConfigurationPackets;
import calcite.wire.LoginConfigurationSession;
import calcite.wire.LoginPackets;
import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlayLevelInfoPackets;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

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
                    var save=start.prepareStockClockSave();
                    save.flush(12345L+version,save.start().clocks(),221);
                }
                assert Arrays.equals(bytes,Files.readAllBytes(file));
                try(var restarted=SavedWorldStart.open(root)) {
                    assert restarted.metadata().time()==12345L+version;
                    assert restarted.border("fixture:deep").warningTime()==(version==4656?140:7);
                }
            }
            refusesHistoricalClockOverride(root,file,data);
            checkStationaryTransition(root,file,data);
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

    private static void refusesHistoricalClockOverride(Path root,Path file,CompoundTag data) throws IOException {
        var fields=new LinkedHashMap<>(data.children());
        var bank=new CompoundTag(Map.of("minecraft:overworld",new CompoundTag(Map.of("total_ticks",new LongTag(2)))));
        fields.put("calcite:world_settings",new CompoundTag(Map.of("clocks",bank)));
        byte[] historical=saved(new CompoundTag(fields),4656);
        Files.write(file,historical);
        byte[] level=Files.readAllBytes(root.resolve("level.dat"));
        try(var start=SavedWorldStart.open(root)) {
            try {
                start.prepareStockClockSave();
                throw new AssertionError("prepared a clock writer over a historical border envelope");
            } catch(IOException refused) {
                if(!refused.getMessage().equals("saved data needs explicit migration: world_border.dat"))throw refused;
            }
        }
        assert Arrays.equals(historical,Files.readAllBytes(file));
        assert Arrays.equals(level,Files.readAllBytes(root.resolve("level.dat")));
    }

    private static void checkStationaryTransition(Path root,Path file,CompoundTag data) throws Exception {
        var fields=new LinkedHashMap<>(data.children());
        fields.put("lerp_time",new LongTag(400));
        byte[] stationary=saved(new CompoundTag(fields),MinecraftProtocol.DATA_VERSION);
        Files.write(file,stationary);
        var expected=new PlayLevelInfoPackets.Border(40,-12,3000,3000,0,29_999_984,8,7);
        try(var start=SavedWorldStart.open(root)) {
            var border=start.border("fixture:deep");
            assert PlayLevelInfoPackets.readBorder(PlayLevelInfoPackets.writeBorder(border)).equals(expected);
            var profile=new LoginPackets.Profile(new UUID(18,17),"BorderFixture",List.of());
            var verified=new LoginConfigurationSession.Result(profile,ConfigurationPackets.ClientInformation.defaults(),
                    Optional.empty(),true);
            try {
                start.prepareLanding(verified,"fixture:deep",new BlockPos(1540,64,-12));
                throw new AssertionError("accepted a landing outside the stationary bounds");
            } catch(IOException refused) {
                assert refused.getMessage().equals("landing is outside the saved realm");
            }
            var save=start.prepareStockClockSave();
            save.flush(12346,save.start().clocks(),221);
        }
        try(var reopened=SavedWorldStart.open(root)) {
            assert reopened.metadata().time()==12346;
            assert reopened.border("fixture:deep").equals(expected);
        }
        assert Arrays.equals(stationary,Files.readAllBytes(file));
        byte[] level=Files.readAllBytes(root.resolve("level.dat"));

        fields.put("lerp_target",new DoubleTag(3100));
        refusesBorder(root,file,fields,"unsupported saved world border");
        fields.put("lerp_target",new DoubleTag(Double.NaN));
        refusesBorder(root,file,fields,"nonfinite saved number");
        fields.remove("lerp_target");
        refusesBorder(root,file,fields,"incomplete saved realm border");
        fields.put("lerp_target",new DoubleTag(3000));
        fields.put("lerp_time",new LongTag(-1));
        refusesBorder(root,file,fields,"unsupported saved world border");
        assert Arrays.equals(level,Files.readAllBytes(root.resolve("level.dat")));
    }

    private static void refusesBorder(Path root,Path file,Map<String,Tag> fields,String error) throws IOException {
        byte[] raw=saved(new CompoundTag(fields),MinecraftProtocol.DATA_VERSION);
        Files.write(file,raw);
        try(var ignored=SavedWorldStart.open(root)) {
            throw new AssertionError("accepted an unsupported border");
        } catch(IOException refused) {
            if(!refused.getMessage().contains(error))throw refused;
        }
        assert Arrays.equals(raw,Files.readAllBytes(file));
    }

    private static byte[] saved(CompoundTag data,int version) throws IOException {
        return NbtCodec.writeNamed(new Named("",new CompoundTag(Map.of("data",data,"DataVersion",new IntTag(version)))));
    }
}
