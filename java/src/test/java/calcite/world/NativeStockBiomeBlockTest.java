package calcite.world;

import calcite.wire.NbtCodec.StringTag;
import java.lang.reflect.Field;
import java.nio.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;

/** Independent actual Calx SourceBiomes.block_4x4 native worker receipt. */
public final class NativeStockBiomeBlockTest {
    private static final ChunkSectionNbt.Registry REG=VanillaWorldRegistries.v26_4_1().biomes();
    private static final Field LAST,BOUNDS;
    static{
        try{
            LAST=ClimateBiomeSource.Resolver.class.getDeclaredField("last");LAST.setAccessible(true);
            BOUNDS=LAST.getType().getDeclaredField("lo");BOUNDS.setAccessible(true);
        }catch(ReflectiveOperationException e){throw new ExceptionInInitializerError(e);}
    }
    private static void check(boolean value,String label){if(!value)throw new AssertionError(label);}
    private static int id(String name){return REG.decode(new StringTag(name));}
    private static int leaf(ClimateBiomeSource.Resolver resolver,IdentityHashMap<long[],Integer> ids)throws Exception{
        Object last=LAST.get(resolver);return last==null?-1:ids.get((long[])BOUNDS.get(last));
    }
    static IdentityHashMap<long[],Integer> ids(ClimateBiomeSource source){
        var ids=new IdentityHashMap<long[],Integer>();for(var p:source.points())ids.put(p.lo(),ids.size());
        return ids;
    }
    public static void main(String[] args)throws Exception{
        byte[] raw;
        if(args.length==1)raw=Files.readAllBytes(Path.of(args[0]));
        else if(args.length==0){try(var zip=new java.util.zip.GZIPInputStream(Objects.requireNonNull(NativeStockBiomeBlockTest.class.getResourceAsStream("stock-biome-block-native.bin.gz")))){raw=zip.readAllBytes();}}
        else throw new IllegalArgumentException("optional raw native fixture");
        String sha=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(raw));
        check(sha.equals("5cdfe14c0e195d6cc4bf7238fc6cb80d376c600492663d39bf4c02efbc8c610e"),"native fixture identity");
        var in=ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
        int blocks=0,chunks=0,quarts=0,follow=0,declined=0;
        for(String preset:List.of("overworld","amplified","large_biomes","nether"))for(long seed:new long[]{42,-47}){
            var graph=new ClimateRouter(preset,seed);
            var source=ClimateBiomeSource.read(Map.of("type","multi_noise","preset",preset.equals("nether")?"nether":"overworld"));
            var batch=source.resolver(graph);var scalar=source.resolver(graph);var shared=source.resolver(graph);var ids=ids(source);
            check(id(batch.biomeAtQuart(17,-3,-20))==in.getInt(),"initial native point");
            check(leaf(batch,ids)==in.getInt(),"initial native leaf");
            scalar.biomeAtQuart(17,-3,-20);
            shared.biomeAtQuart(17,-3,-20);
            for(int turn=0;turn<3;turn++){
                int bx=turn==0?-1:turn==1?21:-468750,bz=turn==0?1:turn==1?-12:468749;
                int low=turn==2?-48:-64,height=turn==2?64:384;
                var at=new ChunkPos(bx,bz);
                var label=preset+"/"+seed+"/"+turn;
                boolean yes=in.getInt()!=0;int n=in.getInt();
                var before=preset.equals("nether")?null:batch.stockLeaf();
                var actual=batch.quartBlock4x4(at,low,height);
                check(actual.isPresent()==yes&&yes==!preset.equals("nether"),"native batch eligibility "+label);
                if(yes){
                    blocks++;
                    check(before.equals(shared.stockLeaf()),"exact incoming native shared leaf");
                    var receipt=new FreshStockBiomeDependencies.Receipt(before,batch.stockLeaf(),actual.orElseThrow());
                    var copied=receipt.replay(shared);
                    check(n==16&&actual.orElseThrow().size()==16,"native block order "+label);
                    for(int z0=0;z0<4;z0++)for(int x0=0;x0<4;x0++){
                        var pos=new ChunkPos(bx*4+x0,bz*4+z0);
                        int count=in.getInt();var palettes=actual.orElseThrow().get(z0*4+x0);
                        var reference=scalar.chunk(pos,low,height);
                        check(count==reference.size()&&palettes.size()==height/16,"native quart extent "+label);
                        int i=0;
                        for(int s=0;s<height/16;s++)for(int x=0;x<4;x++)for(int y=0;y<4;y++)for(int z=0;z<4;z++){
                            int b=in.getInt(),p=palettes.get(s).get(x,y,z);
                            check(p==b&&p==copied.get(z0*4+x0).get(s).get(x,y,z)&&p==id(reference.get(i++)),"native block value "+label+"/"+pos+"/"+i);
                            quarts++;
                        }
                        chunks++;
                    }
                }else{check(n==0,"declined native block emitted values");declined++;}
                int expectedLeaf=in.getInt();
                check(leaf(batch,ids)==expectedLeaf&&leaf(scalar,ids)==expectedLeaf&&leaf(shared,ids)==expectedLeaf,"native block last leaf "+label);
                for(int i=0;i<8;i++){
                    int x=(bx<<4)+i*2,z=(bz<<4)+15-i*2,y=(low>>2)+i*5;
                    int b=in.getInt(),l=in.getInt();
                    check(id(batch.biomeAtQuart(x,y,z))==b&&id(scalar.biomeAtQuart(x,y,z))==b&&id(shared.biomeAtQuart(x,y,z))==b
                            &&leaf(batch,ids)==l&&leaf(scalar,ids)==l&&leaf(shared,ids)==l,"native post-block leaf "+label+"/"+i);
                    follow++;
                }
                // Rejected bounds never mutate the resolver state.
                int kept=leaf(batch,ids);
                check(batch.quartBlock4x4(new ChunkPos(Integer.MAX_VALUE,0),low,height).isEmpty(),"signed overflow refusal");
                check(batch.quartBlock4x4(at,-65,height).isEmpty(),"unaligned refusal");
                check(batch.quartBlock4x4(at,-64,400).isEmpty(),"oversized refusal");
                check(leaf(batch,ids)==kept,"refusal changed leaf");
            }
        }
        var fixed=ClimateBiomeSource.read(Map.of("type","fixed","biome","minecraft:plains")).resolver(new ClimateRouter("overworld",42));
        check(fixed.quartBlock4x4(new ChunkPos(0,0),-64,384).isEmpty(),"fixed owner");
        var alien=new ChunkSectionNbt.Registry(){
            @Override public int size(){return REG.size();}
            @Override public calcite.wire.NbtCodec.Tag encode(int i){return REG.encode(i);}
            @Override public int decode(calcite.wire.NbtCodec.Tag tag){return REG.decode(tag);}
        };
        var wrapped=ClimateBiomeSource.read(Map.of("type","multi_noise","preset","overworld"),alien,
                ClimateRouter::biomeTag).resolver(new ClimateRouter("overworld",42));
        check(wrapped.quartBlock4x4(new ChunkPos(0,0),-64,384).isEmpty(),"unbound registry owner");
        check(!in.hasRemaining()&&blocks==18&&chunks==288&&quarts==319488&&follow==192&&declined==6,"fixture coverage");
        System.out.printf("%d native blocks, %d chunks, %d quarts, %d post-block points/leaves, %d native declines; sha256 %s%n",blocks,chunks,quarts,follow,declined,sha);
    }
}
