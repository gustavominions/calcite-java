package calcite.world;

import calcite.runtime.SavedChunkViewSource;
import calcite.runtime.StockBlockDeltaViewTest;
import calcite.wire.NbtCodec.*;
import calcite.wire.LoginConfigurationSession;
import calcite.wire.LoginConfigurationTest;
import calcite.wire.ConfigurationPackets;
import calcite.wire.PacketReader;
import calcite.wire.PacketWriter;
import calcite.wire.ProtocolException;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.GZIPInputStream;

public final class SyncedBiomeViewTest {
    private static final Map<Integer,Integer> SERVER=Map.of(0,512,512,0);
    private static Map<String,byte[]> nativeRows() throws IOException {
        var rows=new HashMap<String,byte[]>();
        try(var in=SyncedBiomeViewTest.class.getResourceAsStream("synced-biome-view-26.4.1.tsv")) {
            for(var line:new String(Objects.requireNonNull(in).readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).split("\n")) {
                if(line.startsWith("#"))continue;
                var p=line.split("\t");
                try(var gz=new GZIPInputStream(new ByteArrayInputStream(Base64.getDecoder().decode(p[1])))){rows.put(p[0],gz.readAllBytes());}
            }
        }
        return rows;
    }

    public static void main(String[] args)throws Exception {
        var f=nativeRows();var reg=GeneratedBlockRegistry.stock();var stock=StockChunkBlockView.of(reg,Map.of());
        var folder=Files.createTempDirectory("synced-biome-view");var pos=new ChunkPos(0,0);
        var dim=new SavedChunkFeed.Dimension(0,1,false);
        var pack=new ConfigurationPackets.KnownPack("minecraft","core","26.4.1");var packs=List.of(pack);
        var values=ConfigurationPackets.readRegistry(f.get("config-in")).entries().stream()
                .map(e->new LoginConfigurationSession.RegistryValue(e.id(),e.data()==null?new CompoundTag(Map.of()):e.data(),e.data()==null?pack:null)).toList();
        var base=new LoginConfigurationSession.Configuration("calcite",List.of("minecraft:vanilla"),packs,
                List.of(new LoginConfigurationSession.Registry("minecraft:worldgen/biome",values)),ConfigurationPackets.readTags(f.get("tags-config-in")));
        byte[] disk=null;
        try {
            for(var mode:SyncedBiomeView.Connection.values()) {
                String key=switch(mode){case INHERIT->"server";case PERMUTATION->"swap";case FALLBACK->"fallback";};
                var map=switch(mode){case INHERIT->Map.<Integer,Integer>of();case PERMUTATION->Map.of(0,1,1,0);case FALLBACK->Map.of(0,21,1,21);};
                var biomes=SyncedBiomeView.bind(512,f.get("config-in"),f.get("config-"+key),SERVER,mode,map);
                var policy=base.withBiomeIds(512,SERVER,mode,map);
                try {policy.configuration().withBiomeIds(512,SERVER,mode,map);throw new AssertionError("accepted double projection");}
                catch(IllegalStateException expected){}
                for(boolean accept:List.of(true,false))
                    LoginConfigurationTest.checkRecipientConfiguration(policy.configuration(),packs,accept,
                            f.get((accept?"config-":"config-all-")+key),f.get("tags-config-"+key));
                var view=stock.withSyncedBiomes(policy.view());
                var in=ChunkPacket.decode(f.get("full-in"));
                check(Arrays.equals(view.project(in).encode(),f.get("full-"+key)),"native FULL "+mode);
                check(Arrays.equals(view.projectDelta(f.get("biomes-in")),f.get("biomes-"+key)),"native chunks_biomes "+mode);
                check(Arrays.equals(in.encode(),f.get("full-in")),"mutated source");
                if(disk==null) {
                    var props=reg.properties().withBiomeRegistry(biomes.size(),0);
                    var world=new WorldChunk(0,1,props);
                    var ids=new RuntimePalette(RuntimePalette.Kind.BIOMES,513,0);
                    for(int i=0;i<4096;i++)ids.set(i,i%513);
                    world.restoreSection(0,null,ids);
                    var doc=ChunkNbtDocument.createFull(pos,0);
                    var tags=new LinkedHashMap<>(doc.tag().children());tags.put("isLightOn",new ByteTag((byte)1));
                    doc=doc.withTag(new CompoundTag(tags)).withSection(world.copySectionPalettes(ChunkSectionNbt.create(0),reg.names(),biomes));
                    try(var file=AnvilRegionFile.open(folder,0,0,true)) {
                        doc.writeTo(file,AnvilCompression.DEFLATE,4);disk=file.read(pos).orElseThrow();
                    }
                }
                var reader=SavedChunkViewSource.forConfiguredClient(folder,dim,view);
                var loaded=reader.read(pos).orElseThrow();
                var data=new PacketReader(loaded.sections());
                data.i32();check(data.u8()==0&&data.varInt()==0,"expected single air block palette");
                check(data.u8()==10,"disk biome width");
                long word=0;
                for(int i=0;i<4096;i++) {
                    if(i%6==0)word=data.i64();
                    int server=i%513;
                    int want=(mode==SyncedBiomeView.Connection.INHERIT?SERVER:map).getOrDefault(server,server);
                    check((word>>>(i%6*10)&1023)==want,"disk biome "+i);
                }
                data.finish();
                byte[] full=loaded.encode();
                StockBlockDeltaViewTest.checkPublication(reader,List.of(full,f.get("biomes-in"),f.get("tags-play-in")),
                        List.of(full,f.get("biomes-"+key),f.get("tags-play-"+key)));
                // Ordinary, unbound connections cannot inherit a configured recipient's IDs.
                try{SavedChunkFeed.forStockClient(folder,dim,view);throw new AssertionError("custom registry in stock reader");}
                catch(IllegalArgumentException expected){}
            }
            LoginConfigurationTest.checkRecipientConfiguration(base,packs,true,f.get("config-in"),f.get("tags-config-in"));
            try(var file=AnvilRegionFile.openReadOnly(folder,0,0)){check(Arrays.equals(file.read(pos).orElseThrow(),disk),"saved names rewritten");}
            try{SavedChunkFeed.forStockClient(folder,dim,stock).read(pos);throw new AssertionError("unknown biome leaked");}catch(IOException expected){}
            try{stock.projectDelta(f.get("biomes-in"));throw new AssertionError("stock accepted global registry");}catch(ProtocolException expected){}
            reject(()->SyncedBiomeView.bind(512,f.get("config-in"),f.get("config-in"),SERVER,SyncedBiomeView.Connection.INHERIT,Map.of()));
            reject(()->SyncedBiomeView.bind(512,f.get("config-in"),f.get("config-in"),Map.of(),SyncedBiomeView.Connection.PERMUTATION,Map.of(0,21)));
            reject(()->SyncedBiomeView.bind(512,f.get("config-in"),f.get("config-in"),Map.of(),SyncedBiomeView.Connection.FALLBACK,Map.of(1,513)));
            var same=stock.withSyncedBiomes(SyncedBiomeView.bind(513,f.get("config-in"),f.get("config-in"),Map.of(),SyncedBiomeView.Connection.INHERIT,Map.of()));
            var id=new PacketReader(f.get("biomes-in")).varInt();
            var sections=new PacketWriter().u8(10);
            for(int i=0;i<(4096+5)/6;i++)sections.i64(0xf000000000000007L);
            var packet=new PacketWriter().varInt(id).varInt(1).i64(0).byteArray(sections.toByteArray(),10000).toByteArray();
            check(Arrays.equals(packet,same.projectDelta(packet)),"passthrough global padding");
        } finally {try(var files=Files.walk(folder)){for(var path:files.sorted(Comparator.reverseOrder()).toList())Files.delete(path);}}
        System.out.println("synced biomes: 7 encrypted configuration exchanges, 9 native Play bodies, 12288 saved cells, 3 real writer groups; ordinary stock rejected unknown biomes");
    }
    @FunctionalInterface private interface Check {void run() throws Exception;}
    private static void reject(Check c)throws Exception{try{c.run();throw new AssertionError("invalid config accepted");}catch(ProtocolException expected){}}
    private static void check(boolean v,String msg){if(!v)throw new AssertionError(msg);}
}
