package calcite.game;

import calcite.game.MobEffects.Active;
import calcite.game.MobEffects.Details;
import calcite.game.MobEffects.Kind;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;

import static calcite.game.MobEffects.Kind.*;

public final class MobEffectsTest {
    public static void main(String[] args) throws Exception {
        nativeVectors();
        lifecycle();
        effectCodec();
        contents();
        consumables();
    }

    private static void nativeVectors() throws Exception {
        var in = MobEffectsTest.class.getResourceAsStream("/calcite/game/effects-native-26.4.1.tsv");
        int effects = 0, potions = 0, saved = 0;
        try (var lines = new BufferedReader(new InputStreamReader(Objects.requireNonNull(in), StandardCharsets.UTF_8))) {
            for (String line; (line = lines.readLine()) != null;) {
                String[] f = line.split("\t", -1);
                switch (f[0]) {
                    case "effect" -> {
                        Kind kind = MobEffects.find("minecraft:" + f[1]).orElseThrow();
                        equal(effects++, kind.id(), kind + " registry id");
                        equal(Integer.parseInt(f[2]), kind.category().ordinal(), kind + " category");
                        equal(Integer.parseInt(f[3]), kind.color(), kind + " color");
                        var p = kind.particle(false);
                        equal(Integer.parseInt(f[4]), p.id(), kind + " particle id");
                        equal(Integer.parseInt(f[5]), p.argb() == null ? 0 : p.argb(), kind + " opaque");
                        p = kind.particle(true);
                        equal(Integer.parseInt(f[6]), p.argb() == null ? 0 : p.argb(), kind + " ambient");
                        equal(f[7].equals("1"), kind.instantaneous(), kind + " instant");
                        var flags = new StringBuilder();
                        for (int amp : new int[]{0,1,5,6,31,32,255})
                            for (int t : new int[]{0,1,7,20,24,25,39,40,49,50,600})
                                flags.append(kind.shouldTick(t, amp) ? '1' : '0');
                        equal(f[8], flags.toString(), kind + " 77 tick checks");
                        var mod = kind.modifier().map(m -> m.attribute() + "," + m.path() + ","
                                + Long.toUnsignedString(Double.doubleToRawLongBits(m.amount())) + "," + m.operation());
                        equal(f[9], mod.orElse("-"), kind + " modifier bits");
                        equal(f[10], kind.sound().orElse("-"), kind + " sound");
                    }
                    case "potion" -> {
                        potions++;
                        var row = new StringBuilder();
                        for (var e : PotionContents.potionEffects("minecraft:" + f[1]))
                            row.append(e.kind().id()).append(':').append(e.duration()).append(':').append(e.amplifier()).append(';');
                        equal(f[2], row.toString(), f[1] + " effects");
                        equal(Integer.parseInt(f[3]), PotionContents.color(new StringTag(f[1])), f[1] + " color");
                    }
                    case "saved" -> {
                        saved++;
                        Active e = switch (f[1]) {
                            case "default" -> new Active(SPEED, 0, 0);
                            case "hidden" -> {
                                var hidden = new Active(REGENERATION, 100, 0);
                                hidden.update(new Details(50, 1));
                                yield hidden;
                            }
                            case "flags" -> new Active(POISON, new Details(-1, 200, true, false, true), List.of());
                            default -> throw new AssertionError(f[1]);
                        };
                        byte[] nativeBytes = HexFormat.of().parseHex(f[2]);
                        equal(f[2], HexFormat.of().formatHex(NbtCodec.writeNetwork(e.saved())), f[1] + " nbt bytes");
                        var original = MobEffects.read(NbtCodec.readNetwork(nativeBytes)).orElseThrow();
                        equal(e.kind(), original.kind(), f[1] + " kind");
                        equal(e.now(), original.now(), f[1] + " current state");
                        equal(e.hidden(), original.hidden(), f[1] + " hidden state");
                    }
                    default -> throw new AssertionError("unknown vector " + f[0]);
                }
            }
        }
        equal(41, effects, "effect fixture count");
        equal(48, potions, "potion fixture count");
        equal(3, saved, "saved fixture count");
        equal(41, MobEffects.REGISTRY.size(), "stock registry");
        System.out.println("Mob effects: 41 definitions, 3,157 tick decisions, 48 potions and 3 exact upstream NBT vectors.");
    }

