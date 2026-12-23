package calcite;

import calcite.config.OrderedProperties;
import calcite.runtime.ReplayInputTape;
import calcite.wire.StockServerList;
import java.nio.file.Files;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;

public final class OnlineConnectionSettingsTest {
    public static void main(String[] args)throws Exception {
        if(OnlineServer.pendingConnections(null)!=32||OnlineServer.pendingConnections("broken")!=32||
                OnlineServer.pendingConnections("2147483648")!=32||OnlineServer.pendingConnections("0")!=0||
                OnlineServer.pendingConnections("-1")!=0||OnlineServer.pendingConnections("7")!=7)
            throw new AssertionError("pending-connections-per-address");
        var dir=Files.createTempDirectory("stock-list-settings-");
        try {
            var world=dir.resolve("world");Files.createDirectory(world);
            var props=new OrderedProperties();
            var defaults=StockServerList.load(props,dir,world,4,false,text->{throw new AssertionError(text);});
            if(!defaults.enabled()||!defaults.legacyEnabled()||defaults.hidden()||
                    !defaults.initial().description().equals("A Minecraft Server")||defaults.initial().favicon().isPresent())
                throw new AssertionError("stock list defaults");
            props.set("enable-status","True");props.set("enable-legacy-status","yes");props.set("motd","");
            var explicit=StockServerList.load(props,dir,world,7,true,text->{throw new AssertionError(text);});
            if(!explicit.enabled()||explicit.legacyEnabled()||!explicit.initial().description().isEmpty()||
                    explicit.initial().maxPlayers()!=7||!explicit.initial().enforcesSecureChat())throw new AssertionError("explicit list settings");
            var icon=HexFormat.of().parseHex("89504e470d0a1a0a0000000d4948445200000040000000400806");
            Files.write(world.resolve("icon.png"),icon);props.set("motd","world 🌎");
            var listed=StockServerList.load(props,dir,world,7,false,text->{throw new AssertionError(text);});
            var log=dir.resolve("fixture.bin");
            try(var tape=ReplayInputTape.record(log)){tape.startupServerList(listed.initial());tape.startupPlugins(List.of());}
            Files.delete(world.resolve("icon.png"));
            try(var tape=ReplayInputTape.replay(log)){
                var restored=tape.replayServerList(7);
                if(!restored.description().equals("world 🌎")||!restored.favicon().equals(listed.initial().favicon()))
                    throw new AssertionError("replay consulted a live setting or lost the list appearance");
                tape.finishReplay();if(tape.differences()!=0)throw new AssertionError("unconsumed replay metadata");
            }
            var historical=dir.resolve("old.bin");
            try(var tape=ReplayInputTape.record(historical)){tape.startupPlugins(List.of());}
            try(var tape=ReplayInputTape.replay(historical)){
                var restored=tape.replayServerList(4);
                if(!restored.description().equals("Calcite Java")||restored.favicon().isPresent())
                    throw new AssertionError("old recording's initial server data changed");
                tape.finishReplay();if(tape.differences()!=0)throw new AssertionError("old input log differs");
            }
        } finally {try(var paths=Files.walk(dir)){
            for(var path:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(path);
        }}
    }
}
