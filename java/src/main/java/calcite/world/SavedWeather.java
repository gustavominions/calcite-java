package calcite.world;

// Shared weather state from pinned Calcite world/weather.calx (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.NbtCodec.ByteTag;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.IntTag;
import calcite.wire.NbtCodec.Tag;
import java.util.LinkedHashMap;
import java.util.Objects;
import java.util.Optional;
import java.util.function.IntUnaryOperator;

/** Server-wide saved weather. Each level owns its separate, transient fade levels. */
public final class SavedWeather {
    private PreparedOverworldEnvironment.Weather state;

    public SavedWeather(PreparedOverworldEnvironment.Weather state) {
        this.state = Objects.requireNonNull(state);
    }

    /** A missing or undecodable payload is replaced by fresh, dirty weather. */
    public static SavedWeather load(Optional<CompoundTag> data) {
        Objects.requireNonNull(data);
        if (data.isPresent()) {
            var fields = data.orElseThrow().children();
            Number clear = ChunkSidecarNbt.number(fields.get("clear_weather_time"));
            Number rain = ChunkSidecarNbt.number(fields.get("rain_time"));
            Number thunder = ChunkSidecarNbt.number(fields.get("thunder_time"));
            Number raining = ChunkSidecarNbt.number(fields.get("raining"));
            Number thundering = ChunkSidecarNbt.number(fields.get("thundering"));
            if (clear != null && rain != null && thunder != null && raining != null && thundering != null) {
                return new SavedWeather(new PreparedOverworldEnvironment.Weather(clear.intValue(), rain.intValue(),
                        thunder.intValue(), raining.doubleValue() != 0, thundering.doubleValue() != 0, false));
            }
        }
        return new SavedWeather(new PreparedOverworldEnvironment.Weather(0, 0, 0, false, false, true));
    }

    public PreparedOverworldEnvironment.Weather state() { return state; }
    public boolean dirty() { return state.dirty(); }

    /** The data compound within weather.dat. */
    public CompoundTag pack() {
        var fields = new LinkedHashMap<String, Tag>();
        fields.put("clear_weather_time", new IntTag(state.clearTime()));
        fields.put("rain_time", new IntTag(state.rainTime()));
        fields.put("thunder_time", new IntTag(state.thunderTime()));
        fields.put("raining", new ByteTag((byte) (state.raining() ? 1 : 0)));
        fields.put("thundering", new ByteTag((byte) (state.thundering() ? 1 : 0)));
        return new CompoundTag(fields);
    }

    public void setParameters(int clear, int rain, boolean raining, boolean thundering) {
        state = new PreparedOverworldEnvironment.Weather(clear, rain, rain, raining, thundering, true);
    }

    public void reset() {
        state = new PreparedOverworldEnvironment.Weather(state.clearTime(), 0, 0, false, false, true);
    }

    void advanceTimers(IntUnaryOperator nextInt) {
        int clear = state.clearTime(), rain = state.rainTime(), thunder = state.thunderTime();
        boolean raining = state.raining(), thundering = state.thundering();
        if (clear > 0) {
            clear--;
            thunder = thundering ? 0 : 1;
            rain = raining ? 0 : 1;
            thundering = raining = false;
        } else {
            if (thunder > 0) {
                if (--thunder == 0) thundering = !thundering;
            } else thunder = thundering ? between(nextInt, 3600, 15600) : between(nextInt, 12000, 180000);
            if (rain > 0) {
                if (--rain == 0) raining = !raining;
            } else rain = raining ? between(nextInt, 12000, 24000) : between(nextInt, 12000, 180000);
        }
        state = new PreparedOverworldEnvironment.Weather(clear, rain, thunder, raining, thundering, true);
    }

    private static int between(IntUnaryOperator nextInt, int min, int max) {
        return nextInt.applyAsInt(max - min + 1) + min;
    }
}
