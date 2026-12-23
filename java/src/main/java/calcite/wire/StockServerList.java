package calcite.wire;

import calcite.config.OrderedProperties;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

/** Startup settings shared by the stock status listener and verified Play joins. */
public record StockServerList(WireServer.Status initial,boolean enabled,boolean legacyEnabled,boolean hidden) {
    public static StockServerList load(OrderedProperties settings,Path directory,Path world,int capacity,
            boolean secureChat,Consumer<String> warn){
        String motd=settings.get("motd"),contact=settings.get("status-contact-details");
        var icon=StatusIcon.load(directory.resolve("server-icon.png"),Optional.of(world.resolve("icon.png")),warn);
        return new StockServerList(new WireServer.Status(capacity,0,motd==null?"A Minecraft Server":motd,
                List.of(),icon,secureChat,contact==null?"":contact),flag(settings,"enable-status",true),
                flag(settings,"enable-legacy-status",true),flag(settings,"hide-online-players",false));
    }

    private static boolean flag(OrderedProperties settings,String key,boolean fallback){
        String text=settings.get(key);
        return text==null?fallback:Boolean.parseBoolean(text);
    }
}
