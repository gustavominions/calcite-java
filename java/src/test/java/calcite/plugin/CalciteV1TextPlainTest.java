package calcite.plugin;

import calcite.wire.NbtCodec;
import calcite.world.EnvironmentOracle;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import static calcite.wire.NbtCodec.*;

public final class CalciteV1TextPlainTest {
    private static StringTag text(String s) { return new StringTag(s); }
    private static CompoundTag tr(String key, Tag... args) {
        // A heterogeneous NBT list wraps the non-compounds in single-key compounds.
        return new CompoundTag(Map.of("translate",text(key),"with",new ListTag(10,Arrays.stream(args)
                .map(t -> t instanceof CompoundTag ? t : new CompoundTag(Map.of("",t))).toList())));
    }
    private static CompoundTag add(CompoundTag tag, String key, Tag value) {
        var fields = new java.util.LinkedHashMap<>(tag.children());
        fields.put(key, value);
        return new CompoundTag(fields);
    }

    private static void check(CalciteV1Core core, CalciteV1.ContextToken token, Tag component, String expected) {
        try {
            byte[] encoded = NbtCodec.writeNetwork(component);
            byte[] memory = Arrays.copyOf(encoded, encoded.length + expected.getBytes(StandardCharsets.UTF_8).length + 16);
            int n = core.dispatch(24, token, memory, 0, encoded.length, encoded.length, memory.length - encoded.length);
            String actual = n < 0 ? "status " + n : new String(memory, encoded.length, n, StandardCharsets.UTF_8);
            if (!actual.equals(expected)) throw new AssertionError(expected + " != " + actual);
        } catch (java.io.IOException e) { throw new AssertionError(e); }
    }

    public static void main(String[] args) throws Exception {
        Map<String,String> english = args.length == 1 ? EnvironmentOracle.open(Path.of(args[0]), true).language()
                : Map.of("entity.minecraft.zombie","Zombie","death.attack.mob","%1$s was slain by %2$s",
                        "commands.give.success.single","Gave %s %s to %s","options.percent_value","%s: %s%%");
        verify(english);
    }

    public static void verify(Map<String,String> english)throws Exception {
        var dir = Files.createTempDirectory("calcite-text");
        try (var data = new CalciteV1DataService(dir,new CalciteV1DataService.Owners() {
            public UUID player(long h) { return null; }
            public String world(long h) { return null; }
        })) {
            var services = new CalciteV1EndpointSession.Services(new CalciteV1PermissionService(h -> null,null),
                    data,new CalciteV1GlobalTaskService(1),null,null,null,null,null,null,null,english);
            if(english instanceof calcite.world.PackedStockLanguage&&services.language()!=english)
                throw new AssertionError("verified immutable stock language was copied");
            var zombie = tr("entity.minecraft.zombie");
            CalciteV1EndpointSession.Hook load = (call,core) -> {
                check(core,call.token(),zombie,"entity.minecraft.zombie");
                return 0;
            };
            CalciteV1EndpointSession.Hook post = (call,core) -> {
                var token = call.token();
                check(core,token,add(tr("death.attack.mob",text("Steve"),zombie),"extra",new ListTag(8,List.of(text("!")))),"Steve was slain by Zombie!");
                check(core,token,tr("commands.give.success.single",new IntTag(3),text("[Stick]"),text("Steve")),"Gave 3 [Stick] to Steve");
                check(core,token,tr("options.percent_value",text("FOV"),text("70")),"FOV: 70%");
                check(core,token,add(tr("plugin.greeting",text("Steve"),zombie),"fallback",text("Hello %2$s and %1$s")),"Hello Zombie and Steve");
                check(core,token,tr("plugin.greeting",text("Steve"),zombie),"plugin.greeting");
                check(core,token,add(zombie,"fallback",text("Undead")),"Zombie");
                check(core,token,add(tr("plugin.bad",text("Steve")),"fallback",text("%s, %0$s")),"%s, %0$s");
                check(core,token,add(tr("mask",text("a"),text("b")),"fallback",text("%2$s %s %s %%")),"b a b %");
                check(core,token,new CompoundTag(Map.of("keybind",text("key.jump"))),"key.jump");
                check(core,token,new CompoundTag(Map.of("selector",text("@a"))),"@a");
                var edge = add(tr("mask",text("x".repeat(32_766))),"fallback",text("%1$s".repeat(32)+"a".repeat(63)+"😀"));
                check(core,token,edge,"x".repeat(1_048_512)+"a".repeat(63));
                try {
                    byte[] bad = NbtCodec.writeNetwork(tr("unused",new CompoundTag(Map.of("bad",text("arg")))));
                    if (core.dispatch(24,token,bad,0,bad.length,0,0) != -1) throw new AssertionError("invalid unused argument");
                } catch (java.io.IOException e) { throw new AssertionError(e); }
                return 0;
            };
            try (var endpoint = new CalciteV1EndpointSession("plain",0,1,new CalciteV1EventRegistration.Binding(0,Map.of()),
                    new CalciteV1EndpointSession.Hooks(load,post,Optional.empty()),services)) {
                if (endpoint.load().status()!=0 || endpoint.call(0,0,new byte[0]).status()!=0) throw new AssertionError();
            }
        } finally {
            try (var files = Files.walk(dir)) {
                for (var f : files.sorted(java.util.Comparator.reverseOrder()).toList()) Files.delete(f);
            }
        }
    }
}
