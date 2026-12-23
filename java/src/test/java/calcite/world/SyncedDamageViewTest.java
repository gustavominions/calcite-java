package calcite.world;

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
        var f=rows("synced-damage-26.4.1.tsv");
        var stock=StockChunkBlockView.of(GeneratedBlockRegistry.stock(),Map.of());
        var packs=List.of(new ConfigurationPackets.KnownPack("minecraft","core","26.4.1"));
        var values=ConfigurationPackets.readRegistry(f.get("compact-in")).entries().stream().map(e->new LoginConfigurationSession.RegistryValue(e.id(),
                e.data()==null?new CompoundTag(Map.of()):e.data(),e.data()==null?packs.getFirst():null)).toList();
        var base=new LoginConfigurationSession.Configuration("calcite",List.of("minecraft:vanilla"),packs,
                List.of(new LoginConfigurationSession.Registry("minecraft:damage_type",values)),ConfigurationPackets.readTags(f.get("config-tags-in")));
        var names=List.of("hit0","hit1","hit2","hit129","play-tags","items0","items1","items2","holders","named","stonecut","ghost0","ghost1","ghost2","ghost3","ghost4","book","merchant","particle-empty","particle-item","cloud-empty","cloud-item","meta-items","blast-items","award-icons","nested0","nested1","nested2");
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
                for(int wrappers:List.of(511,512)) {
                    var r=new PacketReader(f.get("stonecut-in"));
                    var deep=new PacketWriter().varInt(r.varInt()).varInt(0).varInt(1).varInt(1);
                    for(int i=0;i<wrappers;i++)deep.varInt(2);
                    deep.varInt(0);
                    if(wrappers==511)check(Arrays.equals(policy.view().play(deep.toByteArray()),deep.toByteArray()),"deep display lost");
                    else try{policy.view().play(deep.toByteArray());throw new AssertionError("excessive display depth");}catch(ProtocolException limit){}
                }
                for(String kind:List.of("ghost0","book","merchant","meta-items","cloud-item","blast-items","particle-item")) {
                    byte[] frame=f.get(kind+"-in"),shortFrame=Arrays.copyOf(frame,frame.length-1);
                    try{policy.view().play(shortFrame);throw new AssertionError("truncated "+kind+" escaped");}
                    catch(ProtocolException accepted){}
                }
                var ghost=new PacketReader(f.get("ghost4-in"));
                var badGhost=new PacketWriter().varInt(ghost.varInt()).varInt(2).varInt(1)
                        .varInt(1).varInt(1).varInt(1).varInt(99).toByteArray();
                try{policy.view().play(badGhost);throw new AssertionError("unknown display escaped");}catch(ProtocolException accepted){}
                var st=new PacketReader(f.get("meta-items-in"));
                byte[] opaque=new PacketWriter().varInt(st.varInt()).varInt(129).u8(4).varInt(97)
                        .u8(7).varInt(7).varInt(1).varInt(1).varInt(1).varInt(0).varInt(8).varInt(129).u8(255).toByteArray();
                try{policy.view().play(opaque);throw new AssertionError("looked through unknown serializer");}catch(ProtocolException accepted){}
                for(int n:List.of(511,512)) {
                    var r=new PacketReader(f.get("items0-in"));
                    var chain=new PacketWriter().varInt(r.varInt()).varInt(1).varInt(1);
                    for(int i=0;i<n;i++)chain.varInt(1).varInt(0).varInt(25).varInt(1).varInt(1);
                    chain.varInt(0).varInt(0);
                    if(n==511)check(Arrays.equals(policy.view().play(chain.toByteArray()),chain.toByteArray()),"512-deep registry stack");
                    else try{policy.view().play(chain.toByteArray());throw new AssertionError("unbounded item recursion");}catch(ProtocolException limit){}
                }
                var award=new PacketReader(f.get("award-icons-in"));
                byte[] truncated=new PacketWriter().varInt(award.varInt()).bool(true).varInt(1).string("demo:a",32767)
                        .bool(false).bool(true).raw(new byte[]{8,0,0,8,0,0}).varInt(1).varInt(1).varInt(1).varInt(0)
                        .varInt(53).varInt(1).toByteArray();
                try{policy.view().play(truncated);throw new AssertionError("truncated nested advancement icon");}catch(ProtocolException accepted){}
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
        checkComposed(base,packs,f);
        var dims=rows("synced-dimension-26.4.1.tsv");
        var dvalues=ConfigurationPackets.readRegistry(dims.get("compact-in")).entries().stream().map(e->new LoginConfigurationSession.RegistryValue(e.id(),
                e.data()==null?new CompoundTag(Map.of()):e.data(),e.data()==null?packs.getFirst():null)).toList();
        var both=new LoginConfigurationSession.Configuration("calcite",List.of("minecraft:vanilla"),packs,
                List.of(new LoginConfigurationSession.Registry("minecraft:damage_type",values),new LoginConfigurationSession.Registry("minecraft:dimension_type",dvalues)),
                ConfigurationPackets.readTags(f.get("config-tags-in")));
        var swap=Map.of(1,129,129,1);var fb=Map.of(1,0,129,0);
        var a=both.withDimensionTypeIds(SERVER,SyncedRegistryIds.Connection.PERMUTATION,swap)
                .withDamageTypeIds(SERVER,SyncedRegistryIds.Connection.INHERIT,Map.of()).configuration();
        var b=both.withDamageTypeIds(SERVER,SyncedRegistryIds.Connection.FALLBACK,fb).configuration()
                .withDimensionTypeIds(SERVER,SyncedRegistryIds.Connection.INHERIT,Map.of());
        LoginConfigurationTest.checkDamageWire(a,b,packs,f,dims);
        System.out.println("synced damage: 84 native packet projections, 7 encrypted CONFIG controls plus encrypted combined dimension/damage prelude, live shared writer, same-connection reload, and 20 mixed-registry results through two encrypted prepared writers");
    }
    private static void checkComposed(LoginConfigurationSession.Configuration base,List<ConfigurationPackets.KnownPack> packs,
            Map<String,byte[]> f)throws Exception {
        var name=new NbtCodec.StringTag("test:stone");
        var registry=GeneratedBlockRegistry.withAppendedStates(List.of(new GeneratedBlockRegistry.State(name,new ChunkProperties.CustomState(false,false,false,false,true))));
        var block=StockChunkBlockView.of(registry,Map.of(name,"stone")).withBlockTypeDefaults(List.of(name));
        var damageA=base.withDamageTypeIds(SERVER,SyncedRegistryIds.Connection.PERMUTATION,Map.of(1,129,129,1)).configuration();
        var damageB=base.withDamageTypeIds(SERVER,SyncedRegistryIds.Connection.FALLBACK,Map.of(1,0,129,0)).configuration();
        var keys=List.of("mix-slot","mix-meta","mix-level-item","mix-level-block","mix-explode");
        var shared=SharedPlayPackets.forRecipients(keys.stream().map(k->f.get(k+"-in")).toList(),2);
        var folder=Files.createTempDirectory("combined-registry");
        try(var thread=java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()){
            var futures=new ArrayList<java.util.concurrent.Future<Void>>();
            for(var key:List.of("a","b")){
                boolean b=key.equals("b");
                var reader=calcite.runtime.SavedChunkViewSource.forConfiguredClient(folder,new SavedChunkFeed.Dimension(0,1,false),
                        b?block.withFallbacks(Map.of(1,2)):block);
                futures.add(thread.submit(()->{
                    String mode=b?"fallback":"swap";
                    LoginConfigurationTest.checkComposedWire(b?damageB:damageA,packs,f.get("compact-"+mode),f.get("config-tags-"+mode),
                            reader,shared,keys.stream().map(k->f.get(k+"-"+key+"-block")).toList(),keys.stream().map(k->f.get(k+"-"+key)).toList());
                    return null;
                }));
            }
            for(var future:futures)future.get(12,java.util.concurrent.TimeUnit.SECONDS);
        }finally{Files.delete(folder);}
        for(int i=0;i<keys.size();i++)check(Arrays.equals(shared.get(i),f.get(keys.get(i)+"-in")),"changed shared server packet "+i);
    }
    private static Map<String,byte[]> rows(String file)throws IOException {
        var f=new HashMap<String,byte[]>();
        try(var in=SyncedDamageViewTest.class.getResourceAsStream(file)) {
            for(var line:new String(Objects.requireNonNull(in).readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).split("\n")){
                if(line.startsWith("#"))continue;
                var p=line.split("\t");try(var gzip=new GZIPInputStream(new ByteArrayInputStream(Base64.getDecoder().decode(p[1])))){f.put(p[0],gzip.readAllBytes());}
            }
        }
        return f;
    }
    private static void check(boolean b,String m){if(!b)throw new AssertionError(m);}
}
