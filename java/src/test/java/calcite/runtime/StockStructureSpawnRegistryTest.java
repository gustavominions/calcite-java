package calcite.runtime;

import calcite.test.StandaloneSkip;
import calcite.world.VerifiedVanillaBundle;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.CRC32;

/** Actual verified boot reader, all native reloadable structure-spawn rows. */
public final class StockStructureSpawnRegistryTest {
    public static void main(String[] args)throws Exception{
        String file=System.getenv("CALCITE_TEST_JIGSAW_BUNDLE");
        if(file==null)StandaloneSkip.missing("stock server bundle");
        Path bundle=Path.of(file);
        Path dir=Files.createTempDirectory("calcite-stock-structure-spawns");
        try{
            byte[] detached=check(StockSpawnSettings.load(bundle));
            Path cache=dir.resolve("cache");
            var held=VerifiedVanillaBundle.openForBoot(bundle,cache);
            byte[] cold=check(StockSpawnSettings.load(held));
            byte[] warm=check(StockSpawnSettings.load(VerifiedVanillaBundle.openForBoot(bundle,cache)));
            if(!Arrays.equals(detached,cold)||!Arrays.equals(cold,warm))
                throw new AssertionError("boot source differs");
            // A held exact indexed archive remains its own source. A corrupt
            // kept physical archive may not supply a fresh boot's data.
            Files.write(cache.resolve("vanilla-26.4.1-server.jar"),new byte[]{3,1,4});
            if(!Arrays.equals(detached,check(StockSpawnSettings.load(held)))||
                    !Arrays.equals(detached,check(StockSpawnSettings.load(VerifiedVanillaBundle.openForBoot(bundle,cache)))))
                throw new AssertionError("immutable source or cache recovery differs");
            Path blocked=dir.resolve("blocked");
            Files.write(blocked,new byte[]{1});
            if(!Arrays.equals(detached,check(StockSpawnSettings.load(VerifiedVanillaBundle.openForBoot(bundle,blocked))))||
                    !Arrays.equals(Files.readAllBytes(blocked),new byte[]{1}))
                throw new AssertionError("blocked optional cache changed source");
            System.out.println("six exact physical/direct stock reader acquisitions; 52 native rows, 29 adapted, 1 cats holder, 6 active override maps unchanged");
        }finally{try(var walk=Files.walk(dir)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }

    private static byte[] check(StockSpawnSettings settings)throws Exception{
        var source=settings.structureSource();
        var rows=source.rows();
        var registry=source.nativeRegistryBytes();
        var expectedLines=new ArrayList<String>();
        try(var in=Objects.requireNonNull(StockStructureSpawnRegistryTest.class.getResourceAsStream("stock-structure-spawn-native.tsv"))){
            Collections.addAll(expectedLines,new String(in.readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).strip().split("\\R"));
        }
        var got=new ArrayList<String>();
        int adapted=0,cat=0,groups=0,spawns=0;
        for(var row:rows.entrySet()){
            var value=row.getValue();
            if(value.adapted())adapted++;
            if(value.cats()){
                cat++;
                if(!row.getKey().equals("minecraft:swamp_hut"))throw new AssertionError("unknown cats holder");
            }
            groups+=value.groups().size();
            spawns+=value.groups().values().stream().mapToInt(g->g.spawns().size()).sum();
            byte[] bytes=StockStructureSpawnData.nativeRowBytes(value);
            got.add("R\t"+row.getKey()+"\t"+bytes.length+"\t"+sha(bytes));
        }
        var crc=new CRC32();crc.update(registry);
        got.add("S\t"+rows.size()+"\t"+registry.length+"\t"+sha(registry)+"\t"+crc.getValue());
        if(!expectedLines.equals(got)){
            for(int i=0;i<Math.min(got.size(),expectedLines.size());i++)
                if(!got.get(i).equals(expectedLines.get(i)))throw new AssertionError("native row differs: "+got.get(i)+" expected "+expectedLines.get(i));
            throw new AssertionError("native registry row count differs");
        }
        if(rows.size()!=52||adapted!=29||cat!=1||groups!=23||spawns!=9||
                settings.structures().size()!=6||!settings.structures().equals(source.overrides()))
            throw new AssertionError("existing stock source/override counts "+rows.size()+"/"+adapted+"/"+cat+"/"+groups+"/"+spawns);
        try{rows.clear();throw new AssertionError("mutable registry");}catch(UnsupportedOperationException expected){}
        try{rows.get("minecraft:swamp_hut").groups().clear();throw new AssertionError("mutable category map");}catch(UnsupportedOperationException expected){}
        try{rows.get("minecraft:swamp_hut").groups().get("creature").spawns().clear();throw new AssertionError("mutable spawn list");}catch(UnsupportedOperationException expected){}
        return registry;
    }
    private static String sha(byte[] bytes)throws Exception{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));}
}
