package calcite.world;

import calcite.wire.*;
import calcite.wire.NbtCodec.CompoundTag;
import java.io.*;
import java.util.*;
import java.util.zip.GZIPInputStream;

public final class SyncedDimensionViewTest {
    public static void main(String[] args)throws Exception {
        var f=new HashMap<String,byte[]>();
        try(var in=SyncedDimensionViewTest.class.getResourceAsStream("synced-dimension-26.4.1.tsv")){
            for(var line:new String(Objects.requireNonNull(in).readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).split("\n")){
                if(line.startsWith("#"))continue;
                var p=line.split("\t");try(var gzip=new GZIPInputStream(new ByteArrayInputStream(Base64.getDecoder().decode(p[1])))){f.put(p[0],gzip.readAllBytes());}
            }
        }
        var packs=List.of(new ConfigurationPackets.KnownPack("minecraft","core","26.4.1"));
        var values=ConfigurationPackets.readRegistry(f.get("compact-in")).entries().stream().map(e->new LoginConfigurationSession.RegistryValue(e.id(),
                e.data()==null?new CompoundTag(Map.of()):e.data(),e.data()==null?packs.getFirst():null)).toList();
        var base=new LoginConfigurationSession.Configuration("calcite",List.of("minecraft:vanilla"),packs,
                List.of(new LoginConfigurationSession.Registry("minecraft:dimension_type",values)),ConfigurationPackets.readTags(f.get("config-tags-in")));
        var server=Map.of(0,129,129,0);var versions=new HashMap<String,LoginConfigurationSession.Configuration>();
        for(var mode:SyncedRegistryIds.Connection.values()){
            String label=switch(mode){case INHERIT->"server";case PERMUTATION->"swap";case FALLBACK->"fallback";};
            var map=switch(mode){case INHERIT->Map.<Integer,Integer>of();case PERMUTATION->Map.of(1,129,129,1);case FALLBACK->Map.of(1,0,129,0);};
            var config=base.withDimensionTypeIds(server,mode,map);
            versions.put(label,config);
            var view=new SyncedDimensionView(f.get("full-in"),server,mode,map);
            for(int id:List.of(0,1,2,129)){
                check(view.play(f.get("join"+id+"-in")),f.get("join"+id+"-"+label));
                for(int mask:List.of(0,3,131))check(view.play(f.get("respawn"+id+"-"+mask+"-in")),f.get("respawn"+id+"-"+mask+"-"+label));
            }
            try{config.withDimensionTypeIds(server,mode,map);throw new AssertionError("accepted stale projected source");}
            catch(IllegalStateException expected){}
        }
        LoginConfigurationTest.checkDimensionWire(versions.get("server"),versions.get("swap"),packs,f,"server","swap",true);
        LoginConfigurationTest.checkDimensionWire(versions.get("swap"),versions.get("fallback"),packs,f,"swap","fallback",false);
        LoginConfigurationTest.checkDimensionWire(versions.get("fallback"),base,packs,f,"fallback","in",true);
        System.out.println("synced dimensions: 48 native login/respawn vectors, 3 encrypted login+PLAY and reload exchanges; shared packets, named dimensions, death location and keep flags intact");
    }
    private static void check(byte[] a,byte[] b){if(!Arrays.equals(a,b))throw new AssertionError("native dimension projection");}
}
