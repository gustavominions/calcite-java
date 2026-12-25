package calcite.world;

import calcite.wire.NbtCodec.StringTag;
import java.util.*;
import java.security.MessageDigest;
import java.util.HexFormat;

public final class QuartPaletteStreamTest {
    public static void main(String[] args)throws Exception {
        int sections=0,columns=0;
        var md=MessageDigest.getInstance("SHA-256");
        for(long seed:new long[]{0,42,-123456789,Long.MIN_VALUE,Long.MAX_VALUE}){
            var source=ClimateBiomeSource.read(Map.of("type","minecraft:multi_noise","preset","minecraft:overworld"));
            var graph=new ClimateRouter("minecraft:overworld",seed);
            var old=source.resolver(graph);var fast=source.resolver(graph);
            var random=new Random(seed);
            for(int i=0;i<40;i++){
                var at=new ChunkPos(i<25?-3+i/5:random.nextInt(2000)-1000,i<25?-1+i%5:random.nextInt(2000)-1000);
                int min=i%4==0?-32:-64,height=i%4==0?32:384;
                var a=reference(old,source.biomeRegistry(),at,min,height);
                var b=fast.quartPalettes(at,min,height);
                if(a.size()!=b.size())throw new AssertionError("sections");
                for(int j=0;j<a.size();j++) {
                    var x=a.get(j);var y=b.get(j);
                    byte[] xw=x.wire(),yw=y.wire();
                    if(!Arrays.equals(xw,yw)||!Arrays.equals(x.pack().palette(),y.pack().palette())||!Arrays.equals(x.pack().data(),y.pack().data()))
                        throw new AssertionError(seed+" "+at+" "+j);
                    md.update(yw);sections++;
                }
                if(!old.history().equals(fast.history()))throw new AssertionError("outgoing leaf");
                columns++;
            }
        }
        // The stock stream applies across settings, but a custom registry
        // must still use its own codec. Test both independent histories.
        var stock=VanillaWorldRegistries.v26_4_1().biomes();
        var custom=new ChunkSectionNbt.Registry(){
            public int size(){return stock.size();}
            public calcite.wire.NbtCodec.Tag encode(int id){return stock.encode(id);}
            public int decode(calcite.wire.NbtCodec.Tag name){return stock.decode(name);}
        };
        var sources=List.of(Map.of("type","minecraft:multi_noise","preset","minecraft:nether"),
                Map.of("type","minecraft:multi_noise","preset","minecraft:overworld"),
                Map.of("type","minecraft:checkerboard","biomes",List.of("minecraft:plains","minecraft:desert"),"scale",1L));
        String[] settings={"minecraft:nether","minecraft:amplified","minecraft:overworld"};
        for(int s=0;s<settings.length;s++)for(var registry:List.of(stock,custom)){
            var source=ClimateBiomeSource.read(sources.get(s),registry,ClimateRouter::biomeTag);
            var graph=new ClimateRouter(settings[s],42);
            var old=source.resolver(graph);var fast=source.resolver(graph);
            for(int i=0;i<12;i++){
                var pos=new ChunkPos(i-6,2-i);
                var a=reference(old,registry,pos,0,64);
                var b=fast.quartPalettes(pos,0,64);
                for(int j=0;j<a.size();j++){
                    if(!Arrays.equals(a.get(j).wire(),b.get(j).wire()))throw new AssertionError("variant "+s);
                    sections++;md.update(b.get(j).wire());
                }
                if(!old.history().equals(fast.history()))throw new AssertionError("variant history");
                columns++;
            }
        }
        System.out.println("columns="+columns+" sections="+sections+" cells="+(sections*64)+" sha="+HexFormat.of().formatHex(md.digest()));
    }
    static List<RuntimePalette> reference(ClimateBiomeSource.Resolver resolver,ChunkSectionNbt.Registry registry,ChunkPos at,int min,int height){
        var names=resolver.chunk(at,min,height);
        var rows=new ArrayList<RuntimePalette>(height/16);
        int a=0;
        for(int i=0;i<height/16;i++) {
            var row=new RuntimePalette(RuntimePalette.Kind.NOISE_BIOMES,registry.size(),registry.decode(new StringTag(names.get(a))));
            for(int x=0;x<4;x++)for(int y=0;y<4;y++)for(int z=0;z<4;z++)row.set(x,y,z,registry.decode(new StringTag(names.get(a++))));
            rows.add(row);
        }
        return List.copyOf(rows);
    }
}