    private static void lifecycle() {
        var e = new Active(REGENERATION, 100, 0);
        equal(true, e.update(new Details(50, 1)), "stronger effect takes over");
        equal(false, e.update(new Details(300, 0)), "only the hidden effect changes");
        equal(true, e.update(new Details(20, 2)), "stronger effect hides old state");
        equal(List.of(new Details(50, 1), new Details(300, 0)), e.hidden(), "hidden order");
        equal(true, e.update(new Details(400, 3)), "longer strongest effect replaces");
        equal(new Details(400, 3), e.now(), "new strongest state");
        equal(List.of(new Details(50, 1), new Details(300, 0)), e.hidden(), "no redundant hidden effect");

        var f = new Active(REGENERATION, 3, 1);
        equal(false, f.update(new Details(10, 0)), "hidden state alone does not trigger refresh");
        equal(false, f.tickDown(), "no downgrade yet");
        equal(false, f.tickDown(), "no downgrade yet");
        equal(true, f.tickDown(), "downgrade at expiry");
        equal(new Details(7, 0), f.now(), "hidden clock also ticks");
        equal(true, f.remaining(), "hidden effect retains duration");
        var zero = new Active(REGENERATION, new Details(2, 1), List.of(new Details(0, 0)));
        zero.tickDown();
        equal(true, zero.tickDown(), "zero-duration hidden effect is restored");
        equal(false, zero.remaining(), "zero-duration effect expires");
        var infinite = new Active(REGENERATION, -1, 300);
        infinite.tickDown();
        equal(new Details(-1, 255), infinite.now(), "infinite duration and upper amplifier clamp");
        equal(0, new Active(REGENERATION, 5, -2).amplifier(), "lower amplifier clamp");

        var flags = new Active(SPEED, new Details(100, 2, true, true, true), List.of());
        equal(true, flags.update(new Details(90, 2, false, false, true)), "flags update without a duration change");
        equal(new Details(100, 2, false, false, true), flags.now(), "ambient downgrade and particles");
        equal(false, flags.update(new Details(90, 2, true, false, true)), "shorter ambient effect cannot make it ambient");
        equal(.2F, MobEffects.jumpBoostPower(1), "jump boost");
        equal(0F, MobEffects.jumpBoostPower(-1), "no jump boost");
    }

    private static void effectCodec() {
        var p = MobEffects.read(compound("id", str("poison"), "amplifier", flag(-56),
                "show_particles", flag(0), "ambient", flag(1))).orElseThrow();
        equal(new Details(0, 200, true, false, false), p.now(), "unsigned amplifier and icon default");
        var coerced = MobEffects.read(compound("id", str("minecraft:speed"), "duration", new DoubleTag(-1.9),
                "ambient", new DoubleTag(.5), "show_particles", new DoubleTag(.5), "show_icon", new DoubleTag(0),
                "amplifier", new DoubleTag(-1.5))).orElseThrow();
        equal(new Details(-1, 255, true, true, false), coerced.now(), "DFU numeric coercion");
        equal(false, MobEffects.read(compound("id", str("minecraft:nothing"))).isPresent(), "unknown effect");
        equal(false, MobEffects.read(compound("id", str(":poison"))).isPresent(), "effect id strips only minecraft prefix");
        for (String field : List.of("duration", "amplifier", "show_particles", "ambient", "show_icon", "hidden_effect"))
            equal(false, MobEffects.read(compound("id", str("speed"), field, str("x"))).isPresent(), field + " malformed");
        equal(false, MobEffects.read(compound("id", str("speed"), "hidden_effect",
                compound("duration", str("x")))).isPresent(), "malformed hidden details");
        var a = compound("id", str("speed"), "duration", new IntTag(1));
        var b = compound("id", str("poison"), "duration", new IntTag(10));
        var c = compound("id", str("speed"), "duration", new IntTag(20));
        var all = MobEffects.readAll(list(10, a, b, c));
        equal(List.of(SPEED, POISON), all.stream().map(Active::kind).toList(), "duplicate preserves first position");
        equal(20, all.getFirst().duration(), "last duplicate wins");
        equal(List.of(), MobEffects.readAll(list(10, b, compound("id", str("poison"), "duration", str("x")))),
                "one malformed effect invalidates the whole living list");
    }

    private static void contents() {
        var effect = compound("id", str("luck"), "duration", new IntTag(-1));
        var custom = compound("potion", str("minecraft:poison"), "custom_effects", list(10, effect, compound("id", str("bad"))));
        var both = PotionContents.effects(custom, .25F);
        equal(List.of(POISON, LUCK), both.stream().map(Active::kind).toList(), "base before custom, malformed custom skipped");
        equal(List.of(225, -1), both.stream().map(Active::duration).toList(), "duration scaling");
        equal(1, PotionContents.effects(str("minecraft:strong_healing"), .25F).getFirst().duration(), "minimum tick");
        var shortEffects = PotionContents.effects(compound("custom_effects", list(10, compound("id", str("luck")),
                compound("id", str("speed"), "duration", new IntTag(3)))), .25F);
        equal(List.of(0, 1), shortEffects.stream().map(Active::duration).toList(), "zero and minimum tick");
        var orig = new Active(SPEED, new Details(50, 1), List.of(new Details(150, 0)));
        equal(List.of(), orig.scaled(1F).hidden(), "scaled copy has no hidden chain");
        var invisible = compound("custom_effects", list(10, compound("id", str("poison"), "show_particles", flag(0))));
        equal(PotionContents.BASE_COLOR, PotionContents.color(invisible), "hidden particles do not color contents");
        equal(16711680, PotionContents.color(compound("custom_color", new IntTag(16711680), "potion", str("poison"))),
                "explicit color comes first");
        equal(true, PotionContents.empty(compound()), "empty compound");
        equal(true, PotionContents.empty(compound("custom_effects", list(0))), "empty custom list");
        equal(false, PotionContents.empty(str("minecraft:water")), "water counts as contents");
        equal(false, PotionContents.empty(compound("custom_name", str("x"))), "custom name counts as contents");
        equal(false, PotionContents.empty(invisible), "invisible custom effect counts as contents");
    }

