package fixture.retireddata;
import calcite.plugin.*;

public final class RetiredDataPlugin implements CalcitePlugin {
    private static final PluginDataKey SAVED=PluginDataKey.global(PluginDataKey.Lifetime.SAVED,"count");
    private static final PluginDataKey SESSION=PluginDataKey.global(PluginDataKey.Lifetime.SESSION,"count");
    public static byte[] bytes(int n){return new byte[]{10,3,0,1,110,0,0,0,(byte)n,0};}
    private static int val(PluginContext c,PluginDataKey key){return c.read(key).map(b->b[8]&255).orElse(0);}
    @Override public void onLoad(PluginContext c){
        int saved=val(c,SAVED),session=val(c,SESSION);
        c.log("load "+saved+" "+session);
        if(saved==0)c.write(SAVED,bytes(c.pluginId().equals("alpha")?11:c.pluginId().equals("beta")?21:31));
        c.write(SESSION,bytes(9));
        c.subscribe("record-change",PluginContext.Priority.NORMAL,x->{
            x.log("change");
            if(x.pluginId().equals("beta"))x.write(SAVED,bytes(32));
        });
    }
    @Override public void onUnload(PluginContext c){
        int saved=val(c,SAVED);
        c.log("unload "+saved);
        if(c.pluginId().equals("alpha")&&saved==11)c.write(SAVED,bytes(22));
        if(c.pluginId().equals("gamma"))c.remove(SAVED);
        c.write(SESSION,bytes(77));
    }
}
