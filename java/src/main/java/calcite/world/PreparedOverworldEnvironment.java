package calcite.world;

// Weather and sky tick from pinned Calcite world/weather.calx and server/play.calx (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.IntUnaryOperator;

/** The owner-only weather and sky of a prepared Overworld with its vanilla clock. */
public final class PreparedOverworldEnvironment {
    private static final String CLOCK = "minecraft:overworld";
    private static final String SKY = "minecraft:gameplay/sky_light_level";

    public record Weather(int clearTime, int rainTime, int thunderTime, boolean raining, boolean thundering, boolean dirty) {}

    public record Levels(float rain, float oldRain, float thunder, float oldThunder) {
        public float rainLevel() { return oldRain + (rain - oldRain); }
        public float thunderLevel() { return (oldThunder + (thunder - oldThunder)) * rainLevel(); }
        public boolean raining() { return rainLevel() > 0.2; }
    }

    public enum Change { START_RAINING, STOP_RAINING, RAIN_LEVEL, THUNDER_LEVEL }
    public record Event(Change change, float value, boolean everyone) {}
    public record Step(Weather weather, Levels levels, List<Event> events) {
        public Step { events=List.copyOf(events); }
    }
    public record Sky(float light, int darken) {}

    private final boolean weathered;
    private final EnvironmentAttributes.Sampler skyLight;
    private final SavedWeather weather;
    private Levels levels;

    public PreparedOverworldEnvironment(Weather weather, boolean weathered, Map<?, ?> attributes, List<Map<?, ?>> timelines) {
        this(new SavedWeather(weather), weathered, attributes, timelines);
    }

    /** Share saved weather while keeping an independent fade for this realm. */
    public PreparedOverworldEnvironment(SavedWeather weather, boolean weathered, Map<?, ?> attributes, List<Map<?, ?>> timelines) {
        this.weather = Objects.requireNonNull(weather);
        this.weathered = weathered;
        this.skyLight = EnvironmentAttributes.compile(SKY, attributes, timelines, weathered, CLOCK::equals);
        float rain = weathered && weather.state().raining() ? 1f : 0f;
        levels = new Levels(rain, 0f, rain > 0f && weather.state().thundering() ? 1f : 0f, 0f);
    }

    public Weather weather() { return weather.state(); }
    public Levels levels() { return levels; }

    /** Use the level's own bounded random source. The rule gates timers, not the visible levels. */
    public List<Event> advanceWeather(boolean runsNormally, boolean advanceWeather, IntUnaryOperator nextInt) {
        if (!runsNormally || !weathered) return List.of();
        if (advanceWeather) weather.advanceTimers(nextInt);
        var step=stepWeather(weather.state(),levels,false,nextInt);
        levels=step.levels();
        return step.events();
    }

    /** Advance a realm's levels using its effective saved weather bank. */
    public static Step stepWeather(Weather weather,Levels before,boolean advanceWeather,IntUnaryOperator nextInt) {
        if (advanceWeather) weather=advanceTimers(weather,nextInt);
        var levels = new Levels(fade(before.rain(), weather.raining()), before.rain(),
                fade(before.thunder(), weather.thundering()), before.thunder());

        var events = new ArrayList<Event>(5);
        if (before.rain() != levels.rain()) events.add(new Event(Change.RAIN_LEVEL, levels.rain(), false));
        if (before.thunder() != levels.thunder()) events.add(new Event(Change.THUNDER_LEVEL, levels.thunder(), false));
        if (before.raining() != levels.raining()) {
            events.add(new Event(before.raining() ? Change.STOP_RAINING : Change.START_RAINING, 0f, true));
            events.add(new Event(Change.RAIN_LEVEL, levels.rain(), true));
            events.add(new Event(Change.THUNDER_LEVEL, levels.thunder(), true));
        }
        return new Step(weather,levels,events);
    }

    /** Sample after weather and before tickTime, using the clocks already advanced in the global phase. */
    public Sky sky(SavedWorldClocks clocks) {
        long tick = clocks.clocks().getFirst().totalTicks();
        float light = skyLight.at(tick, levels.rainLevel(), levels.thunderLevel()).number();
        return new Sky(light, (int) (15f - light));
    }

    private static Weather advanceTimers(Weather weather,IntUnaryOperator nextInt) {
        int clear = weather.clearTime(), rain = weather.rainTime(), thunder = weather.thunderTime();
        boolean raining = weather.raining(), thundering = weather.thundering();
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
        return new Weather(clear, rain, thunder, raining, thundering, true);
    }

    private static int between(IntUnaryOperator nextInt, int min, int max) { return nextInt.applyAsInt(max - min + 1) + min; }
    private static float fade(float before, boolean on) { return Math.clamp(on ? before + .01f : before - .01f, 0f, 1f); }
}
