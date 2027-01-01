package fixture.chunkexpiry;

import calcite.plugin.*;
import java.nio.charset.StandardCharsets;

public final class ChunkRecordsPlugin implements CalcitePlugin {
    private static final String OVER="minecraft:overworld", NETHER="minecraft:the_nether";
    private static final PluginDataKey.Lifetime SESSION=PluginDataKey.Lifetime.SESSION,SAVED=PluginDataKey.Lifetime.SAVED;
    private static PluginDataKey key(int slot,PluginDataKey.Lifetime life){
        return switch(slot){
            case 0 -> PluginDataKey.chunk(OVER,-33,64,life,"n");
            case 1 -> PluginDataKey.chunk(OVER,40,-32,life,"n");
            case 2 -> PluginDataKey.chunk(NETHER,-33,64,life,"n");
            default -> throw new AssertionError(slot);
        };
    }
    public static byte[] bytes(int n){return new byte[]{10,3,0,1,110,0,0,0,(byte)n,0};}
    private static int count(PluginContext c,PluginDataKey key){return c.read(key).map(b->b[8]&255).orElse(0);}
    @Override public void onLoad(PluginContext c){
        c.subscribe("seed-chunks",PluginContext.Priority.NORMAL,x->{
            int base=x.pluginId().equals("alpha")?10:20;
            for(int slot=0;slot<3;slot++){
                x.write(key(slot,SESSION),bytes(base+slot+1));
                x.write(key(slot,SAVED),bytes(base+slot+41));
            }
        });
        c.subscribe("returned-chunk",PluginContext.Priority.NORMAL,x->x.write(key(0,SESSION),
                bytes(x.pluginId().equals("alpha")?31:41)));
        c.subscribe("report-chunks",PluginContext.Priority.NORMAL,x->{
            String stage=new String(x.currentEvent().fields().get("stage"),StandardCharsets.UTF_8);
            var out=new StringBuilder(stage).append(" ").append(x.pluginId());
            for(int slot=0;slot<3;slot++)out.append(" ").append(count(x,key(slot,SESSION))).append("/").append(count(x,key(slot,SAVED)));
            x.log(out.toString());
        });
    }
}
