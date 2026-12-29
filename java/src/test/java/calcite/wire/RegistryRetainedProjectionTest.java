package calcite.wire;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;

/** Native raw registry contents and retained immutable identity projection. */
public final class RegistryRetainedProjectionTest {
    private record RegistryWitness(int entries,String identityHash,int bytes,String rawHash){}
    private record TagWitness(int n,String digest){}
    private static final String INSTRUMENT="minecraft:instrument";
    private static volatile long consumed;

    public static void main(String[] args)throws Exception{
        String cfg=System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT");
        if(cfg==null){
            String assets=System.getenv("CALCITE_TEST_PLAY_ASSETS");
            if(assets==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_REGISTRY_SNAPSHOT");return;}
            cfg=Path.of(assets,"registry-wire-779.bin").toString();
        }
        var snapshot=PinnedVanillaRegistrySnapshot.load(Path.of(cfg));
        if(args.length!=0&&args[0].equals("--bench")){bench(snapshot);return;}
        verify(snapshot);
    }
    private static String digest(byte[] raw)throws Exception{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(raw));}
    private static String digest(String text)throws Exception{return digest(text.getBytes(StandardCharsets.UTF_8));}
    private static void verify(PinnedVanillaRegistrySnapshot snapshot)throws Exception{
        var registries=new LinkedHashMap<String,RegistryWitness>();var tags=new LinkedHashMap<String,TagWitness>();
        try(var r=new BufferedReader(new InputStreamReader(Objects.requireNonNull(RegistryRetainedProjectionTest.class
                .getResourceAsStream("registry-retained-projection-native.tsv")),StandardCharsets.UTF_8))){
            for(String line;(line=r.readLine())!=null;){
                var f=line.split("\t",-1);
                if(f[0].equals("registry"))registries.put(f[1],new RegistryWitness(Integer.parseInt(f[2]),f[3],Integer.parseInt(f[4]),f[5]));
                else if(f[0].equals("tags"))tags.put(f[1],new TagWitness(Integer.parseInt(f[2]),f[3]));
                else throw new AssertionError("unexpected native fixture");
            }
        }
        var view=new RegistrySnapshotOracle(snapshot);
        var known=view.knownRegistries();
        check(known.stream().map(RegistrySnapshotOracle.KnownRegistry::name).toList().equals(List.copyOf(registries.keySet())),"registry numeric group order");
        check(view.run(Map.of("op","known_packs")).output().get("packs").equals(List.of(List.of("minecraft","core","26.4.1"))),"known pack tuples");
        var synced=(List<?>)view.run(Map.of("op","synced")).output().get("registries");
        int n=0,bytes=0,tagCount=0;
        var fullPackets=snapshot.fullPackets();
        for(int slot=0;slot<known.size();slot++){
            var row=known.get(slot);String reg=row.name();var nativeRow=registries.get(reg);
            var data=(Map<?,?>)synced.get(slot);var entries=(List<?>)data.get("entries");var names=new ArrayList<String>();var flags=new ArrayList<String>();
            for(Object e:entries){
                var pair=(List<?>)e;String name=(String)pair.getFirst();names.add(name);
                flags.add(name+"="+(Boolean.TRUE.equals(pair.get(1))?"1":"0"));
            }
            check(reg.equals(data.get("name"))&&names.equals(row.entries())&&names.size()==nativeRow.entries
                    &&digest(String.join("\n",flags)).equals(nativeRow.identityHash),"native ID/compact data flags "+reg);
            check(view.entryNames(reg).equals(new HashSet<>(names)),"identity set "+reg);
            for(int i=0;i<names.size();i++)check(snapshot.networkId(reg,names.get(i)).orElse(-1)==i,"numeric identity "+reg);
            var out=view.run(Map.of("op","contents","registry",reg)).blobs().getFirst();
            check(out.length==nativeRow.bytes&&digest(out).equals(nativeRow.rawHash),"actual native raw NBT "+reg);
            out[0]^=0x7f; // Returned output never aliases the retained packet/range.
            check(digest(view.run(Map.of("op","contents","registry",reg)).blobs().getFirst()).equals(nativeRow.rawHash),"raw output aliases capture");
            var targeted=view.entryData(reg);check(List.copyOf(targeted.keySet()).equals(names),"targeted decoded entry order");
            var full=ConfigurationPackets.readRegistry(fullPackets.get(slot));
            for(var entry:full.entries())check(entry.data().equals(targeted.get(entry.id())),"targeted body "+entry.id());
            targeted.clear();check(view.entryData(reg).size()==names.size(),"oracle data map aliases retained state");
            n+=names.size();bytes+=nativeRow.bytes;
        }
        check(snapshot.tagGroups().stream().map(ConfigurationPackets.RegistryTags::registry).toList().equals(List.copyOf(tags.keySet())),"native packet tag group order");
        for(var pair:tags.entrySet()){
            var rows=(List<?>)view.run(Map.of("op","tags","registry",pair.getKey())).output().get("tags");
            var printed=new ArrayList<String>();
            for(Object row:rows){
                var item=(List<?>)row;String tag=(String)item.getFirst();var members=(List<?>)item.get(1);
                printed.add(tag+"="+String.join(",",members.stream().map(Object::toString).toList()));
                check(view.containsTag(pair.getKey(),tag),"native indexed tag "+tag);
            }
            check(rows.size()==pair.getValue().n&&digest(String.join("\n",printed)).equals(pair.getValue().digest),"native ordered tag members "+pair.getKey());
            check(!view.containsTag(pair.getKey(),"fixture:absent"),"invented tag");
            tagCount+=rows.size();
        }
        check(view.entryNames("fixture:absent")==null&&view.entryData("fixture:absent").isEmpty(),"absent metadata changed");
        try{view.run(Map.of("op","contents","registry","fixture:absent"));throw new AssertionError("invented registry contents");}
        catch(IllegalArgumentException expected){}
        try{snapshot.tagGroups().clear();throw new AssertionError("mutable bound tag groups");}
        catch(UnsupportedOperationException expected){}
        // A derived snapshot must use its own numeric/compact/raw view, not
        // any stale projection from its authenticated base.
        var stock=(NbtCodec.CompoundTag)view.entryData(INSTRUMENT).get("minecraft:admire_goat_horn");
        var fields=new LinkedHashMap<>(stock.children());fields.put("description",new NbtCodec.StringTag("fixture preview"));
        var derived=snapshot.withSortedRegistryEntries(Map.of(INSTRUMENT,Map.of("minecraft:admire_goat_horn",new NbtCodec.CompoundTag(fields))));
        var overlay=new RegistrySnapshotOracle(derived);
        check(overlay.entryData(INSTRUMENT).get("minecraft:admire_goat_horn").equals(new NbtCodec.CompoundTag(fields)),"derived body not current");
        check(view.entryData(INSTRUMENT).get("minecraft:admire_goat_horn").equals(stock),"base body changed");
        check(overlay.run(Map.of("op","tags","registry",INSTRUMENT)).equals(view.run(Map.of("op","tags","registry",INSTRUMENT))),"derived stock tags changed");
        var changed=(List<?>)overlay.run(Map.of("op","synced")).output().get("registries");
        var instrument=(Map<?,?>)changed.get(PinnedVanillaRegistrySnapshot.REGISTRY_ORDER.indexOf(INSTRUMENT));
        check(((List<?>)instrument.get("entries")).contains(List.of("minecraft:admire_goat_horn",true)),"derived compact presence flag stale");
        // Race first raw-range creation on a fresh view.
        var concurrent=new RegistrySnapshotOracle(snapshot);
        try(var workers=Executors.newFixedThreadPool(4)){
            var calls=new ArrayList<Callable<String>>();
            for(int i=0;i<12;i++)calls.add(()->digest(concurrent.run(Map.of("op","contents","registry",INSTRUMENT)).blobs().getFirst()));
            for(var result:workers.invokeAll(calls))check(result.get().equals(registries.get(INSTRUMENT).rawHash),"concurrent raw body drift");
        }
        check(registries.size()==34,"all native synchronized registries");
        System.out.printf("native retained registry projection: %d registries, %,d exact ordered IDs/flags, %,d raw native content bytes, %d tag groups and %,d ordered tags; targeted/derived/concurrent immutable views exact%n",
                registries.size(),n,bytes,tags.size(),tagCount);
    }
    private static long batch(PinnedVanillaRegistrySnapshot snapshot)throws IOException{
        long hash=0x71bda2L;
        for(int i=0;i<16;i++){
            var view=new RegistrySnapshotOracle(snapshot);
            for(String name:PinnedVanillaRegistrySnapshot.REGISTRY_ORDER)hash=hash*31+view.entryNames(name).size();
            hash=hash*31+(view.containsTag("minecraft:block","minecraft:infiniburn_end")?1:0);
            hash=hash*31+(view.containsTag("minecraft:timeline","minecraft:in_end")?1:0);
            hash=hash*31+view.entryData(INSTRUMENT).hashCode();
        }
        return hash;
    }
    private static void bench(PinnedVanillaRegistrySnapshot snapshot)throws Exception{
        long expected=batch(snapshot);
        for(int i=0;i<8;i++)consumed=batch(snapshot);
        var times=new long[7];
        for(int i=0;i<times.length;i++){
            long begin=System.nanoTime(),result=batch(snapshot);times[i]=System.nanoTime()-begin;
            check(result==expected,"view query output drift");consumed=result;
        }
        Arrays.sort(times);
        System.out.printf(Locale.ROOT,"median_ms=%.6f min_ms=%.6f max_ms=%.6f checksum=%016x%n",times[3]/1e6,times[0]/1e6,times[6]/1e6,consumed);
    }
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
}
