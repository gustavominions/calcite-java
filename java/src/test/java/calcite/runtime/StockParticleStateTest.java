package calcite.runtime;

import calcite.wire.*;
import calcite.world.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;

public final class StockParticleStateTest {
    private static Map<String,byte[]> rows()throws IOException {
        var f=new LinkedHashMap<String,byte[]>();
        try(var in=StockParticleStateTest.class.getResourceAsStream("stock-particle-states-26.4.1.tsv")){
            for(var l:new String(Objects.requireNonNull(in).readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).split("\n")){
                if(l.startsWith("#"))continue;
                var p=l.split("\t");f.put(p[0],HexFormat.of().parseHex(p[1]));
            }
        }
        return f;
    }
    public static void main(String[] args)throws Exception {
        var f=rows();var state=new NbtCodec.StringTag("demo:rock");
        var registry=GeneratedBlockRegistry.withAppendedStates(List.of(new GeneratedBlockRegistry.State(state,
                new ChunkProperties.CustomState(false,false,false,false,true))));
        var a=StockChunkBlockView.of(registry,Map.of(state,"stone"));
        var b=a.withFallbacks(Map.of(1,2));
        var unbound=StockChunkBlockView.of(registry,Map.of());
        var folder=Files.createTempDirectory("view-particle-test");
        try{
            var chunks=new LiveBlockPublications();
            var names=f.keySet().stream().filter(k->k.endsWith("-in")).map(k->k.substring(0,k.length()-3)).toList();
            var levels=names.stream().filter(k->k.startsWith("level-")).toList();
            for(String k:levels)chunks.particles("minecraft:overworld",PlayParticlePackets.decode(f.get(k+"-in")));
            var changes=chunks.drain();
            var shared=LiveBlockPublications.packetsFor(changes,(dim,column,light)->true,(dim,pos,radius)->dim.equals("minecraft:overworld")&&radius==512);
            check(shared.size()==levels.size()&&LiveBlockPublications.packetsFor(changes,(d,p,l)->false).isEmpty(),"effect fanout");
            for(int i=0;i<shared.size();i++)check(Arrays.equals(shared.get(i),f.get(levels.get(i)+"-in")),"typed source");
            var inputs=new ArrayList<>(shared);
            var ordered=new ArrayList<>(levels);
            for(var k:names)if(!k.startsWith("level-")){ordered.add(k);inputs.add(f.get(k+"-in"));}
            for(var view:List.of(a,b)){
                String key=view==a?"-plain":"-fallback";
                var expected=ordered.stream().map(k->f.get(k+key)).toList();
                for(int i=0;i<ordered.size();i++)check(Arrays.equals(view.projectDelta(inputs.get(i)),expected.get(i)),"native "+ordered.get(i)+key);
                StockBlockDeltaViewTest.checkPublication(folder,view,inputs,expected);
            }
            try{unbound.projectDelta(f.get("level-block-in"));throw new AssertionError("unknown particle state");}catch(ProtocolException expected){}
            check(a.projectDelta(f.get("unknown-list-in"))==f.get("unknown-list-in"),"scan beyond unknown list boundary");
            check(a.projectDelta(f.get("level-flame-in"))==f.get("level-flame-in"),"unchanged particle copied");
            int meta=PacketRegistry.id(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,"set_entity_data");
            byte[] badItem=new PacketWriter().varInt(meta).varInt(3).u8(1).varInt(7).varInt(1).varInt(2).varInt(1).varInt(0).u8(255).toByteArray();
            try{a.projectDelta(badItem);throw new AssertionError("unframed item component accepted");}catch(ProtocolException expected){}
            for(int i=0;i<levels.size();i++)check(Arrays.equals(shared.get(i),f.get(levels.get(i)+"-in")),"shared particle mutated");
        }finally{Files.delete(folder);}
        System.out.println("stock state particles: 32 native Play outputs, six production particle publications to two views, display/optional state and opaque metadata boundaries");
    }
    private static void check(boolean yes,String what){if(!yes)throw new AssertionError(what);}
}
