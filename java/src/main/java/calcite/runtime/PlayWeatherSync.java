package calcite.runtime;

import calcite.wire.PlayLevelInfoPackets;
import calcite.world.PreparedOverworldTick;
import calcite.world.PreparedOverworldEnvironment;
import java.util.ArrayList;
import java.util.List;

/** Client weather updates for observers of a completed prepared-level weather step. */
public final class PlayWeatherSync {
    private PlayWeatherSync() {}

    public enum Audience { LEVEL, SHARED_WEATHER_LEVELS, ALL_LEVELS }

    public record Update(Audience audience, PlayLevelInfoPackets.GameEvent event) {
        public byte[] packet() { return PlayLevelInfoPackets.writeGameEvent(event); }
    }

    /** Describes the native audiences without selecting or sending to any connections. */
    public static List<Update> updates(PreparedOverworldTick.EnvironmentTick weather,
                                       boolean localWeather, boolean hasActiveLocalWeather) {
        return updates(weather.changes(),localWeather,hasActiveLocalWeather);
    }

    static List<Update> updates(List<PreparedOverworldEnvironment.Event> changes,
                                boolean localWeather,boolean hasActiveLocalWeather) {
        var out = new ArrayList<Update>(changes.size());
        for (var change : changes) {
            int id = switch (change.change()) {
                case START_RAINING -> 1;
                case STOP_RAINING -> 2;
                case RAIN_LEVEL -> 7;
                case THUNDER_LEVEL -> 8;
            };
            var audience = !change.everyone() || localWeather ? Audience.LEVEL
                    : hasActiveLocalWeather ? Audience.SHARED_WEATHER_LEVELS : Audience.ALL_LEVELS;
            out.add(new Update(audience, new PlayLevelInfoPackets.GameEvent(id, change.value())));
        }
        return List.copyOf(out);
    }
}
