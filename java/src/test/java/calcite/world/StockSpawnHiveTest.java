package calcite.world;

import calcite.runtime.StockBlockDeltaViewTest;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import java.nio.file.*;
import java.util.*;

public final class StockSpawnHiveTest {
    private static Tag cabinet(String model) {
        return new CompoundTag(Map.of("id",new StringTag("test:cabinet"),"properties",new CompoundTag(Map.of("model",new StringTag(model)))));
    }
    public static void main(String[] args)throws Exception {
        var f=new HashMap<String,byte[]>();
        try(var in=StockSpawnHiveTest.class.getResourceAsStream("stock-spawn-hive-26.4.1.tsv")){
            for(var line:new String(Objects.requireNonNull(in).readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).split("\n")) {
                if(line.startsWith("#"))continue;
                var p=line.split("\t");f.put(p[0],HexFormat.of().parseHex(p[1]));
            }
        }
        var a=cabinet("chest");var b=cabinet("barrel");var c=new StringTag("test:rock");
        var fact=new ChunkProperties.CustomState(false,false,false,false,true);
        var reg=GeneratedBlockRegistry.withAppendedStates(List.of(a,b,c).stream().map(v->new GeneratedBlockRegistry.State(v,fact)).toList());
        var base=StockChunkBlockView.of(reg,Map.of(a,"chest",b,"barrel",c,"stone"));
        var shown=base.withBlockTypeDefaults(List.of(b,c));
        var fb=shown.withFallbacks(Map.of(1,2));
        var names=List.of("fall0","fall1","fall2","fall3","arrow","hive0","hive1","hive2","hive3","hive4");
        var dir=Files.createTempDirectory("stock-falling-view");
        try {
            var shared=names.stream().map(n->f.get(n+"-in").clone()).toList();
            for(var view:List.of(shown,fb)) {
                var out=names.stream().map(n->f.get(n+(view==fb?"-fallback":"-plain"))).toList();
                for(int i=0;i<names.size();i++)
                    check(Arrays.equals(view.projectDelta(shared.get(i)),out.get(i)),"native "+names.get(i));
                StockBlockDeltaViewTest.checkPublication(dir,view,shared,out);
            }
            for(int i=0;i<names.size();i++)check(Arrays.equals(shared.get(i),f.get(names.get(i)+"-in")),"changed shared input");
            var spawn=(PlayEntityPackets.Spawn)PlayEntityPackets.read(fb.projectDelta(f.get("fall2-in")));
            var arrow=(PlayEntityPackets.Spawn)PlayEntityPackets.read(fb.projectDelta(f.get("arrow-in")));
            check(spawn.entityData()==2&&arrow.entityData()==37842,"projectile owner mistaken for state");
            try {base.projectDelta(f.get("hive0-in"));throw new AssertionError("unapproved debug block type");}catch(ProtocolException expected){}
            try {StockChunkBlockView.of(reg,Map.of()).projectDelta(f.get("fall0-in"));throw new AssertionError("unapproved falling state");}catch(ProtocolException expected){}
            byte[] missing=f.get("fall2-in");missing=Arrays.copyOf(missing,missing.length-1);
            try {fb.projectDelta(missing);throw new AssertionError("truncated falling state");}catch(ProtocolException expected){}
        } finally{Files.delete(dir);}
        System.out.println("falling state / debug hive: 20 native outputs from 10 inputs, 2 prepared Play writers; arrow owner, packed velocities and shared packets unchanged");
    }
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
}
