package fixture.sessionreload;
import calcite.plugin.*;
import java.util.UUID;

public final class RecordsPlugin implements CalcitePlugin {
    private static final PluginDataKey.Lifetime SESSION=PluginDataKey.Lifetime.SESSION;
    private static final PluginDataKey GLOBAL=PluginDataKey.global(SESSION,"count");
    private static final PluginDataKey SAVED=PluginDataKey.global(PluginDataKey.Lifetime.SAVED,"count");
    private static final PluginDataKey PLAYER=PluginDataKey.player(UUID.fromString("00000000-0000-0000-0000-000000000001"),SESSION,"count");
    private static final PluginDataKey WORLD=PluginDataKey.world("minecraft:overworld",SESSION,"count");
    private static final PluginDataKey CHUNK=PluginDataKey.chunk("minecraft:overworld",-33,64,SESSION,"count");
    private static int count(PluginContext c, PluginDataKey key){
        return c.read(key).map(b->{if(b.length!=10||b[0]!=10)throw new AssertionError("record");return b[8]&255;}).orElse(0);
    }
    public static byte[] bytes(int count){return new byte[]{10,3,0,1,110,0,0,0,(byte)count,0};}
    private void cut(PluginContext c,String phase,int delta){
        int session=count(c,GLOBAL),saved=count(c,SAVED);
        c.log(phase+" "+session+" "+saved);
        c.write(GLOBAL,bytes(session+delta));c.write(SAVED,bytes(saved+delta));
    }
    @Override public void onLoad(PluginContext c){
        cut(c,"load",1);
        int player=count(c,PLAYER), world=count(c,WORLD), chunk=count(c,CHUNK);
        c.log("owners "+player+" "+world+" "+chunk);
        c.write(PLAYER,bytes(player+1));c.write(WORLD,bytes(world+1));c.write(CHUNK,bytes(chunk+1));
    }
    @Override public void onUnload(PluginContext c){cut(c,"unload",10);}
}
