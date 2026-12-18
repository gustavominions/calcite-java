package calcite.runtime;

import calcite.game.PlayerStatus;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlayEntityMetadata;
import calcite.wire.PlayEntityMetadata.*;
import calcite.wire.PlayRespawnPackets.Health;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

public final class PlayPlayerTrackedHealthTest {
    public static void main(String[] args) throws Exception {
        var rows = new ArrayList<String>();
        var one = new PlayPlayerStatus.Vitals(saved(1F), false, false);
        // SetHealth is independent of metadata, even when both series start with the same value.
        equal(Optional.of(new Health(1F, 20, 5F)), one.tickPlayer().health());
        rows.add(row("loaded-one", one.takeTrackedMetadata()));
        rows.add(row("loaded-one-clean", one.takeTrackedMetadata()));
        equal(Optional.empty(), one.tickPlayer().health());

        var player = PlayerStatus.read(saved(19F), 20F);
        rows.add(row("loaded-nineteen", tracked(player)));
        player.setHealth(19F, 20F);
        rows.add(row("same-health", tracked(player)));
        player.setHealth(18F, 20F);
        player.setHealth(19F, 20F);
        rows.add(row("returned-to-sent", tracked(player)));
        player.heal(1F, 20F);
        rows.add(row("healed", tracked(player)));

        try (var nativeRows = PlayPlayerTrackedHealthTest.class.getResourceAsStream("/calcite/wire/player-tracked-health-calcite.txt")) {
            if (nativeRows == null) throw new AssertionError("missing pinned tracked health fixture");
            equal(new String(nativeRows.readAllBytes(), StandardCharsets.UTF_8), String.join("\n", rows) + "\n");
        }
        System.out.println("Tracked player health: four exact Calcite packet bodies, two silent passes, and independent SetHealth sync.");
    }

    private static CompoundTag saved(float health) {
        return new CompoundTag(Map.of("Health", new FloatTag(health)));
    }

    private static List<Field> tracked(PlayerStatus player) {
        var health = player.takeTrackedHealth();
        return health.isPresent() ? List.of(new Field(9, new Decimal((float) health.getAsDouble()))) : List.of();
    }

    private static String row(String label, List<Field> fields) throws Exception {
        if (fields.isEmpty()) return label + " -";
        var update = new Update(300, fields);
        var bytes = PlayEntityMetadata.write(update);
        equal(update, PlayEntityMetadata.read(bytes));
        return label + " " + HexFormat.of().formatHex(bytes);
    }

    private static void equal(Object expected, Object actual) {
        if (!Objects.equals(expected, actual)) throw new AssertionError("expected " + expected + ", got " + actual);
    }
}
