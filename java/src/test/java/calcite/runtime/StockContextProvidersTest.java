package calcite.runtime;

import calcite.test.StandaloneSkip;
import calcite.wire.NbtCodec.*;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.ScalarItemStacks;
import calcite.wire.StockItemWorldData;
import calcite.world.VerifiedVanillaBundle;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;

public final class StockContextProvidersTest {
    public static void main(String[] args)throws Exception{
        String assets=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(assets==null)StandaloneSkip.missing("stock play assets");
        Path jar=Path.of(assets).resolve("server-26.4.1.jar");
        var registry=PinnedVanillaRegistrySnapshot.load(Path.of(assets).resolve("registry-wire-779.bin"));
        Path temp=Files.createTempDirectory("stock-context-providers");
        try{
            // The actual station reader verifies all 30 native codec rows,
            // fixed lookup names, both registry records and the fast predicate.
            StockStationRecipes.load(jar,registry);
            var cache=temp.resolve("cache");
            var held=VerifiedVanillaBundle.openForBoot(jar,cache);
            StockStationRecipes.load(held,registry);
            StockStationRecipes.load(VerifiedVanillaBundle.openForBoot(temp.resolve("absent.jar"),cache),registry);
            Files.write(cache.resolve("vanilla-26.4.1-server.jar"),new byte[]{1,2,3});
            StockStationRecipes.load(held,registry);
            StockStationRecipes.load(VerifiedVanillaBundle.openForBoot(jar,cache),registry);
            Path blocked=temp.resolve("blocked");Files.write(blocked,new byte[]{7});
            StockStationRecipes.load(VerifiedVanillaBundle.openForBoot(jar,blocked),registry);
            check(Arrays.equals(Files.readAllBytes(blocked),new byte[]{7}),"blocked cache mutated");

            var normal=StockStationMenu.stockFuel(StockStationMenu.Kind.FURNACE);
            var blast=StockStationMenu.stockFuel(StockStationMenu.Kind.BLAST_FURNACE);
            var smoker=StockStationMenu.stockFuel(StockStationMenu.Kind.SMOKER);
            var brew=StockStationMenu.stockFuel(StockStationMenu.Kind.BREWING_STAND);
            var providers=StockContextProviders.rows();
            var by=new HashMap<String,StockContextProviders.Row>();
            providers.forEach(row->by.put(row.id(),row));
            int defaultFuels=0,compostable=0;
            var codec=ScalarItemStacks.builtin();
            for(int id=0;id<codec.itemCount();id++){
                var stack=new ScalarItemStacks.Stack(id,1,List.of());
                var compost=StockCompostProvider.threshold(stack);
                if(compost.isPresent())compostable++;
                for(var c:List.of(ScalarItemStacks.Component.COOKING_FUEL,ScalarItemStacks.Component.BREWING_FUEL)){
                    if(!(codec.effective(stack,c) instanceof StockItemWorldData.Fuel fuel))continue;
                    defaultFuels++;
                    var amount=by.get(((StringTag)fuel.amount()).value());
                    var speed=by.get(((StringTag)fuel.speed()).value());
                    for(var fast:List.of(false,true)){
                        int want=fast?amount.fast():amount.normal();
                        float multiplier=Float.intBitsToFloat(fast?speed.fast():speed.normal());
                        var actual=(fast?blast:normal).resolve(fuel);
                        check(actual.amount()==want&&actual.speed()==multiplier,"native default fuel "+id);
                        if(fast)check(smoker.resolve(fuel).equals(actual),"smoker native context "+id);
                        else check(brew.resolve(fuel).equals(actual),"brewing native context "+id);
                    }
                }
            }
            check(compostable==122&&defaultFuels>100,"stock default provider rows");
            // Only existing names remain admitted. Literal amounts are
            // not quotients and unknown floats retain the native fallback.
            var literal=new StockItemWorldData.Fuel(StockItemWorldData.FuelKind.COOKING,new IntTag(67),new FloatTag(2));
            check(blast.resolve(literal).equals(new StockStationMenu.Fuel(67,2)),"literal quotient regression");
            var unknown=new StockItemWorldData.Fuel(StockItemWorldData.FuelKind.COOKING,new IntTag(67),new StringTag("minecraft:unknown"));
            check(blast.resolve(unknown).equals(new StockStationMenu.Fuel(67,1)),"unknown speed default");
            try{
                blast.resolve(new StockItemWorldData.Fuel(StockItemWorldData.FuelKind.COOKING,
                        new StringTag("minecraft:cooking/fast_burn_time_reduction_factor"),new FloatTag(1)));
                throw new AssertionError("internal provider newly admitted as fuel");
            }catch(IllegalStateException expected){}
            // Native actual block_int fixture, including unconsumed random
            // on always-success and empty block cases.
            var bytes=new ByteArrayOutputStream();
            try(var w=new DataOutputStream(bytes)){
                for(var row:providers.stream().filter(r->r.compost()>=0).sorted(Comparator.comparing(StockContextProviders.Row::id)).toList())
                    for(int fill=0;fill<7;fill++)for(int seed=0;seed<32;seed++){
                        var random=new Random(seed);
                        w.writeInt(StockCompostProvider.rises(row.compost(),fill,random)?1:0);
                        w.writeLong(random.nextLong());
                    }
            }
            var raw=bytes.toByteArray();
            check(raw.length==StockContextProviders.compostWitnessBytes()&&sha(raw).equals(StockContextProviders.compostWitnessSha()),"native compost RNG");
            System.out.println("30 exact native provider rows, fast cooking predicate, "+defaultFuels+" stock fuel default components, 122 compostable defaults, 1120 exact native RNG outcomes, six physical/direct source reads");
        }finally{try(var walk=Files.walk(temp)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
    private static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);}
    private static String sha(byte[] bytes)throws Exception{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));}
}
