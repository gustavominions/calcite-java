package calcite.game;

import calcite.wire.NbtCodec.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static calcite.game.MobEffects.Kind.*;
import static java.util.Map.entry;

/** The potion_contents component projection from world/effects.calx. */
public final class PotionContents {
    public static final int BASE_COLOR = -13083194;

    private PotionContents() {}

    private record Form(MobEffects.Kind kind, int duration, int amplifier) {
        MobEffects.Active active() { return new MobEffects.Active(kind, duration, amplifier); }
    }

    private static final Map<String,List<Form>> POTIONS = Map.ofEntries(
            entry("night_vision", List.of(new Form(NIGHT_VISION, 3600, 0))),
            entry("long_night_vision", List.of(new Form(NIGHT_VISION, 9600, 0))),
            entry("invisibility", List.of(new Form(INVISIBILITY, 3600, 0))),
            entry("long_invisibility", List.of(new Form(INVISIBILITY, 9600, 0))),
            entry("leaping", List.of(new Form(JUMP_BOOST, 3600, 0))),
            entry("long_leaping", List.of(new Form(JUMP_BOOST, 9600, 0))),
            entry("strong_leaping", List.of(new Form(JUMP_BOOST, 1800, 1))),
            entry("fire_resistance", List.of(new Form(FIRE_RESISTANCE, 3600, 0))),
            entry("long_fire_resistance", List.of(new Form(FIRE_RESISTANCE, 9600, 0))),
            entry("swiftness", List.of(new Form(SPEED, 3600, 0))),
            entry("long_swiftness", List.of(new Form(SPEED, 9600, 0))),
            entry("strong_swiftness", List.of(new Form(SPEED, 1800, 1))),
            entry("slowness", List.of(new Form(SLOWNESS, 1800, 0))),
            entry("long_slowness", List.of(new Form(SLOWNESS, 4800, 0))),
            entry("strong_slowness", List.of(new Form(SLOWNESS, 400, 3))),
            entry("turtle_master", List.of(new Form(SLOWNESS, 400, 3), new Form(RESISTANCE, 400, 2))),
            entry("long_turtle_master", List.of(new Form(SLOWNESS, 800, 3), new Form(RESISTANCE, 800, 2))),
            entry("strong_turtle_master", List.of(new Form(SLOWNESS, 400, 5), new Form(RESISTANCE, 400, 3))),
            entry("water_breathing", List.of(new Form(WATER_BREATHING, 3600, 0))),
            entry("long_water_breathing", List.of(new Form(WATER_BREATHING, 9600, 0))),
            entry("healing", List.of(new Form(INSTANT_HEALTH, 1, 0))),
            entry("strong_healing", List.of(new Form(INSTANT_HEALTH, 1, 1))),
            entry("harming", List.of(new Form(INSTANT_DAMAGE, 1, 0))),
            entry("strong_harming", List.of(new Form(INSTANT_DAMAGE, 1, 1))),
            entry("poison", List.of(new Form(POISON, 900, 0))),
            entry("long_poison", List.of(new Form(POISON, 1800, 0))),
            entry("strong_poison", List.of(new Form(POISON, 432, 1))),
            entry("regeneration", List.of(new Form(REGENERATION, 900, 0))),
            entry("long_regeneration", List.of(new Form(REGENERATION, 1800, 0))),
            entry("strong_regeneration", List.of(new Form(REGENERATION, 450, 1))),
            entry("strength", List.of(new Form(STRENGTH, 3600, 0))),
            entry("long_strength", List.of(new Form(STRENGTH, 9600, 0))),
            entry("strong_strength", List.of(new Form(STRENGTH, 1800, 1))),
            entry("weakness", List.of(new Form(WEAKNESS, 1800, 0))),
            entry("long_weakness", List.of(new Form(WEAKNESS, 4800, 0))),
            entry("luck", List.of(new Form(LUCK, 6000, 0))),
            entry("slow_falling", List.of(new Form(SLOW_FALLING, 1800, 0))),
            entry("long_slow_falling", List.of(new Form(SLOW_FALLING, 4800, 0))),
            entry("wind_charged", List.of(new Form(WIND_CHARGED, 3600, 0))),
            entry("weaving", List.of(new Form(WEAVING, 3600, 0))),
            entry("oozing", List.of(new Form(OOZING, 3600, 0))),
            entry("infested", List.of(new Form(INFESTED, 3600, 0))),
            entry("freezing", List.of(new Form(FREEZING, 900, 0))),
            entry("long_freezing", List.of(new Form(FREEZING, 1800, 0)))
    );

    public static List<MobEffects.Active> potionEffects(String name) {
        return POTIONS.getOrDefault(MobEffects.path(name), List.of()).stream().map(Form::active).toList();
    }

    public static List<MobEffects.Active> effects(Tag contents, float scale) {
        String potion = null;
        List<Tag> custom = List.of();
        if (contents instanceof StringTag name) {
            potion = name.value();
        } else if (contents instanceof CompoundTag c) {
            var fields = c.children();
            if (fields.get("potion") instanceof StringTag name) potion = name.value();
            if (fields.get("custom_effects") instanceof ListTag items) custom = items.elements();
        }
        var out = new ArrayList<MobEffects.Active>();
        if (potion != null) {
            for (var effect : potionEffects(potion)) out.add(effect.scaled(scale));
        }
        for (var item : custom) MobEffects.read(item).ifPresent(effect -> out.add(effect.scaled(scale)));
        return List.copyOf(out);
    }

    public static boolean empty(Tag contents) {
        if (contents instanceof StringTag) return false;
        if (!(contents instanceof CompoundTag c)) return true;
        var m = c.children();
        if (m.containsKey("potion") || m.containsKey("custom_color") || m.containsKey("custom_name")) return false;
        return !(m.get("custom_effects") instanceof ListTag items) || items.elements().isEmpty();
    }

    public static int color(Tag contents) {
        if (contents instanceof CompoundTag c && c.children().get("custom_color") instanceof IntTag custom)
            return custom.value();
        int red = 0, green = 0, blue = 0, weight = 0;
        for (var effect : effects(contents, 1F)) {
            if (!effect.now().visible()) continue;
            int color = effect.kind().color(), w = effect.amplifier() + 1;
            red += w * ((color >> 16) & 255);
            green += w * ((color >> 8) & 255);
            blue += w * (color & 255);
            weight += w;
        }
        if (weight == 0) return BASE_COLOR;
        return 0xff000000 | ((red / weight) << 16) | ((green / weight) << 8) | (blue / weight);
    }
}