    private static void consumables() {
        var clear = compound("type", str("minecraft:clear_all_effects"));
        var totem = compound("death_effects", list(10, clear, compound("type", str("apply_effects"),
                "effects", list(10, compound("id", str("regeneration"), "amplifier", flag(1), "duration", new IntTag(900)),
                        compound("id", str("absorption"), "amplifier", flag(1), "duration", new IntTag(100)),
                        compound("id", str("fire_resistance"), "duration", new IntTag(800))))));
        var death = ConsumeEffects.deathEffects(totem);
        equal(ConsumeEffects.ClearAll.INSTANCE, death.getFirst(), "totem clears first");
        var apply = (ConsumeEffects.Apply) death.get(1);
        equal(1F, apply.probability(), "default probability");
        equal(List.of(REGENERATION, ABSORPTION, FIRE_RESISTANCE), apply.effects().stream().map(Active::kind).toList(), "totem kinds");
        equal(List.of(900, 100, 800), apply.effects().stream().map(Active::duration).toList(), "totem durations");
        equal(List.of(1, 1, 0), apply.effects().stream().map(Active::amplifier).toList(), "totem amplifiers");
        equal(List.of(), ConsumeEffects.deathEffects(compound()), "no death effects");
        equal(false, ConsumeEffects.read(list(10, clear, compound("type", str("dance")))).isPresent(), "invalid effects discard list");
        equal(false, ConsumeEffects.read(list(10, compound("type", str("apply_effects"), "effects", list(0),
                "probability", new FloatTag(1.5F)))).isPresent(), "probability must be in range");
        equal(new ConsumeEffects.Remove(List.of(POISON)), readOne(compound("type", str("remove_effects"),
                "effects", str("minecraft:poison"))), "remove one by name");
        equal(new ConsumeEffects.Remove(List.of(POISON, WITHER)), readOne(compound("type", str("remove_effects"),
                "effects", list(8, str("minecraft:poison"), str("wither")))), "remove ordered list");
        equal(new ConsumeEffects.RemoveTag("minecraft:bad"), readOne(compound("type", str("remove_effects"),
                "effects", str("#minecraft:bad"))), "unresolved tag");
        equal(new ConsumeEffects.Teleport(16, true), readOne(compound("type", str("teleport_randomly"))), "default teleport");
        equal(new ConsumeEffects.Teleport(8, false), readOne(compound("type", str("teleport_randomly"),
                "diameter", new FloatTag(8), "directional_particles", flag(0))), "plain teleport");
        equal(false, ConsumeEffects.read(list(10, compound("type", str("teleport_randomly"),
                "diameter", flag(0)))).isPresent(), "zero radius fails");
        equal(false, ConsumeEffects.read(list(10, compound("type", str("teleport_randomly"),
                "directional_particles", str("no")))).isPresent(), "malformed directional flag fails");
        equal(new ConsumeEffects.Sound("minecraft:entity.generic.eat", null, false),
                readOne(compound("type", str("play_sound"), "sound", str(":entity.generic.eat"))), "registered sound");
        equal(new ConsumeEffects.Sound("minecraft:block.bell.use", null, true),
                readOne(compound("type", str("play_sound"), "sound",
                        compound("sound_id", str(":block.bell.use"), "range", str("ignored")))), "written sound uses lenient range");
        equal(false, ConsumeEffects.sound(compound("sound_id", str(":BAD"))).isPresent(), "invalid sound identifier");
    }

    private static ConsumeEffects.Effect readOne(CompoundTag tag) {
        return ConsumeEffects.read(list(10, tag)).orElseThrow().getFirst();
    }

    private static StringTag str(String value) { return new StringTag(value); }
    private static ByteTag flag(int value) { return new ByteTag((byte) value); }
    private static ListTag list(int type, Tag... items) { return new ListTag(type, List.of(items)); }
    private static CompoundTag compound(Object... entries) {
        var m = new java.util.LinkedHashMap<String,Tag>();
        for (int i = 0; i < entries.length; i += 2) m.put((String) entries[i], (Tag) entries[i + 1]);
        return new CompoundTag(m);
    }
    private static void equal(Object want, Object got, String note) {
        if (!Objects.equals(want, got)) throw new AssertionError(note + ": expected " + want + ", got " + got);
    }
}
