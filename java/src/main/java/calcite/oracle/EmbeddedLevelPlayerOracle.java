package calcite.oracle;

import calcite.wire.NbtCodec.*;
import calcite.world.CommandSnbtPrefix;
import calcite.world.SplitLevelMetadataFileFix.PlayerExtraction;

import java.util.HashMap;
import java.util.List;
import java.util.Optional;

/** The player-typed DataFixer transition invoked by the 4772 level-to-saved-data split. */
final class EmbeddedLevelPlayerOracle {
    private static final int VERSION = 4772;

    private EmbeddedLevelPlayerOracle() {}

    static PlayerExtraction extract(Tag raw,List<String> lines) {
        if (!(raw instanceof CompoundTag player)) {
            String snbt = CommandSnbtPrefix.print(raw);
            lines.add("ERROR Failed to parse either. First: Not a map: " + snbt + "; Second: Not a map: " + snbt);
            String kind = "net.minecraft.nbt." + raw.getClass().getSimpleName();
            throw new Failure("java.lang.ClassCastException: class " + kind
                    + " cannot be cast to class net.minecraft.nbt.CompoundTag (" + kind
                    + " and net.minecraft.nbt.CompoundTag are in unnamed module of loader 'app')",lines);
        }
        var upgraded = WorldFolderPlayers.upgrade(player,VERSION);
        upgraded.warnings().forEach(message -> lines.add("WARN " + message));
        if (upgraded.logged() != null) lines.add("ERROR " + upgraded.logged());
        if (upgraded.thrown() != null) throw new Failure(upgraded.thrown(),lines);
        var data = upgraded.data();
        Tag uuid = data.children().get("UUID");
        if (uuid != null) return new PlayerExtraction(uuid,Optional.empty());
        var saved = new HashMap<>(data.children());
        saved.put("DataVersion",new IntTag(VERSION));
        return new PlayerExtraction(new IntArrayTag(new int[4]),Optional.of(new CompoundTag(saved)));
    }

    static final class Failure extends RuntimeException {
        private final List<String> lines;
        Failure(String message,List<String> lines) {
            super(message);
            this.lines=List.copyOf(lines);
        }
        List<String> lines() { return lines; }
    }
}
