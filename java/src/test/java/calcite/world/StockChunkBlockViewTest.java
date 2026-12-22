package calcite.world;

import calcite.runtime.PlayerChunkView;
import calcite.runtime.SavedChunkViewSource;
import calcite.wire.NbtCodec.*;
import calcite.wire.PacketReader;
import calcite.wire.PacketWriter;
import calcite.wire.ProtocolException;
import java.nio.file.Files;
import java.util.zip.GZIPInputStream;
import java.util.*;

public final class StockChunkBlockViewTest {
    private static final ChunkPos POS=new ChunkPos(0,5);
    private static final int LAST=70000;

    public static void main(String[] args)throws Exception {
        var block=VanillaWorldRegistries.v26_4_1().blockStates();
        var facts=new ChunkProperties.CustomState(false,false,false,false,true);
        var rows=new ArrayList<GeneratedBlockRegistry.State>();
        var lamp=named("test:lamp","lit","true");
        var slab=named("test:slab","type","sideways");
        var odd=named("test:farm","moisture","01");
        for(int i=block.size();i<=LAST;i++)
            rows.add(new GeneratedBlockRegistry.State(i==LAST?lamp:i==LAST-1?slab:i==LAST-2?odd:new StringTag("test:m"+i),facts));
        var reg=GeneratedBlockRegistry.withAppendedStates(rows);
        var a=StockChunkBlockView.of(reg,Map.of(lamp,"redstone_lamp",slab,"oak_slab",odd,"farmland"));
        var b=a.withFallbacks(Map.of(a.clientState(LAST),2));
        var c=b.withFallbacks(Map.of(LAST,3,a.clientState(LAST),2));
        int lit=block.decode(named("minecraft:redstone_lamp","lit","true"));
        check(a.clientState(LAST)==lit&&b.clientState(LAST)==2&&c.clientState(LAST)==3,"connection fallback precedence");
        check(a.clientState(LAST-1)==block.decode(new StringTag("minecraft:oak_slab")),"invalid shared property uses template default");
        check(a.clientState(LAST-2)==block.decode(new StringTag("minecraft:farmland")),"native matching uses exact property strings");
        check(StockChunkBlockView.of(reg,Map.of(lamp,"redstone_lamp[lit=false]")).clientState(LAST)!=lit,"explicit override");
        try { StockChunkBlockView.of(reg,Map.of(lamp,"redstone_lamp[lit=maybe]"));throw new AssertionError("bad shown"); }
        catch(IllegalArgumentException expected) {}
        try { a.clientState(LAST-3); throw new AssertionError("missing representation"); } catch(ProtocolException expected) {}
        // Exact server fixture shape from src/test/block_views.calx::chunk. Local padding (5)
        // is deliberately retained; the last input global word has unused padding.
        var raw=nativeInput();
        var nativeBytes=nativePackets();
        check(Arrays.equals(raw,nativeBytes.get("input")),"native source fixture");
        var decoded=ChunkPacket.decode(raw);
        check(Arrays.equals(a.project(decoded).encode(),nativeBytes.get("plain")),"native plain projection");
        check(Arrays.equals(b.project(decoded).encode(),nativeBytes.get("fallback")),"native fallback projection");
        check(Arrays.equals(decoded.encode(),raw),"source packet mutated");

        var world=new WorldChunk(0,3,reg.properties());
        var uniform=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,reg.names().size(),LAST);
        var local=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,reg.names().size(),LAST);
        for(int i=0;i<4096;i+=2)local.set(i,2);
        var global=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,reg.names().size(),0);
        for(int i=0;i<4096;i++)global.set(i,i%2==0?LAST:i%301);
        check(global.bits()==17,"source must use 17-bit global palette");
        world.restoreSection(0,uniform,null);world.restoreSection(16,local,null);world.restoreSection(32,global,null);
        var doc=ChunkNbtDocument.createFull(POS,0);
        var tags=new LinkedHashMap<String,Tag>(doc.tag().children());
        tags.put("isLightOn",new ByteTag((byte)1));doc=doc.withTag(new CompoundTag(tags));
        for(int y=0;y<3;y++)doc=doc.withSection(world.copySectionPalettes(ChunkSectionNbt.create(y),reg.names(),VanillaWorldRegistries.v26_4_1().biomes()));
        var path=Files.createTempDirectory("stock-chunk-view");
        try {
            try(var region=AnvilRegionFile.open(path,0,0,true)) { doc.writeTo(region,AnvilCompression.DEFLATE,1); }
            var dim=new SavedChunkFeed.Dimension(0,3,false);
            var viewA=SavedChunkFeed.forStockClient(path,dim,a);var viewB=SavedChunkFeed.forStockClient(path,dim,b);
            try(var srcA=new SavedChunkViewSource(viewA::read,2);var srcB=new SavedChunkViewSource(viewB::read,2)) {
                var va=new PlayerChunkView(srcA,PlayerChunkView.Rate.vanilla(),PlayerChunkView.DEFAULT_BYTES_PER_TICK);
                var vb=new PlayerChunkView(srcB,PlayerChunkView.Rate.vanilla(),PlayerChunkView.DEFAULT_BYTES_PER_TICK);
                va.track(new PlayerChunkView.View(POS,1),true);vb.track(new PlayerChunkView.View(POS,1),true);
                byte[] first=null,second=null;long until=System.nanoTime()+8_000_000_000L;
                while((first==null||second==null)&&System.nanoTime()<until) {
                    if(first==null) { srcA.pump(va,2);var got=va.next(POS,false);if(!got.isEmpty())first=got.getFirst().packets().get(1); }
                    if(second==null) { srcB.pump(vb,2);var got=vb.next(POS,false);if(!got.isEmpty())second=got.getFirst().packets().get(1); }
                    if(first==null||second==null)Thread.sleep(2);
                }
                check(first!=null&&second!=null,"both connection views sent center");
                verify(ChunkPacket.decode(first),lit);verify(ChunkPacket.decode(second),2);
            }
            var still=SavedChunkFeed.readStored(path,dim,POS,reg).orElseThrow();
            check(still.world().block(0,0,0)==LAST&&still.world().block(0,32,0)==LAST,"wire mapping altered world");
            try { SavedChunkFeed.forStockClient(path,dim,StockChunkBlockView.of(reg,Map.of())).read(POS);throw new AssertionError("unknown state leaked"); }
            catch(ProtocolException expected) {}
            var other=new LinkedHashMap<String,Tag>(doc.tag().children());
            var unknown=new CompoundTag(Map.of("id",new StringTag("test:unmapped_entity"),"x",new IntTag(0),
                    "y",new IntTag(0),"z",new IntTag(POS.z()<<4)));
            other.put("block_entities",new ListTag(10,List.of(unknown)));
            try(var region=AnvilRegionFile.open(path,0,0,true)) {
                doc.withTag(new CompoundTag(other)).writeTo(region,AnvilCompression.DEFLATE,2);
            }
            try { viewA.read(POS);throw new AssertionError("unknown block entity escaped"); }
            catch(java.io.IOException expected) { check(expected.getMessage().contains("requires a client block entity view"),"wrong refusal"); }
        } finally {
            try(var files=Files.walk(path)) { for(var file:files.sorted(Comparator.reverseOrder()).toList())Files.delete(file); }
        }
        System.out.println("stock chunk views: 3 byte-exact native packet bodies, two independent senders, 17-to-16-bit global palette and 12288 cells per view");
    }
    private static Tag named(String id,String key,String value) {
        return new CompoundTag(Map.of("id",new StringTag(id),"properties",new CompoundTag(Map.of(key,new StringTag(value)))));
    }
    private static byte[] nativeInput() throws Exception {
        var secs=new PacketWriter();
        for(int bits:new int[]{0,4,17}) {
            secs.i32(42).u8(bits);
            if(bits==17)for(int i=0;i<(4096+2)/3;i++) secs.i64((long)LAST|((long)LAST<<34));
            else {
                if(bits==4)secs.varInt(2).varInt(0);
                secs.varInt(LAST);
                if(bits==4)for(int i=0;i<256;i++)secs.i64(5);
            }
            secs.u8(0).varInt(5);
        }
        var light=new ChunkPacket.Light(new byte[]{},new byte[]{},new byte[]{5},new byte[]{},List.of(),List.of());
        return new ChunkPacket(POS,List.of(new ChunkPacket.Heightmap(3,new long[]{5})),secs.toByteArray(),List.of(),light).encode();
    }
    private static void verify(ChunkPacket got,int shown) throws Exception {
        check(got.position().equals(POS),"wrong chunk");
        var in=new PacketReader(got.sections());
        for(int section=0;section<3;section++) {
            in.i32();int width=in.u8();check(width==(section==0?0:section==1?4:16),"client width "+width);
            int[] local=width==0?new int[]{in.varInt()}:new int[width==4?in.varInt():0];
            if(width==4)for(int j=0;j<local.length;j++)local[j]=in.varInt();
            long word=0;int per=width==0?1:64/width;
            for(int i=0;i<4096;i++) {
                if(width!=0&&i%per==0)word=in.i64();
                int id=width==0?local[0]:(int)(word>>>(i%per*width))&((1<<width)-1);
                if(width==4)id=local[id];
                int want=section==0?shown:section==1?(i%2==0?2:shown):i%2==0?shown:i%301;
                check(id==want,"section "+section+" cell "+i);
            }
            check(in.u8()==0,"expected uniform biome");in.varInt();
        }
        in.finish();
    }
    private static void check(boolean ok,String what){if(!ok)throw new AssertionError(what);}
    private static Map<String,byte[]> nativePackets() throws Exception {
        var result=new HashMap<String,byte[]>();
        try(var input=StockChunkBlockViewTest.class.getResourceAsStream("stock-chunk-block-view-26.4.1.tsv")) {
            for(var row:new String(Objects.requireNonNull(input).readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).split("\n")) {
                if(row.startsWith("#"))continue;
                var pair=row.split("\t");
                try(var zipped=new GZIPInputStream(new java.io.ByteArrayInputStream(Base64.getDecoder().decode(pair[1])))) {
                    result.put(pair[0],zipped.readAllBytes());
                }
            }
        }
        return result;
    }
}
