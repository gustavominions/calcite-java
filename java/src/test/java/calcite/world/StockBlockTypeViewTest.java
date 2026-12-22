package calcite.world;

import calcite.runtime.StockBlockDeltaViewTest;
import calcite.wire.ConfigurationPackets;
import calcite.wire.LoginConfigurationSession;
import calcite.wire.LoginConfigurationTest;
import calcite.wire.NbtCodec.*;
import calcite.wire.ProtocolException;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;

public final class StockBlockTypeViewTest {
    private static Map<String,byte[]> rows()throws IOException {
        var result=new HashMap<String,byte[]>();
        try(var stream=StockBlockTypeViewTest.class.getResourceAsStream("stock-block-type-view-26.4.1.tsv")) {
            for(var line:new String(Objects.requireNonNull(stream).readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).split("\n")) {
                if(line.startsWith("#"))continue;
                var p=line.split("\t");result.put(p[0],HexFormat.of().parseHex(p[1]));
            }
        }
        return result;
    }
    private static Tag cabinet(String key){return new CompoundTag(Map.of("id",new StringTag("test:cabinet"),
            "properties",new CompoundTag(Map.of("model",new StringTag(key)))));}
    public static void main(String[] args)throws Exception {
        var f=rows();var a=cabinet("chest");var b=cabinet("barrel");var c=new StringTag("test:rock");
        var fact=new ChunkProperties.CustomState(false,false,false,false,true);
        var registry=GeneratedBlockRegistry.withAppendedStates(List.of(a,b,c).stream().map(t->new GeneratedBlockRegistry.State(t,fact)).toList());
        var base=StockChunkBlockView.of(registry,Map.of(a,"chest",b,"barrel",c,"stone"));
        // Not the first custom state: block events use the block type of the registered default.
        var typed=base.withBlockTypeDefaults(List.of(b,c));
        var fb=typed.withFallbacks(Map.of(1,2));
        for(var bad:List.of(List.<Tag>of(c,b),List.of(b),List.of(b,a)))
            try {base.withBlockTypeDefaults(bad);throw new AssertionError("bad block type registry");}catch(IllegalArgumentException expected){}
        try {base.projectDelta(f.get("custom1-in"));throw new AssertionError("unknown block event");}catch(ProtocolException expected){}
        check(Arrays.equals(base.projectDelta(f.get("stats-in")),f.get("stats-plain")),"custom stats do not require default type numbers");
        var stockTags=ConfigurationPackets.writeTags(List.of(new ConfigurationPackets.RegistryTags("minecraft:block",List.of(
                new ConfigurationPackets.TagIds("test:dupes",List.of(1,1,2,1))))));
        var justStates=StockChunkBlockView.of(GeneratedBlockRegistry.stock(),Map.of()).withFallbacks(Map.of(1,2));
        check(ConfigurationPackets.readTags(justStates.configurationBlockTags(stockTags)).getFirst().tags().getFirst().ids().equals(List.of(1,2)),
                "state fallback deduplicates, never substitutes block type numbers");
        var folder=Files.createTempDirectory("block-types");
        try {
            var pack=new ConfigurationPackets.KnownPack("minecraft","core","26.4.1");var packs=List.of(pack);
            var name="minecraft:worldgen/biome";var data=new CompoundTag(Map.of());var biome=new LoginConfigurationSession.Registry(
                    name,List.of(new LoginConfigurationSession.RegistryValue("minecraft:plains",data,null)));
            var rawRegistry=ConfigurationPackets.writeRegistry(new ConfigurationPackets.RegistryData(name,
                    List.of(new ConfigurationPackets.RegistryEntry("minecraft:plains",data))));
            var config=new LoginConfigurationSession.Configuration("calcite",List.of("minecraft:vanilla"),packs,List.of(biome),
                    ConfigurationPackets.readTags(f.get("tags-config-in")));
            for(var view:List.of(typed,fb)) {
                String client=view==fb?"fallback":"plain";
                var in=new ArrayList<byte[]>();var out=new ArrayList<byte[]>();
                for(String nameOf:List.of("stock","custom1","custom2","stats","hidden-stats","tags-play")) {
                    byte[] raw=f.get(nameOf+"-in"),expected=f.get(nameOf+"-"+client);
                    check(Arrays.equals(view.projectDelta(raw),expected),"native "+nameOf+" "+client);
                    in.add(raw);out.add(expected);
                }
                StockBlockDeltaViewTest.checkPublication(folder,view,in,out);
                LoginConfigurationTest.checkRecipientConfiguration(config.withStockBlockTags(view),packs,true,
                        rawRegistry,f.get("tags-config-"+client));
            }
            LoginConfigurationTest.checkRecipientConfiguration(config,packs,true,rawRegistry,f.get("tags-config-in"));
        } finally {Files.delete(folder);}
        System.out.println("stock block types: 14 native packet outputs (default-offset block events, tags and mining stats), 2 Play writers and 3 encrypted configuration exchanges");
    }
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
}
