package fixture.reloadpreflight;
import calcite.plugin.*;

public final class PreflightRecordsPlugin implements CalcitePlugin {
    private static final PluginDataKey SESSION=PluginDataKey.global(PluginDataKey.Lifetime.SESSION,"count");
    private static final PluginDataKey SAVED=PluginDataKey.global(PluginDataKey.Lifetime.SAVED,"count");
    public static byte[] bytes(int v){return new byte[]{10,3,0,1,110,0,0,0,(byte)v,0};}
    private static int count(PluginContext c,PluginDataKey key){return c.read(key).map(b->b[8]&255).orElse(0);}
    private static void cut(PluginContext c,String phase,int increment){
        int s=count(c,SESSION),d=count(c,SAVED);c.log(phase+" "+s+" "+d);
        c.write(SESSION,bytes(s+increment));c.write(SAVED,bytes(d+increment));
    }
    @Override public void onLoad(PluginContext c){
        cut(c,"load",1);
        c.subscribe("preflight-proof",PluginContext.Priority.NORMAL,p->p.log("proof"));
        c.schedule(1,0,p->p.log("task"));
    }
    @Override public void onUnload(PluginContext c){cut(c,"unload",10);}
}
