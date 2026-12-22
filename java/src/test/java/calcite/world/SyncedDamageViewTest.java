package calcite.world;

import calcite.runtime.SavedChunkViewSource;
import calcite.runtime.StockBlockDeltaViewTest;
import calcite.wire.*;
import calcite.wire.NbtCodec.CompoundTag;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.GZIPInputStream;

public final class SyncedDamageViewTest {
    private static final Map<Integer,Integer> SERVER=Map.of(0,129,129,0);
    public static void main(String[] args)throws Exception {
        var f=new HashMap<String,byte[]>();
        try(var in=SyncedDamageViewTest.class.getResourceAsStream("synced-damage-26.4.1.tsv")) {
            for(var line:new String(Objects.requireNonNull(in).readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).split("\n")){
                if(line.startsWith("#"))continue;
                var p=line.split("\t");try(var gzip=new GZIPInputStream(new ByteArrayInputStream(Base64.getDecoder().decode(p[1])))){f.put(p[0],gzip.readAllBytes());}
            }
        }
        var stock=StockChunkBlockView.of(GeneratedBlockRegistry.stock(),Map.of());
        var dim=new SavedChunkFeed.Dimension(0,1,false);
        var packs=List.of(new ConfigurationPackets.KnownPack("minecraft","core","26.4.1"));
        var values=ConfigurationPackets.readRegistry(f.get("compact-in")).entries().stream().map(e->new LoginConfigurationSession.RegistryValue(e.id(),
                e.data()==null?new CompoundTag(Map.of()):e.data(),e.data()==null?packs.getFirst():null)).toList();
        var base=new LoginConfigurationSession.Configuration("calcite",List.of("minecraft:vanilla"),packs,
                List.of(new LoginConfigurationSession.Registry("minecraft:damage_type",values)),ConfigurationPackets.readTags(f.get("config-tags-in")));
        var names=List.of("hit0","hit1","hit2","hit129","play-tags","items0","items1","items2","holders","named");
        var input=names.stream().map(key->f.get(key+"-in").clone()).toList();
        var folder=Files.createTempDirectory("damage-ids");
        try {
            for(var mode:SyncedRegistryIds.Connection.values()) {
                String key=switch(mode){case INHERIT->"server";case PERMUTATION->"swap";case FALLBACK->"fallback";};
                var map=switch(mode){case INHERIT->Map.<Integer,Integer>of();case PERMUTATION->Map.of(1,129,129,1);case FALLBACK->Map.of(1,0,129,0);};
                var policy=base.withDamageTypeIds(SERVER,mode,map);
                try{policy.configuration().withDamageTypeIds(SERVER,mode,map);throw new AssertionError("reused recipient as source");}
                catch(IllegalStateException expected){}
                for(boolean compact:List.of(true,false))LoginConfigurationTest.checkRecipientConfiguration(policy.configuration(),packs,compact,
                        f.get((compact?"compact":"full")+"-"+key),f.get("config-tags-"+key));
                var expected=names.stream().map(n->f.get(n+"-"+key)).toList();
                for(int i=0;i<names.size();i++)check(Arrays.equals(policy.view().play(input.get(i)),expected.get(i)),"native "+names.get(i)+" "+key);
                var reader=SavedChunkViewSource.forConfiguredClient(folder,dim,stock,policy.view());
                StockBlockDeltaViewTest.checkPublication(reader,input,expected);
                // A component with no encoded length cannot be skipped to find another damage type.
                byte[] unknown=f.get("items0-in").clone();unknown[5]=126;
                try{policy.view().play(unknown);throw new AssertionError("opaque component escaped");}catch(ProtocolException accepted){}
                var hit=new PlayCombatPackets.Damage(129,130,OptionalInt.of(129),OptionalInt.empty(),Optional.empty()).encode();
                try{policy.view().play(hit);throw new AssertionError("unknown damage ID");}catch(ProtocolException accepted){}
            }
            for(int i=0;i<names.size();i++)check(Arrays.equals(input.get(i),f.get(names.get(i)+"-in")),"mutated shared input "+i);
            var stockOnly=List.of(f.get("hit2-in"));
            StockBlockDeltaViewTest.checkPublication(folder,stock,stockOnly,stockOnly);
            LoginConfigurationTest.checkRecipientConfiguration(base,packs,true,f.get("compact-in"),f.get("config-tags-in"));
            for(var bad:List.of(Map.of(0,130),Map.of(0,129)))try{
                base.withDamageTypeIds(bad,SyncedRegistryIds.Connection.INHERIT,Map.of());throw new AssertionError("invalid permutation");
            }catch(ProtocolException accepted){}
        }finally{Files.delete(folder);}
        System.out.println("synced damage types: 7 encrypted configuration exchanges, 30 native Play outputs, 4 actual recipient writers; fallback holders deduplicated, unknown embedded components rejected");
    }
    private static void check(boolean b,String m){if(!b)throw new AssertionError(m);}
}
