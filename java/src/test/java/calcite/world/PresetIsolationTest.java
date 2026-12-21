package calcite.world;

import java.util.Map;

/** Reusing a preset tree must leave each resolver's tie-breaking history private. */
public final class PresetIsolationTest {
    public static void main(String[] args) {
        for(String name:new String[]{"overworld","nether"}) {
            var spec=Map.of("type","minecraft:multi_noise","preset","minecraft:"+name);
            var first=ClimateBiomeSource.read(spec);
            var second=ClimateBiomeSource.read(spec);
            var router=new ClimateRouter(name,42);
            var left=first.resolver(router);
            var right=second.resolver(router);
            var untouched=first.resolver(router);
            var initial=untouched.history();
            for(int i=-128;i<=128;i++) {
                String a=left.biomeAtQuart(i,i%63,2*i-1);
                String b=right.biomeAtQuart(i,i%63,2*i-1);
                if(!a.equals(b)||left.history().equals(right.history()))
                    throw new AssertionError("foreign resolver state");
                if(!untouched.history().equals(initial))throw new AssertionError("shared mutable tie history");
            }
            try {
                right.restoreHistory(left.history());
                throw new AssertionError("accepted foreign history");
            } catch(IllegalArgumentException expected) { }
            untouched.restoreHistory(left.history());
            if(!untouched.history().equals(left.history()))throw new AssertionError("lost local history");
        }
    }
}
