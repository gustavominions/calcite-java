package calcite.runtime;

import calcite.wire.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;

public final class StockBlastParticlesTest {
    public static void main(String[] args)throws Exception {
        var f=new HashMap<String,byte[]>();
        try(var in=StockBlastParticlesTest.class.getResourceAsStream("stock-blast-particles-26.4.1.tsv")) {
            for(var l:new String(Objects.requireNonNull(in).readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).split("\n")) {
                if(l.startsWith("#"))continue;var p=l.split("\t");f.put(p[0],HexFormat.of().parseHex(p[1]));
            }
        }
        var state=new NbtCodec.StringTag("demo:rock");
        var reg=GeneratedBlockRegistry.withAppendedStates(List.of(new GeneratedBlockRegistry.State(state,new ChunkProperties.CustomState(false,false,false,false,true))));
        var plain=StockChunkBlockView.of(reg,Map.of(state,"stone"));var fallback=plain.withFallbacks(Map.of(1,2));
        var pub=new LiveBlockPublications();var folder=Files.createTempDirectory("stock-blast");
        try {
            for(int i=0;i<4;i++) {
                byte[] raw=f.get("blast"+i+"-in");
                var blast=PlayExplosionPackets.decode(raw);
                check(Arrays.equals(blast.encode(),raw),"native source roundtrip "+i);
                pub.explosion("minecraft:overworld",blast);
            }
            var changes=pub.drain();
            var shared=LiveBlockPublications.packetsFor(changes,(d,p,l)->false,(d,p,r)->d.equals("minecraft:overworld")
                    &&p.x()==1.25&&p.y()==64.5&&p.z()==-2.5&&r==64);
            check(shared.size()==4&&LiveBlockPublications.packetsFor(changes,(d,p,l)->true,(d,p,r)->false).isEmpty(),"effect audience");
            for(var view:List.of(plain,fallback)) {
                var expected=new ArrayList<byte[]>();
                for(int i=0;i<4;i++) {
                    byte[] got=view.projectDelta(shared.get(i));byte[] want=f.get("blast"+i+(view==plain?"-plain":"-fallback"));
                    check(Arrays.equals(got,want),"recipient "+i);expected.add(want);
                }
                StockBlockDeltaViewTest.checkPublication(folder,view,shared,expected);
            }
            for(int i=0;i<4;i++)check(Arrays.equals(shared.get(i),f.get("blast"+i+"-in")),"shared bytes changed");
            byte[] bad=f.get("blast0-in").clone();
            int typeOffset=1+24+4+4+1;
            byte[] unknown=new byte[bad.length+1];System.arraycopy(bad,0,unknown,0,typeOffset);
            unknown[typeOffset]=(byte)255;unknown[typeOffset+1]=1;System.arraycopy(bad,typeOffset+1,unknown,typeOffset+2,bad.length-typeOffset-1);
            try{fallback.projectDelta(unknown);throw new AssertionError("unknown unframed particle");}catch(ProtocolException expected){}
            try{StockChunkBlockView.of(reg,Map.of()).projectDelta(shared.getFirst());throw new AssertionError("missing shown state");}catch(ProtocolException expected){}
        }finally{Files.delete(folder);}
        System.out.println("stock explosion visuals: 4 native inputs, 8 byte-exact native outputs, 2 independent prepared Play writers and bounded 64-block effect fanout");
    }
    private static void check(boolean result,String message){if(!result)throw new AssertionError(message);}
}
